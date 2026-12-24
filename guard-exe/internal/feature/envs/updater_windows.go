//go:build windows

package envs

import (
	"os/exec"
	"syscall"
)

// detachProcess 让独立更新进程与守护分离，父进程退出不会把它带走。
func detachProcess(cmd *exec.Cmd) {
	if cmd.SysProcAttr == nil {
		cmd.SysProcAttr = &syscall.SysProcAttr{}
	}
	cmd.SysProcAttr.HideWindow = true
	cmd.SysProcAttr.CreationFlags |= 0x00000008 | 0x08000000 // DETACHED_PROCESS | CREATE_NO_WINDOW
}
