//go:build windows

package platform

import (
	"os"
	"os/exec"
	"syscall"
)

// HideConsole 让 Windows 子进程不弹出黑色控制台窗口。
func HideConsole(cmd *exec.Cmd) {
	if cmd == nil {
		return
	}
	if cmd.SysProcAttr == nil {
		cmd.SysProcAttr = &syscall.SysProcAttr{}
	}
	cmd.SysProcAttr.HideWindow = true
	cmd.SysProcAttr.CreationFlags |= 0x08000000 // CREATE_NO_WINDOW
}

// StopProcess 强制结束进程；Windows 没有 SIGTERM，统一用 Kill。
func StopProcess(proc *os.Process) {
	if proc != nil {
		_ = proc.Kill()
	}
}
