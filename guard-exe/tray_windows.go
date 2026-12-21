//go:build windows

package main

import (
	"encoding/binary"
	"fmt"
	"os"
	"os/exec"
	"runtime"
	"syscall"
	"unsafe"
)

const (
	wmDestroy       = 0x0002
	wmApp           = 0x8000
	trayCallbackMsg = wmApp + 1
	wmLButtonUp     = 0x0202
	wmLButtonDblClk = 0x0203
	wmRButtonUp     = 0x0205
	wmNull          = 0x0000
	nimAdd          = 0
	nimDelete       = 2
	nifMessage      = 0x00000001
	nifIcon         = 0x00000002
	nifTip          = 0x00000004
	mfString        = 0x00000000
	tpmRightButton  = 0x0002
	tpmReturnCmd    = 0x0100
	tpmNoNotify     = 0x0080
	smCxIcon        = 32
	smCyIcon        = 33
	idiApplication  = 32512
	menuOpenStatus  = 1001
	menuOpenLogs    = 1002
	menuCheckUpdate = 1003
	menuUninstall   = 1004
	menuQuit        = 1005
	mbYesNo         = 0x00000004
	mbIconQuestion  = 0x00000020
	mbOK            = 0x00000000
	mbIconInfo      = 0x00000040
	mbIconError     = 0x00000010
	idYes           = 6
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
	procGetSystemMetrics         = trayUser32.NewProc("GetSystemMetrics")
	procDestroyIcon              = trayUser32.NewProc("DestroyIcon")
	procPostQuitMessage          = trayUser32.NewProc("PostQuitMessage")
	procMessageBoxW              = trayUser32.NewProc("MessageBoxW")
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

func utf16Ptr(s string) *uint16 {
	u, err := syscall.UTF16PtrFromString(s)
	if err != nil {
		return nil
	}
	return u
}

func trayIconFromEmbedded() uintptr {
	data, err := embeddedAssets.ReadFile("assets/fangcun.ico")
	if err != nil || len(data) < 6 {
		return 0
	}
	count := int(binary.LittleEndian.Uint16(data[4:6]))
	bestSize := -1
	bestOff := 0
	bestLen := 0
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
		// 托盘图标优先选 32px（或最接近 32 的尺寸）
		score := w
		if w == 32 {
			score = 1000
		} else if w == 48 {
			score = 900
		} else if w == 256 {
			score = 100
		}
		if score > bestSize {
			bestSize = score
			bestOff = off
			bestLen = sz
		}
	}
	if bestSize < 0 {
		return 0
	}
	buf := data[bestOff : bestOff+bestLen]
	icon, _, _ := procCreateIconFromResourceEx.Call(
		uintptr(unsafe.Pointer(&buf[0])), uintptr(len(buf)), 1, 0x00030000, 0, 0, 0)
	runtime.KeepAlive(data)
	runtime.KeepAlive(buf)
	return icon
}

func trayWndProcFn(hwnd, msg, wParam, lParam uintptr) uintptr {
	switch uint32(msg) {
	case trayCallbackMsg:
		switch uint32(lParam) & 0xFFFF {
		case wmLButtonUp, wmLButtonDblClk:
			openTrayURL()
		case wmRButtonUp:
			showTrayMenu(hwnd)
		}
		return 0
	case wmDestroy:
		procPostQuitMessage.Call(0)
		return 0
	}
	r, _, _ := procDefWindowProcW.Call(hwnd, msg, wParam, lParam)
	return r
}

func openTrayURL() {
	cmd := exec.Command("rundll32", "url.dll,FileProtocolHandler",
		fmt.Sprintf("http://127.0.0.1:%d/", config().Port))
	hideCmd(cmd)
	_ = cmd.Start()
}

func openLogsDir() {
	cmd := exec.Command("explorer.exe", appPaths().LogsDir)
	hideCmd(cmd)
	_ = cmd.Start()
}

func quitFromTray() {
	logf("托盘菜单退出守护")
	frpcMgr.stop()
	supervisor.Stop()
	os.Exit(0)
}

func showMessageBox(hwnd uintptr, title, text string, flags uintptr) uintptr {
	r, _, _ := procMessageBoxW.Call(hwnd,
		uintptr(unsafe.Pointer(utf16Ptr(text))),
		uintptr(unsafe.Pointer(utf16Ptr(title))), flags)
	return r
}

