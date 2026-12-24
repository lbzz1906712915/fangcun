package updates

import (
	"archive/zip"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

var exitProcess = os.Exit

func (s *Service) handleApply(w http.ResponseWriter, _ *http.Request) {
	info := s.Check(true)
	if errMsg, _ := info["message"].(string); info["updateAvailable"] != true {
		gateway.OK(w, map[string]any{
			"currentVersion": kernelVersion(), "latestVersion": info["latestVersion"],
			"updateAvailable": false, "started": false,
			"message": firstNonEmpty(errMsg, "已是最新版本 "+kernelVersion()),
		})
		return
	}
	if err := s.Apply(info); err != nil {
		gateway.Fail(w, http.StatusBadGateway, "update-failed", err.Error())
		return
	}
	gateway.OK(w, map[string]any{
		"currentVersion": kernelVersion(), "latestVersion": info["latestVersion"],
		"updateAvailable": true, "started": true, "restarting": true,
		"message": "更新已就位，方寸即将重启",
	})
	go func() {
		time.Sleep(700 * time.Millisecond)
		if runtime.GOOS == "windows" {
			// Windows 由下载好的新 EXE 的安装流程停掉旧进程并拉起新服务。
			return
		}
		if s.restart != nil {
			s.restart()
			return
		}
		exitProcess(0)
	}()
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func kernelVersion() string { return currentVersion }

func (s *Service) Apply(info map[string]any) error {
	if runtime.GOOS == "windows" {
		return s.applyWindows(info)
	}
	rawURL, _ := info["url"].(string)
	sha, _ := info["sha256"].(string)
	size, _ := info["size"].(float64)
	if rawURL == "" || sha == "" {
		return errors.New("更新信息不完整（缺少 url 或 sha256）")
	}
	if err := os.MkdirAll(s.paths.UpdateDir, 0o755); err != nil {
		return err
	}
	archive := filepath.Join(s.paths.UpdateDir, "code-update.zip")
	part := archive + ".part"
	h := sha256.New()
	resp, err := (&http.Client{Timeout: 30 * time.Minute}).Get(rawURL)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("下载更新 HTTP %d", resp.StatusCode)
	}
	f, err := os.OpenFile(part, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return err
	}
	n, cpErr := io.Copy(io.MultiWriter(f, h), resp.Body)
	closeErr := f.Close()
	if cpErr != nil {
		_ = os.Remove(part)
		return cpErr
	}
	if closeErr != nil {
		_ = os.Remove(part)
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
	if err := os.Rename(part, archive); err != nil {
		_ = os.Remove(part)
		return err
	}
	stage := filepath.Join(s.paths.UpdateDir, fmt.Sprintf("staged-%d", time.Now().UnixNano()))
	defer os.RemoveAll(stage)
	if err := unzipSafe(archive, stage); err != nil {
		return err
	}
	binPath := findStagedBinary(stage)
	if binPath == "" {
		return errors.New("更新包里没有 fangcun-backend 可执行文件")
	}
	dst := s.paths.Executable
	prev := dst + ".prev"
	if err := copyFile(dst, prev, 0o755); err != nil {
		return fmt.Errorf("备份旧版二进制失败: %w", err)
	}
	rollbackNow := func() {
		_ = os.Rename(prev, dst)
	}
	if err := installFile(binPath, dst, 0o755); err != nil {
		rollbackNow()
		return err
	}
	// 静态资源属代码区，可随代码包更新；runtime 环境目录永远不碰。
	stagedAssets := filepath.Join(stage, "assets")
	if st, err := os.Stat(stagedAssets); err == nil && st.IsDir() {
		if err := syncAssets(stagedAssets, s.paths.AssetsDir); err != nil {
			rollbackNow()
			return err
		}
	}
	if runtime.GOOS == "darwin" && s.paths.AppBundleDir != "" {
		_ = ResignBundle(s.paths.AppBundleDir)
	}
	// 标记交给托盘父进程：新版拉起后探活失败就自动用 .prev 回滚。
	pending := map[string]any{
		"target": dst, "prev": prev,
		"fromVersion": currentVersion, "toVersion": info["latestVersion"],
		"createdAt": time.Now().Format(time.RFC3339),
	}
	pendingPath := filepath.Join(s.paths.StateDir, "update-pending.json")
	if err := kernel.WriteJSONAtomic(pendingPath, pending, 0o600); err != nil {
		rollbackNow()
		return err
	}
	s.log.Printf("代码热更新完成: %s -> %s", currentVersion, info["latestVersion"])
	return nil
}

func copyFile(src, dst string, perm os.FileMode) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := dst + ".tmp"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, perm)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		_ = out.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Chmod(tmp, perm); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, dst); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

