//go:build windows

package platform

import (
	"context"
	_ "embed"
	"encoding/binary"
	"runtime"
	"sync"
	"syscall"
	"unsafe"
)

//go:embed tray_icon.ico
var trayIconICO []byte

const (
	wmDestroy       = 0x0002
	wmClose         = 0x0010
	wmApp           = 0x8000
	trayCallbackMsg = wmApp + 1
	wmLButtonUp     = 0x0202
	wmLButtonDblClk = 0x0203
	wmRButtonUp     = 0x0205
	wmNull          = 0x0000
	nimAdd          = 0
	nimDelete       = 2
	nimModify       = 1
	nifMessage      = 0x00000001
	nifIcon         = 0x00000002
	nifTip          = 0x00000004
	nifInfo         = 0x00000010
	mfString        = 0x00000000
	tpmRightButton  = 0x0002
	tpmReturnCmd    = 0x0100
	tpmNoNotify     = 0x0080
	idiApplication  = 32512
	menuPair        = 1000
	menuOpenStatus  = 1001
	menuOpenLogs    = 1002
	menuCheckUpdate = 1003
	menuQuit        = 1004
)

var (
	trayUser32  = syscall.NewLazyDLL("user32.dll")
	trayShell32 = syscall.NewLazyDLL("shell32.dll")
	trayKernel  = syscall.NewLazyDLL("kernel32.dll")

	procRegisterClassExW         = trayUser32.NewProc("RegisterClassExW")
	procCreateWindowExW          = trayUser32.NewProc("CreateWindowExW")
	procDefWindowProcW           = trayUser32.NewProc("DefWindowProcW")
	procGetMessageW              = trayUser32.NewProc("GetMessageW")
	procTranslateMessage         = trayUser32.NewProc("TranslateMessage")
	procDispatchMessageW         = trayUser32.NewProc("DispatchMessageW")
	procCreateIconFromResourceEx = trayUser32.NewProc("CreateIconFromResourceEx")
	procCreatePopupMenu          = trayUser32.NewProc("CreatePopupMenu")
	procAppendMenuW              = trayUser32.NewProc("AppendMenuW")
	procTrackPopupMenu           = trayUser32.NewProc("TrackPopupMenu")
	procDestroyMenu              = trayUser32.NewProc("DestroyMenu")
	procGetCursorPos             = trayUser32.NewProc("GetCursorPos")
	procSetForegroundWindow      = trayUser32.NewProc("SetForegroundWindow")
	procPostMessageW             = trayUser32.NewProc("PostMessageW")
	procDestroyIcon              = trayUser32.NewProc("DestroyIcon")
	procPostQuitMessage          = trayUser32.NewProc("PostQuitMessage")
	procDestroyWindow            = trayUser32.NewProc("DestroyWindow")
	procLoadIconW                = trayUser32.NewProc("LoadIconW")
	procShellNotifyIconW         = trayShell32.NewProc("Shell_NotifyIconW")
	procGetModuleHandleW         = trayKernel.NewProc("GetModuleHandleW")
	trayWindowProc               = syscall.NewCallback(trayWndProcFn)
)

type wndClassExW struct {
	CbSize        uint32
	Style         uint32
	LpfnWndProc   uintptr
	CbClsExtra    int32
	CbWndExtra    int32
	HInstance     uintptr
	HIcon         uintptr
	HCursor       uintptr
	HbrBackground uintptr
	LpszMenuName  *uint16
	LpszClassName *uint16
	HIconSm       uintptr
}

type notifyIconDataW struct {
	CbSize           uint32
	HWnd             uintptr
	UID              uint32
	UFlags           uint32
	UCallbackMessage uint32
	HIcon            uintptr
	SzTip            [128]uint16
	DwState          uint32
	DwStateMask      uint32
	SzInfo           [256]uint16
	UVersion         uint32
	SzInfoTitle      [64]uint16
	DwInfoFlags      uint32
	GuidItem         [16]byte
	HBalloonIcon     uintptr
}

