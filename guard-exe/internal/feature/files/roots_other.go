//go:build !windows

package files

import "path/filepath"

func userFolder(kind, home, fallback string) string {
	return filepath.Join(home, fallback)
}
