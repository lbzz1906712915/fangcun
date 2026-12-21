//go:build !windows

package main

import "os/exec"

const isWindowsHost = false

func hideCmd(cmd *exec.Cmd) {}
