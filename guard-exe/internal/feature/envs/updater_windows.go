//go:build windows

package envs

import "os/exec"

func detachProcess(cmd *exec.Cmd) {}