func findStagedBinary(root string) string {
	candidates := []string{
		"fangcun-backend",
		"bin/fangcun-backend",
		"Contents/MacOS/fangcun-backend",
	}
	for _, rel := range candidates {
		p := filepath.Join(root, rel)
		if st, err := os.Stat(p); err == nil && !st.IsDir() {
			return p
		}
	}
	return ""
}

func installFile(src, dst string, perm os.FileMode) error {
	if dst == "" {
		return errors.New("当前可执行文件路径为空")
	}
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	tmp := dst + ".new"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, perm)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		_ = out.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := out.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Chmod(tmp, perm); err != nil {
		return err
	}
	if err := os.Rename(tmp, dst); err != nil {
		return err
	}
	return nil
}

func syncAssets(src, dst string) error {
	if err := os.MkdirAll(dst, 0o755); err != nil {
		return err
	}
	return filepath.Walk(src, func(path string, info os.FileInfo, walkErr error) error {
		if walkErr != nil {
			return walkErr
		}
		rel, err := filepath.Rel(src, path)
		if err != nil || rel == "." {
			return err
		}
		target := filepath.Join(dst, rel)
		if info.IsDir() {
			return os.MkdirAll(target, 0o755)
		}
		return installFile(path, target, info.Mode().Perm())
	})
}

// ResignBundle 用固定证书重签整个 App 包，钥匙串里没有这张证书时再退回临时签名。
// 热更新只换二进制，TCC 按指定要求认应用，每次重签都用临时签名会让完全磁盘访问权限失效。
func ResignBundle(bundle string) error {
	if _, err := os.Stat(bundle); err != nil {
		return nil
	}
	id := strings.TrimSpace(os.Getenv("FANGCUN_SIGN_ID"))
	if id == "" {
		id = "Fangcun Local Signing"
	}
	if !hasSignIdentity(id) {
		id = "-"
	}
	worker := filepath.Join(bundle, "Contents", "MacOS", "model3d-worker")
	if st, err := os.Stat(worker); err == nil && !st.IsDir() {
		if err := runQuiet("codesign", "--force", "--sign", id, worker); err != nil {
			return err
		}
	}
	if err := runQuiet("codesign", "--force", "--sign", id, bundle); err != nil {
		return err
	}
	return nil
}

func hasSignIdentity(id string) bool {
	out, err := exec.Command("security", "find-identity", "-v", "-p", "codesigning").Output()
	if err != nil {
		return false
	}
	return strings.Contains(string(out), `"`+id+`"`)
}

func unzipSafe(archive, dest string) error {
	zr, err := zip.OpenReader(archive)
	if err != nil {
		return err
	}
	defer zr.Close()
	if err := os.MkdirAll(dest, 0o755); err != nil {
		return err
	}
	for _, f := range zr.File {
		clean := filepath.Clean(filepath.FromSlash(f.Name))
		if filepath.IsAbs(f.Name) || clean == ".." || strings.HasPrefix(clean, ".."+string(os.PathSeparator)) {
			return fmt.Errorf("更新包含越界路径: %s", f.Name)
		}
		target := filepath.Join(dest, clean)
		if f.FileInfo().IsDir() {
			if err := os.MkdirAll(target, 0o755); err != nil {
				return err
			}
			continue
		}
		if f.Mode()&os.ModeSymlink != 0 {
			return fmt.Errorf("更新包不支持符号链接: %s", f.Name)
		}
		if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
			return err
		}
		rc, err := f.Open()
		if err != nil {
			return err
		}
		mode := f.Mode().Perm()
		if mode == 0 {
			mode = 0o644
		}
		out, err := os.OpenFile(target, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, mode|0o600)
		if err != nil {
			rc.Close()
			return err
		}
		_, cpErr := io.Copy(out, rc)
		closeErr := out.Close()
		rc.Close()
		if cpErr != nil {
			return cpErr
		}
		if closeErr != nil {
			return closeErr
		}
	}
	return nil
}
