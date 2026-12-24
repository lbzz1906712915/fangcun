//go:build windows

package files

import (
	"os"
	"path/filepath"
	"strings"

	"golang.org/x/sys/windows"
)

// userFolder 优先走 Windows 已知文件夹，兼容 OneDrive 或用户改过位置的桌面/文档/下载。
func userFolder(kind, home, fallback string) string {
	var id *windows.KNOWNFOLDERID
	switch kind {
	case "downloads":
		id = windows.FOLDERID_Downloads
	case "documents":
		id = windows.FOLDERID_Documents
	case "desktop":
		id = windows.FOLDERID_Desktop
	}
	if id != nil {
		if p, err := windows.KnownFolderPath(id, windows.KF_FLAG_DEFAULT); err == nil {
			p = strings.TrimSpace(p)
			if p != "" {
				if st, err := os.Stat(p); err == nil && st.IsDir() {
					return p
				}
			}
		}
	}
	return filepath.Join(home, fallback)
}
