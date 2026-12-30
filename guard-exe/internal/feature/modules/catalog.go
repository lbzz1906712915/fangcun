package modules

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// candidateBases 优先走本机底座自己托管的下载路由，失败再回落配置的更新通道；
// Mac 全量版本身就是更新通道的源，绕公网隧道回连自己会把几 MB 的包拖慢到几十秒。
func (m *Manager) candidateBases() []string {
	var out []string
	seen := map[string]bool{}
	add := func(raw string) {
		base := strings.TrimRight(strings.TrimSpace(raw), "/")
		if base == "" || seen[base] {
			return
		}
		seen[base] = true
		out = append(out, base)
	}
	add(m.opts.LocalBaseURL)
	add(m.baseURL())
	return out
}

// RefreshIndex 拉取更新通道的模块索引，失败时保留旧缓存，保证离线也能显示上次已知包大小。
func (m *Manager) RefreshIndex(maxAge, timeout time.Duration) error {
	if maxAge > 0 && m.indexFresh(maxAge) {
		return nil
	}
	bases := m.candidateBases()
	if len(bases) == 0 {
		return errors.New("未配置更新通道")
	}
	client := &http.Client{Timeout: timeout}
	var idx PackageIndex
	var lastErr error
	for _, base := range bases {
		var cur PackageIndex
		if err := httpGetJSON(client, packageIndexURL(base), &cur); err != nil {
			lastErr = err
			continue
		}
		idx = cur
		lastErr = nil
		break
	}
	if lastErr != nil {
		return lastErr
	}
	if idx.SchemaVersion != 0 && idx.SchemaVersion != 1 {
		return fmt.Errorf("模块索引 schemaVersion=%d 不支持", idx.SchemaVersion)
	}
	m.storeIndex(idx)
	return nil
}

func (m *Manager) storeIndex(idx PackageIndex) {
	m.mu.Lock()
	m.index = &idx
	m.indexAt = time.Now()
	m.mu.Unlock()
	_ = writeJSONAtomic(m.indexPath(), idx, 0o644)
	go m.autoUpdateInstalled()
}

// ApplyIndex 接收主机推送的模块索引，不向更新通道拉取。
func (m *Manager) ApplyIndex(idx PackageIndex) error {
	if idx.SchemaVersion != 0 && idx.SchemaVersion != 1 {
		return fmt.Errorf("模块索引 schemaVersion=%d 不支持", idx.SchemaVersion)
	}
	m.storeIndex(idx)
	return nil
}

func (m *Manager) SnapshotIndex() (PackageIndex, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.index == nil {
		return PackageIndex{}, false
	}
	return *m.index, true
}

// autoUpdateInstalled 只升级已安装且新索引里有更新版本的模块包，由启动同步或主机推送触发。
func (m *Manager) autoUpdateInstalled() {
	m.mu.Lock()
	if m.stopped || m.index == nil {
		m.mu.Unlock()
		return
	}
	latest := make(map[string]string, len(m.index.Packages))
	for _, p := range m.index.Packages {
		latest[p.ID] = p.Version
	}
	var ids []string
	for id, inst := range m.registry {
		target := strings.TrimSpace(latest[id])
		if target == "" || compareVersions(inst.Version, target) >= 0 || m.installing[id] {
			continue
		}
		ids = append(ids, id)
	}
	m.mu.Unlock()
	for _, id := range ids {
		m.logf("模块 %s 发现新版本 %s，开始自动更新", id, latest[id])
		m.startInstallAsync(id)
	}
}

// distributeIndex 把最新模块索引推给同一订阅下的子机，子机收到后自行拉包并热更新。
func (m *Manager) distributeIndex(ctx context.Context, idx PackageIndex) map[string]any {
	if m.opts.PeerBases == nil {
		return map[string]any{"enabled": false}
	}
	bases, err := m.opts.PeerBases(ctx)
	if err != nil {
		m.logf("列举子机失败: %v", err)
		return map[string]any{"enabled": true, "error": err.Error()}
	}
	body, _ := json.Marshal(idx)
	client := &http.Client{Timeout: 20 * time.Second}
	results := make([]map[string]any, 0, len(bases))
	for _, base := range bases {
		target := strings.TrimRight(strings.TrimSpace(base), "/") + "/api/v1/modules/apply"
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, target, bytes.NewReader(body))
		if err != nil {
			results = append(results, map[string]any{"base": base, "ok": false, "error": err.Error()})
			continue
		}
		req.Header.Set("Content-Type", "application/json")
		if m.opts.PeerToken != nil {
			if tok := strings.TrimSpace(m.opts.PeerToken(ctx, base)); tok != "" {
				req.Header.Set("Authorization", "Bearer "+tok)
			}
		}
		resp, err := client.Do(req)
		if err != nil {
			results = append(results, map[string]any{"base": base, "ok": false, "error": err.Error()})
			continue
		}
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
		resp.Body.Close()
		ok := resp.StatusCode >= 200 && resp.StatusCode < 300
		item := map[string]any{"base": base, "ok": ok}
		if !ok {
			item["error"] = fmt.Sprintf("HTTP %d %s", resp.StatusCode, strings.TrimSpace(string(raw)))
		}
		if ok {
			m.logf("模块索引已分发给子机 %s", base)
		} else {
			m.logf("模块索引分发失败 %s: %v", base, item["error"])
		}
		results = append(results, item)
	}
	return map[string]any{"enabled": true, "peers": results}
}

