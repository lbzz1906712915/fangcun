//go:build windows

package modules

import (
	"os/exec"

	"fangcun-guard/internal/platform"
)

func prepareProcess(cmd *exec.Cmd) {}

func stopProcess(cmd *exec.Cmd) {
	if cmd == nil || cmd.Process == nil {
		return
	}
	platform.StopProcess(cmd.Process)
}
