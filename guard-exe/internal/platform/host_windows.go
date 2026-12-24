//go:build windows

package platform

import (
	"os/exec"
	"syscall"
	"unsafe"
)

var (
	user32          = syscall.NewLazyDLL("user32.dll")
	procMessageBoxW = user32.NewProc("MessageBoxW")

	mbOK           = uintptr(0x00000000)
	mbYesNo        = uintptr(0x00000004)
	mbIconError    = uintptr(0x00000010)
	mbIconQuestion = uintptr(0x00000020)
	mbIconInfo     = uintptr(0x00000040)
	idYes          = uintptr(6)
)

func utf16Ptr(s string) *uint16 {
	u, err := syscall.UTF16PtrFromString(s)
	if err != nil {
		return nil
	}
	return u
}

func messageBox(title, msg string, flags uintptr) uintptr {
	r, _, _ := procMessageBoxW.Call(0,
		uintptr(unsafe.Pointer(utf16Ptr(msg))),
		uintptr(unsafe.Pointer(utf16Ptr(title))), flags)
	return r
}

func OpenURL(url string) error {
	cmd := exec.Command("rundll32", "url.dll,FileProtocolHandler", url)
	HideConsole(cmd)
	return cmd.Start()
}

func OpenDir(path string) error {
	cmd := exec.Command("explorer", path)
	HideConsole(cmd)
	return cmd.Start()
}

func ShowAlert(title, msg string) {
	messageBox(title, msg, mbOK|mbIconInfo)
}

func Confirm(title, msg string) bool {
	return messageBox(title, msg, mbYesNo|mbIconQuestion) == idYes
}

// Notify 用托盘图标的气泡提示；没有托盘时退回不打扰的静默。
func Notify(title, msg string) {
	trayMu.Lock()
	hwnd := trayHwnd
	nid := trayNid
	ready := trayReady
	trayMu.Unlock()
	if !ready || hwnd == 0 {
		return
	}
	// SHELLNOTIFYICONDATAW 的 SzInfoTitle/SzInfo 需要重建结构体，直接走托盘消息。
	trayNotify(hwnd, nid, title, msg)
}

var _ = mbIconError
