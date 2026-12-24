package overview

import (
	"crypto/rand"
	"encoding/hex"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"strings"

	"fangcun-guard/internal/kernel"
)

// instanceID 保持与旧版一致：Mac 用 host:uid，Windows 用首次生成并落盘的 win-xxx，
// 这样升级后 APP 里登记的是同一台设备。
func instanceID() string {
	host, _ := os.Hostname()
	if runtime.GOOS != "windows" {
		return fmt.Sprintf("%s:%d", host, os.Getuid())
	}
	p := kernel.DefaultPaths()
	target := filepath.Join(p.StateDir, "instance-id")
	if raw, err := os.ReadFile(target); err == nil {
		if v := strings.TrimSpace(string(raw)); v != "" {
			return v
		}
	}
	b := make([]byte, 8)
	_, _ = rand.Read(b)
	v := "win-" + hex.EncodeToString(b)
	_ = os.MkdirAll(filepath.Dir(target), 0o755)
	_ = os.WriteFile(target, []byte(v), 0o600)
	return v
}

func editionName() string {
	if runtime.GOOS == "windows" {
		return "lite"
	}
	return "full"
}