type winPoint struct {
	X int32
	Y int32
}

type winMsg struct {
	HWnd    uintptr
	Message uint32
	WParam  uintptr
	LParam  uintptr
	Time    uint32
	Pt      winPoint
	Private uint32
}

var (
	trayMu    sync.Mutex
	trayCB    TrayCallbacks
	trayHwnd  uintptr
	trayNid   notifyIconDataW
	trayReady bool
)

func trayIconFromICO(data []byte) uintptr {
	if len(data) < 6 {
		return 0
	}
	count := int(binary.LittleEndian.Uint16(data[4:6]))
	bestScore := -1
	bestOff, bestLen := 0, 0
	for i := 0; i < count; i++ {
		base := 6 + i*16
		if base+16 > len(data) {
			break
		}
		w := int(data[base])
		if w == 0 {
			w = 256
		}
		sz := int(binary.LittleEndian.Uint32(data[base+8 : base+12]))
		off := int(binary.LittleEndian.Uint32(data[base+12 : base+16]))
		if off < 0 || sz <= 0 || off+sz > len(data) {
			continue
		}
		score := 32 - abs(w-32)
		if score > bestScore {
			bestScore, bestOff, bestLen = score, off, sz
		}
	}
	if bestScore < 0 {
		return 0
	}
	buf := data[bestOff : bestOff+bestLen]
	icon, _, _ := procCreateIconFromResourceEx.Call(
		uintptr(unsafe.Pointer(&buf[0])), uintptr(len(buf)), 1, 0x00030000, 0, 0, 0)
	runtime.KeepAlive(data)
	runtime.KeepAlive(buf)
	return icon
}

func abs(v int) int {
	if v < 0 {
		return -v
	}
	return v
}

func trayWndProcFn(hwnd, msg, wParam, lParam uintptr) uintptr {
	switch uint32(msg) {
	case trayCallbackMsg:
		trayMu.Lock()
		cb := trayCB
		trayMu.Unlock()
		switch uint32(lParam) & 0xFFFF {
		case wmLButtonUp, wmLButtonDblClk:
			if cb.OpenStatus != nil {
				go cb.OpenStatus()
			}
		case wmRButtonUp:
			showTrayMenu(hwnd, cb)
		}
		return 0
	case wmClose:
		procDestroyWindow.Call(hwnd)
		return 0
	case wmDestroy:
		procPostQuitMessage.Call(0)
		return 0
	}
	r, _, _ := procDefWindowProcW.Call(hwnd, msg, wParam, lParam)
	return r
}

func showTrayMenu(hwnd uintptr, cb TrayCallbacks) {
	menu, _, _ := procCreatePopupMenu.Call()
	if menu == 0 {
		return
	}
	defer procDestroyMenu.Call(menu)
	appendItem := func(label string, id uintptr) {
		procAppendMenuW.Call(menu, mfString, id, uintptr(unsafe.Pointer(utf16Ptr(label))))
	}
	appendItem("配对", menuPair)
	appendItem("打开状态", menuOpenStatus)
	appendItem("打开日志目录", menuOpenLogs)
	appendItem("检查更新", menuCheckUpdate)
	appendItem("退出方寸", menuQuit)
	var pt winPoint
	procGetCursorPos.Call(uintptr(unsafe.Pointer(&pt)))
	procSetForegroundWindow.Call(hwnd)
	cmd, _, _ := procTrackPopupMenu.Call(menu,
		tpmRightButton|tpmReturnCmd|tpmNoNotify,
		uintptr(pt.X), uintptr(pt.Y), 0, hwnd, 0)
	procPostMessageW.Call(hwnd, wmNull, 0, 0)
	switch cmd {
	case menuPair:
		if cb.Pair != nil {
			go cb.Pair()
		}
	case menuOpenStatus:
		if cb.OpenStatus != nil {
			go cb.OpenStatus()
		}
	case menuOpenLogs:
		if cb.OpenLogs != nil {
			go cb.OpenLogs()
		}
	case menuCheckUpdate:
		if cb.CheckUpdate != nil {
			go cb.CheckUpdate()
		}
	case menuQuit:
		if cb.Quit != nil {
			go cb.Quit()
		}
	}
}