func showTrayMenu(hwnd uintptr) {
	menu, _, _ := procCreatePopupMenu.Call()
	if menu == 0 {
		return
	}
	defer procDestroyMenu.Call(menu)
	procAppendMenuW.Call(menu, mfString, menuOpenStatus, uintptr(unsafe.Pointer(utf16Ptr("打开方寸守护状态页"))))
	procAppendMenuW.Call(menu, mfString, menuOpenLogs, uintptr(unsafe.Pointer(utf16Ptr("打开日志目录"))))
	procAppendMenuW.Call(menu, mfString, menuCheckUpdate, uintptr(unsafe.Pointer(utf16Ptr("检查更新"))))
	procAppendMenuW.Call(menu, mfString, menuUninstall, uintptr(unsafe.Pointer(utf16Ptr("卸载 Fangcun Guard..."))))
	procAppendMenuW.Call(menu, mfString, menuQuit, uintptr(unsafe.Pointer(utf16Ptr("退出守护"))))
	var pt winPoint
	procGetCursorPos.Call(uintptr(unsafe.Pointer(&pt)))
	procSetForegroundWindow.Call(hwnd)
	cmd, _, _ := procTrackPopupMenu.Call(menu,
		tpmRightButton|tpmReturnCmd|tpmNoNotify,
		uintptr(pt.X), uintptr(pt.Y), 0, hwnd, 0)
	procPostMessageW.Call(hwnd, wmNull, 0, 0)
	switch cmd {
	case menuOpenStatus:
		openTrayURL()
	case menuOpenLogs:
		openLogsDir()
	case menuCheckUpdate:
		go trayCheckUpdate(hwnd)
	case menuUninstall:
		go trayUninstall(hwnd)
	case menuQuit:
		quitFromTray()
	}
}

func trayCheckUpdate(hwnd uintptr) {
	info, err := fetchLatestRelease(true)
	if err != nil {
		showMessageBox(hwnd, "方寸守护", "检查更新失败：\n"+err.Error(), mbOK|mbIconError)
		return
	}
	if compareVersions(appVersion, info.VersionName) >= 0 {
		showMessageBox(hwnd, "方寸守护", fmt.Sprintf("已是最新版本 %s（当前 %s）", info.VersionName, appVersion), mbOK|mbIconInfo)
		return
	}
	msg := fmt.Sprintf("发现新版本 %s（当前 %s）\n大小 %.1f MB\n\n现在下载并更新吗？更新时守护会自动重启。",
		info.VersionName, appVersion, float64(info.Size)/1024/1024)
	r := showMessageBox(hwnd, "方寸守护 · 检查更新", msg, mbYesNo|mbIconQuestion)
	if r != idYes {
		return
	}
	go func() {
		if err := downloadAndInstallUpdate(info); err != nil {
			logf("更新失败: %v", err)
			showMessageBox(hwnd, "方寸守护 · 更新失败", err.Error(), mbOK|mbIconError)
		}
	}()
	showMessageBox(hwnd, "方寸守护", "正在后台下载并校验更新，完成后会自动重启服务。", mbOK|mbIconInfo)
}

func trayUninstall(hwnd uintptr) {
	r := showMessageBox(hwnd, "方寸守护 · 卸载",
		"将停止守护服务，并删除程序、计划任务、快捷方式和全部数据（配置、日志、会话、缓存）。\n\n确定卸载吗？",
		mbYesNo|mbIconQuestion)
	if r != idYes {
		return
	}
	launchUninstall(true)
}

// trayStart 在系统托盘显示方寸图标并进入消息循环（不阻塞调用方）。
func trayStart() {
	go func() {
		runtime.LockOSThread()
		defer runtime.UnlockOSThread()
		hInst, _, _ := procGetModuleHandleW.Call(0)
		cls := wndClassExW{
			CbSize:        uint32(unsafe.Sizeof(wndClassExW{})),
			LpfnWndProc:   trayWindowProc,
			HInstance:     hInst,
			LpszClassName: utf16Ptr("FangcunGuardTrayWindow"),
		}
		atom, _, err := procRegisterClassExW.Call(uintptr(unsafe.Pointer(&cls)))
		if atom == 0 {
			logf("注册托盘窗口类失败: %v", err)
			return
		}
		hwnd, _, err := procCreateWindowExW.Call(
			0, uintptr(unsafe.Pointer(cls.LpszClassName)), uintptr(unsafe.Pointer(utf16Ptr("FangcunGuard"))),
			0, 0, 0, 0, 0, 0, 0, hInst, 0)
		if hwnd == 0 {
			logf("创建托盘窗口失败: %v", err)
			return
		}
		icon := trayIconFromEmbedded()
		if icon == 0 {
			icon, _, _ = trayUser32.NewProc("LoadIconW").Call(0, idiApplication)
		}
		nid := notifyIconDataW{
			HWnd:             hwnd,
			UID:              1,
			UFlags:           nifMessage | nifIcon | nifTip,
			UCallbackMessage: trayCallbackMsg,
			HIcon:            icon,
		}
		nid.CbSize = uint32(unsafe.Sizeof(nid))
		tip, _ := syscall.UTF16FromString("方寸守护 · 运行中")
		copy(nid.SzTip[:], tip)
		ret, _, err := procShellNotifyIconW.Call(nimAdd, uintptr(unsafe.Pointer(&nid)))
		if ret == 0 {
			logf("添加托盘图标失败: %v", err)
		} else {
			logf("托盘图标已显示")
		}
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
		if icon != 0 {
			procDestroyIcon.Call(icon)
		}
	}()
}

var _ = fmt.Sprintf
