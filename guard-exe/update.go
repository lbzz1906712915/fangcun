package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

type releaseInfo struct {
	Project     string `json:"project"`
	VersionName string `json:"versionName"`
	Size        int64  `json:"size"`
	SHA256      string `json:"sha256"`
	URL         string `json:"url"`
	PublishedAt string `json:"publishedAt"`
}

type updateCache struct {
	mu        sync.Mutex
	checkedAt time.Time
	info      releaseInfo
	err       error
}

var releaseCache = &updateCache{}

func compareVersions(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(strings.TrimSpace(a), "v"), ".")
	pb := strings.Split(strings.TrimPrefix(strings.TrimSpace(b), "v"), ".")
	n := len(pa)
	if len(pb) > n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		va, vb := 0, 0
		if i < len(pa) {
			va, _ = strconv.Atoi(pa[i])
		}
		if i < len(pb) {
			vb, _ = strconv.Atoi(pb[i])
		}
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	return 0
}

func fetchLatestRelease(force bool) (releaseInfo, error) {
	releaseCache.mu.Lock()
	defer releaseCache.mu.Unlock()
	if !force && !releaseCache.checkedAt.IsZero() && time.Since(releaseCache.checkedAt) < 5*time.Minute {
		return releaseCache.info, releaseCache.err
	}
	user := loadConfig()
	base := strings.TrimRight(user.MacBase, "/")
	if base == "" {
		base = defaultMacBase
	}
	info, err := fetchManifestRelease(base)
	releaseCache.checkedAt = time.Now()
	releaseCache.info = info
	releaseCache.err = err
	return info, err
}

func fetchManifestRelease(base string) (releaseInfo, error) {
	var info releaseInfo
	client := &http.Client{Timeout: 8 * time.Second}
	resp, err := client.Get(base + "/dl/versions.json")
	if err != nil {
		return info, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return info, fmt.Errorf("versions.json HTTP %d", resp.StatusCode)
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return info, err
	}
	var doc struct {
		Items []releaseInfo `json:"items"`
	}
	if err := json.Unmarshal(raw, &doc); err != nil {
		return info, err
	}
	for _, it := range doc.Items {
		if it.Project == "fangcun-guard-windows" {
			it.URL = strings.TrimSpace(it.URL)
			if it.URL == "" {
				it.URL = "/dl/FangcunGuard.exe"
			}
			if strings.HasPrefix(it.URL, "/") {
				it.URL = base + it.URL
			}
			return it, nil
		}
	}
	return info, fmt.Errorf("清单里没有 fangcun-guard-windows")
}

func updateInfoMap(info releaseInfo, err error) map[string]any {
	out := map[string]any{
		"ok":              true,
		"supported":       true,
		"currentVersion":  appVersion,
		"latestVersion":   appVersion,
		"updateAvailable": false,
		"phase":           "idle",
		"message":         "",
		"downloaded":      0,
		"total":           0,
		"checkedAt":       time.Now().UTC().Format(time.RFC3339),
		"source":          strings.TrimRight(loadConfig().MacBase, "/") + "/dl/versions.json",
		"auto":            true,
		"intervalSec":     3600,
	}
	if err != nil {
		out["message"] = "检查更新失败: " + err.Error()
		return out
	}
	out["latestVersion"] = info.VersionName
	out["size"] = info.Size
	out["sha256"] = info.SHA256
	out["url"] = info.URL
	out["publishedAt"] = info.PublishedAt
	if compareVersions(appVersion, info.VersionName) < 0 && info.SHA256 != "" {
		out["updateAvailable"] = true
		out["message"] = fmt.Sprintf("发现新版本 %s（当前 %s）", info.VersionName, appVersion)
	}
	return out
}

func downloadAndInstallUpdate(info releaseInfo) error {
	if info.URL == "" || info.SHA256 == "" {
		return fmt.Errorf("更新信息不完整")
	}
	dir := filepath.Join(appPaths().DataDir, "update")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	finalExe := filepath.Join(dir, "FangcunGuard.exe")
	part := finalExe + ".part"
	client := &http.Client{Timeout: 30 * time.Minute}
	resp, err := client.Get(info.URL)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return fmt.Errorf("下载更新 HTTP %d", resp.StatusCode)
	}
	f, err := os.OpenFile(part, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return err
	}
	h := sha256.New()
	n, copyErr := io.Copy(io.MultiWriter(f, h), resp.Body)
	closeErr := f.Close()
	if copyErr != nil {
		_ = os.Remove(part)
		return copyErr
	}
	if closeErr != nil {
		_ = os.Remove(part)
		return closeErr
	}
	sum := hex.EncodeToString(h.Sum(nil))
	if !strings.EqualFold(sum, info.SHA256) {
		_ = os.Remove(part)
		return fmt.Errorf("更新包 sha256 不匹配: 期望 %s 实际 %s", info.SHA256, sum)
	}
	if info.Size > 0 && n != info.Size {
		_ = os.Remove(part)
		return fmt.Errorf("更新包大小不匹配: 期望 %d 实际 %d", info.Size, n)
	}
	_ = os.Remove(finalExe)
	if err := os.Rename(part, finalExe); err != nil {
		_ = os.Remove(part)
		return err
	}
	logf("更新包已下载校验通过 v%s sha256=%s，启动安装", info.VersionName, sum)
	cmd := exec.Command(finalExe, "install")
	hideCmd(cmd)
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("启动更新安装失败: %w", err)
	}
	return nil
}

func checkAndApplyUpdate(force bool) (releaseInfo, error) {
	info, err := fetchLatestRelease(force)
	if err != nil {
		return info, err
	}
	if compareVersions(appVersion, info.VersionName) >= 0 {
		return info, nil
	}
	if err := downloadAndInstallUpdate(info); err != nil {
		return info, err
	}
	return info, nil
}