func (m *Manager) indexManifest(id string) (PackageManifest, bool) {
	m.mu.Lock()
	idx := m.index
	m.mu.Unlock()
	if idx == nil {
		return PackageManifest{}, false
	}
	for _, p := range idx.Packages {
		if p.ID == id {
			return p, true
		}
	}
	return PackageManifest{}, false
}

func (m *Manager) fetchManifest(id, version string) (PackageManifest, string, error) {
	bases := m.candidateBases()
	if len(bases) == 0 {
		return PackageManifest{}, "", errors.New("未配置更新通道")
	}
	client := &http.Client{Timeout: 15 * time.Second}
	var firstErr error
	lastURL := packageManifestURL(bases[0], id)
	for _, base := range bases {
		manifestURL := packageManifestURL(base, id)
		if version != "" {
			manifestURL += "?v=" + url.QueryEscape(version)
		}
		lastURL = manifestURL
		var manifest PackageManifest
		if err := httpGetJSON(client, manifestURL, &manifest); err != nil {
			if firstErr == nil {
				firstErr = err
			}
			continue
		}
		if manifest.ID != "" && manifest.ID != id {
			if firstErr == nil {
				firstErr = fmt.Errorf("manifest id=%q 与模块 %q 不一致", manifest.ID, id)
			}
			continue
		}
		if manifest.ID == id {
			return manifest, manifestURL, nil
		}
	}
	if cached, ok := m.indexManifest(id); ok {
		return cached, packageIndexURL(bases[0]), nil
	}
	if firstErr == nil {
		firstErr = errors.New("manifest 缺少 id")
	}
	return PackageManifest{}, lastURL, fmt.Errorf("读取模块 %s 的 manifest 失败: %w", id, firstErr)
}

func (m *Manager) download(manifest PackageManifest, build PackageBuild, manifestURL, id string) (string, error) {
	if strings.TrimSpace(build.SHA256) == "" {
		return "", errors.New("manifest 缺少 sha256，拒绝安装")
	}
	resolved, err := resolvePackageURL(manifestURL, build.URL)
	if err != nil {
		return "", err
	}
	urls := []string{}
	if local := strings.TrimRight(strings.TrimSpace(m.opts.LocalBaseURL), "/"); local != "" {
		if u, perr := url.Parse(resolved); perr == nil && strings.HasPrefix(u.Path, "/dl/") {
			candidate := local + u.RequestURI()
			if candidate != resolved {
				urls = append(urls, candidate)
			}
		}
	}
	urls = append(urls, resolved)
	if err := os.MkdirAll(m.opts.UpdateDir, 0o755); err != nil {
		return "", err
	}
	archive := filepath.Join(m.opts.UpdateDir, fmt.Sprintf("module-%s-%s.zip", id, manifest.Version))
	part := archive + ".part"
	var lastErr error
	for _, rawURL := range urls {
		err := m.downloadOne(rawURL, part, build)
		if err == nil {
			if err := os.Rename(part, archive); err != nil {
				_ = os.Remove(part)
				return "", err
			}
			return archive, nil
		}
		_ = os.Remove(part)
		lastErr = err
		if !errors.Is(err, errDownloadHTTP) {
			return "", err
		}
	}
	if lastErr == nil {
		lastErr = errors.New("没有可用的下载地址")
	}
	return "", lastErr
}

var errDownloadHTTP = errors.New("下载模块包失败")

func (m *Manager) downloadOne(rawURL, part string, build PackageBuild) error {
	resp, err := m.client.Get(rawURL)
	if err != nil {
		return fmt.Errorf("%w: %v", errDownloadHTTP, err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("%w: HTTP %d", errDownloadHTTP, resp.StatusCode)
	}
	f, err := os.OpenFile(part, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return err
	}
	sum, err := func() (string, error) {
		h := sha256.New()
		n, cpErr := io.Copy(io.MultiWriter(f, h), resp.Body)
		if cpErr != nil {
			return "", cpErr
		}
		if build.Size > 0 && n != build.Size {
			return "", fmt.Errorf("包大小不匹配：期望 %d 实际 %d", build.Size, n)
		}
		return hex.EncodeToString(h.Sum(nil)), nil
	}()
	closeErr := f.Close()
	if err != nil {
		return err
	}
	if closeErr != nil {
		return closeErr
	}
	if !strings.EqualFold(sum, strings.TrimSpace(build.SHA256)) {
		return fmt.Errorf("sha256 不匹配：期望 %s 实际 %s", build.SHA256, sum)
	}
	return nil
}
