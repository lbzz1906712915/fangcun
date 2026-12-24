//go:build !darwin && !windows

package systeminfo

import "errors"

func closeProcess(pid int) error { return errors.New("当前平台不支持关闭进程") }

func diskUsagePercent() (float64, bool) { return 0, false }
