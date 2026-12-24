//go:build darwin

package systeminfo

import "syscall"

func closeProcess(pid int) error {
	return syscall.Kill(pid, syscall.SIGTERM)
}

func diskUsagePercent() (float64, bool) {
	var stat syscall.Statfs_t
	if err := syscall.Statfs("/", &stat); err != nil || stat.Blocks == 0 {
		return 0, false
	}
	return float64(stat.Blocks-stat.Bavail) / float64(stat.Blocks) * 100, true
}
