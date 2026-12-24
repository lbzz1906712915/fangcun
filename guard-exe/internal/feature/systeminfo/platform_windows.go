//go:build windows

package systeminfo

import (
	"errors"
	"syscall"
	"unsafe"
)

var (
	kernel32              = syscall.NewLazyDLL("kernel32.dll")
	procGetDiskFreeSpaceW = kernel32.NewProc("GetDiskFreeSpaceExW")
)

func closeProcess(pid int) error {
	return errors.New("当前平台不支持关闭进程")
}

func diskUsagePercent() (float64, bool) {
	root, err := syscall.UTF16PtrFromString(`C:\`)
	if err != nil {
		return 0, false
	}
	var avail, total, free uint64
	r, _, _ := procGetDiskFreeSpaceW.Call(
		uintptr(unsafe.Pointer(root)),
		uintptr(unsafe.Pointer(&avail)),
		uintptr(unsafe.Pointer(&total)),
		uintptr(unsafe.Pointer(&free)),
	)
	if r == 0 || total == 0 {
		return 0, false
	}
	return float64(total-avail) / float64(total) * 100, true
}
