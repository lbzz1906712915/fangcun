//go:build windows

package updates

import (
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync/atomic"
	"time"

	"fangcun-guard/internal/platform"
)

var winApplyBusy atomic.Bool

// applyWindows 立刻回包并在后台下载新版 FangcunGuard.exe、校验后拉起新包的 install 流程。
// 正在运行的 EXE 不能自覆盖，由更新目录里的新文件负责停旧服务、替换 ProgramDir 与重启。
func (s *Service) applyWindows(info map[string]any) error {
	rawURL, _ := info["url"].(string)
	sha, _ := info["sha256"].(string)
	size, _ := info["size"].(float64)
	if rawURL == "" || sha == "" {
		return errors.New("更新信息不完整（缺少 url 或 sha256）")
	}
	if !winApplyBusy.CompareAndSwap(false, true) {
		return nil // 已有一次更新在跑，不重复下载
	}
	go func() {
		if err := s.applyWindowsDownload(rawURL, sha, size, info["latestVersion"]); err != nil {
			winApplyBusy.Store(false)
			if s.log != nil {
				s.log.Printf("Windows 更新失败: %v", err)
			}
		}
	}()
	return nil
}

func (s *Service) applyWindowsDownload(rawURL, sha string, size float64, latest any) error {
	if err := os.MkdirAll(s.paths.UpdateDir, 0o755); err != nil {
		return err
	}
	finalExe := filepath.Join(s.paths.UpdateDir, "FangcunGuard.exe")
	part := finalExe + ".part"
	client := &http.Client{Timeout: 30 * time.Minute}
	resp, err := client.Get(rawURL)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("下载更新 HTTP %d", resp.StatusCode)
	}
	f, err := os.OpenFile(part, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return err
	}
	h := sha256.New()
	n, cpErr := io.Copy(io.MultiWriter(f, h), resp.Body)
	closeErr := f.Close()
	if cpErr != nil || closeErr != nil {
		_ = os.Remove(part)
		if cpErr != nil {
			return cpErr
		}
		return closeErr
	}
	sum := hex.EncodeToString(h.Sum(nil))
	if !strings.EqualFold(sum, sha) {
		_ = os.Remove(part)
		return fmt.Errorf("更新包 sha256 不匹配：期望 %s 实际 %s", sha, sum)
	}
	if size > 0 && int64(n) != int64(size) {
		_ = os.Remove(part)
		return fmt.Errorf("更新包大小不匹配：期望 %.0f 实际 %d", size, n)
	}
	_ = os.Remove(finalExe)
	if err := os.Rename(part, finalExe); err != nil {
		_ = os.Remove(part)
		return err
	}
	if s.log != nil {
		s.log.Printf("Windows 更新包已下载校验通过 v%v，启动安装器", latest)
	}
	// 给 /api/v1/update/apply 的回包留出时间，再让新 EXE 的安装流程停旧进程、替换并重启。
	time.Sleep(1200 * time.Millisecond)
	cmd := exec.Command(finalExe, "install")
	platform.HideConsole(cmd)
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("启动更新安装器失败: %w", err)
	}
	return nil
}
