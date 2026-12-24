package files

import (
	"os"
	"syscall"
)

var (
	drivesKernel32       = syscall.NewLazyDLL("kernel32.dll")
	procGetLogicalDrives = drivesKernel32.NewProc("GetLogicalDrives")
)

// listDriveRoots 返回 Windows 上实际可访问的逻辑盘根路径（C:\、D:\ …）。
func listDriveRoots() []string {
	mask, _, _ := procGetLogicalDrives.Call()
	out := make([]string, 0, 4)
	for i := 0; i < 26; i++ {
		if mask&(1<<uint(i)) == 0 {
			continue
		}
		root := string(rune('A'+i)) + `:\`
		if st, err := os.Stat(root); err == nil && st.IsDir() {
			out = append(out, root)
		}
	}
	return out
}