type winTray struct{}

func NewTray() Tray { return &winTray{} }

func (t *winTray) Run(ctx context.Context, icon []byte, tooltip string, cb TrayCallbacks) error {
	if len(icon) == 0 {
		icon = trayIconICO
	}
	trayMu.Lock()
	trayCB = cb
	trayMu.Unlock()
	go func() {
		<-ctx.Done()
		t.Stop()
	}()
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	hInst, _, _ := procGetModuleHandleW.Call(0)
	cls := wndClassExW{
		CbSize:        uint32(unsafe.Sizeof(wndClassExW{})),
		LpfnWndProc:   trayWindowProc,
		HInstance:     hInst,
		LpszClassName: utf16Ptr("FangcunBackendTrayWindow"),
	}
	procRegisterClassExW.Call(uintptr(unsafe.Pointer(&cls)))
	hwnd, _, _ := procCreateWindowExW.Call(
		0, uintptr(unsafe.Pointer(cls.LpszClassName)), uintptr(unsafe.Pointer(utf16Ptr("Fangcun"))),
		0, 0, 0, 0, 0, 0, 0, hInst, 0)
	if hwnd == 0 {
		return nil
	}
	ico := trayIconFromICO(icon)
	if ico == 0 {
		ico, _, _ = procLoadIconW.Call(0, idiApplication)
	}
	nid := notifyIconDataW{
		HWnd:             hwnd,
		UID:              1,
		UFlags:           nifMessage | nifIcon | nifTip,
		UCallbackMessage: trayCallbackMsg,
		HIcon:            ico,
	}
	nid.CbSize = uint32(unsafe.Sizeof(nid))
	tip, _ := syscall.UTF16FromString(tooltip)
	copy(nid.SzTip[:len(nid.SzTip)-1], tip)
	procShellNotifyIconW.Call(nimAdd, uintptr(unsafe.Pointer(&nid)))
	trayMu.Lock()
	trayHwnd = hwnd
	trayNid = nid
	trayReady = true
	trayMu.Unlock()

	var msg winMsg
	for {
		r, _, _ := procGetMessageW.Call(uintptr(unsafe.Pointer(&msg)), 0, 0, 0)
		if int32(r) <= 0 {
			break
		}
		procTranslateMessage.Call(uintptr(unsafe.Pointer(&msg)))
		procDispatchMessageW.Call(uintptr(unsafe.Pointer(&msg)))
	}
	procShellNotifyIconW.Call(nimDelete, uintptr(unsafe.Pointer(&nid)))
	if ico != 0 {
		procDestroyIcon.Call(ico)
	}
	trayMu.Lock()
	trayReady = false
	trayHwnd = 0
	trayMu.Unlock()
	return nil
}

func (t *winTray) Stop() {
	trayMu.Lock()
	hwnd := trayHwnd
	trayMu.Unlock()
	if hwnd != 0 {
		procPostMessageW.Call(hwnd, wmClose, 0, 0)
	}
}

func trayNotify(hwnd uintptr, base notifyIconDataW, title, msg string) {
	nid := base
	nid.UFlags = nifInfo
	nid.HWnd = hwnd
	t, _ := syscall.UTF16FromString(title)
	copy(nid.SzInfoTitle[:len(nid.SzInfoTitle)-1], t)
	m, _ := syscall.UTF16FromString(msg)
	copy(nid.SzInfo[:len(nid.SzInfo)-1], m)
	nid.DwInfoFlags = 0x00000001 // NIIF_INFO
	procShellNotifyIconW.Call(nimModify, uintptr(unsafe.Pointer(&nid)))
}
