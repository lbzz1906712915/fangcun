//go:build !windows

package platform

import (
	"os"
	"os/exec"
)

func HideConsole(cmd *exec.Cmd) {}

func StopProcess(proc *os.Process) {
	if proc == nil {
		return
	}
	_ = proc.Signal(os.Interrupt)
}
