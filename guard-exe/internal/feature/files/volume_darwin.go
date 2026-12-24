//go:build darwin

package files

import (
	"bytes"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"

	"golang.org/x/sys/unix"
)

var rootVolume struct {
	sync.Once
	name string
}

func volumeForPath(target string) (string, string) {
	var st unix.Statfs_t
	if err := unix.Statfs(target, &st); err != nil {
		return "", ""
	}
	raw := st.Mntonname[:]
	if i := bytes.IndexByte(raw, 0); i >= 0 {
		raw = raw[:i]
	}
	mount := strings.TrimRight(string(raw), "/")
	if mount == "" {
		mount = "/"
	}
	// APFS 的 Data/Preboot 等内部卷不是 Finder 里的盘，统一归到根盘 Macintosh HD。
	if strings.HasPrefix(mount, "/System/Volumes/") {
		mount = "/"
	}
	if mount != "/" {
		if name := filepath.Base(mount); name != "" && name != "." && name != "/" {
			return name, mount
		}
	}
	return rootVolumeName(), "/"
}

func rootVolumeName() string {
	rootVolume.Do(func() {
		if entries, err := os.ReadDir("/Volumes"); err == nil {
			for _, e := range entries {
				p := filepath.Join("/Volumes", e.Name())
				if link, err := os.Readlink(p); err == nil && (link == "/" || link == "/.") {
					rootVolume.name = e.Name()
					return
				}
			}
		}
		if out, err := exec.Command("/usr/sbin/diskutil", "info", "/").Output(); err == nil {
			for _, line := range strings.Split(string(out), "\n") {
				t := strings.TrimSpace(line)
				if strings.HasPrefix(t, "Volume Name:") {
					if v := strings.TrimSpace(strings.TrimPrefix(t, "Volume Name:")); v != "" {
						rootVolume.name = v
						return
					}
				}
			}
		}
		rootVolume.name = "Macintosh HD"
	})
	return rootVolume.name
}
