package envs

import (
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
	"regexp"
	"strconv"
	"strings"
	"time"

	"fangcun-guard/internal/catalog"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Release struct {
	Version string `json:"version"`
	URL     string `json:"url"`
	SHA256  string `json:"sha256"`
	Size    int64  `json:"size,omitempty"`
	BinPath string `json:"binPath,omitempty"`
}

type Manifest struct {
	ID       string    `json:"id"`
	Latest   Release   `json:"latest"`
	Releases []Release `json:"releases,omitempty"`
}

type Installed struct {
	Version string `json:"version"`
	// Dir 是相对运行时根目录的安装目录（如 jdk/temurin-17.0.21.1+2）；为空时按 <id>/<version> 推。
	Dir         string `json:"dir,omitempty"`
	BinPath     string `json:"binPath"`
	SHA256      string `json:"sha256,omitempty"`
	InstalledAt string `json:"installedAt"`
}

// Runtime is both the declaration of an external runtime package (OpenCode,
// frpc, ...) and its version state. Secrets never live here.
type Runtime struct {
	ID          string      `json:"id"`
	Name        string      `json:"name"`
	Kind        string      `json:"kind,omitempty"`
	Provider    string      `json:"provider,omitempty"`
	Channel     string      `json:"channel"`
	ManifestURL string      `json:"manifestUrl,omitempty"`
	Bin         string      `json:"bin"`
	Current     string      `json:"currentVersion,omitempty"`
	Previous    string      `json:"previousVersion,omitempty"`
	Installed   []Installed `json:"installed,omitempty"`
}

type Service struct {
	store      *catalog.File[Runtime]
	runtimeDir string
	updateDir  string
	baseURL    func() string
	bus        *kernel.Bus
	log        *kernel.Logger
	client     *http.Client
}

var idRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]*$`)

func validate(rt Runtime) error {
	if !idRe.MatchString(rt.ID) {
		return errors.New("环境 id 只能包含字母、数字、点、下划线和短横线")
	}
	if strings.TrimSpace(rt.Name) == "" {
		return errors.New("环境 name 不能为空")
	}
	if rt.Channel != "" && rt.Channel != "stable" && rt.Channel != "pinned" {
		return errors.New("channel 只支持 stable 或 pinned")
	}
	if strings.TrimSpace(rt.Bin) == "" {
		return errors.New("bin 不能为空")
	}
	if filepath.IsAbs(rt.Bin) || strings.HasPrefix(filepath.Clean(rt.Bin), "..") {
		return errors.New("bin 必须是相对环境目录的路径")
	}
	return nil
}

// seedSpec 描述一个受管运行时的标准安装位置（相对运行时根目录）。
type seedSpec struct {
	id, name, kind, provider, version, dir, bin, binRel string
}

var seedSpecs = []seedSpec{
	{"android-sdk", "Android SDK", "android-sdk", "android-sdkmanager", "16111833", "android-sdk/16111833", "platform-tools/adb", "platform-tools/adb"},
	{"camscanner", "扫描全能王引擎", "camscanner", "manual", "2026.11", "camscanner", "camscanner.apk", "camscanner.apk"},
	{"ffmpeg", "FFmpeg", "ffmpeg", "ffmpeg-releases", "9.1-arm64", "ffmpeg/9.1-arm64", "bin/ffmpeg", "bin/ffmpeg"},
	{"flutter", "Flutter", "flutter", "github-release", "3.50.1", "flutter/3.50.1/flutter", "bin/flutter", "bin/flutter"},
	{"frpc", "frpc", "frpc", "github-release", "0.72.0", "frpc/0.72.0", "frpc", "frpc"},
	{"go", "Go", "go", "golang", "1.27.5", "go/go", "bin/go", "bin/go"},
	{"gradle", "Gradle", "gradle", "gradle-services", "9.9.2", "gradle/9.9.2", "bin/gradle", "bin/gradle"},
	{"jdk", "JDK", "jdk", "temurin", "17.0.21.1+2", "jdk/temurin-17.0.21.1+2", "Contents/Home/bin/java", "Contents/Home/bin/java"},
	{"node", "Node.js", "node", "nodejs-dist", "26.13.1", "node/v26.13.1", "bin/node", "bin/node"},
	{"opencode", "OpenCode", "opencode", "opencode-npm", "2.6.3", "opencode/2.6.3", "bin/opencode", "bin/opencode"},
	{"python", "Python", "python", "python-build-standalone", "3.14.10", "python/cpython-3.14.10", "bin/python3.14", "bin/python3.14"},
	{"uv", "uv", "uv", "github-release", "0.13.9", "uv/0.13.9", "uv", "uv"},
	{"zstd", "zstd", "zstd", "zstd-github", "1.5.7", "zstd/1.5.7", "zstd", "zstd"},
}

func seedRuntimes(runtimeDir string) []Runtime {
	now := time.Now().Format(time.RFC3339)
	out := make([]Runtime, 0, len(seedSpecs))
	for _, sp := range seedSpecs {
		rt := Runtime{
			ID: sp.id, Name: sp.name, Kind: sp.kind, Provider: sp.provider,
			Channel: "stable", Bin: sp.bin,
		}
		if fileExists(filepath.Join(runtimeDir, filepath.FromSlash(sp.dir), filepath.FromSlash(sp.binRel))) {
			rt.Current = sp.version
			rt.Installed = []Installed{{
				Version: sp.version, Dir: sp.dir, BinPath: sp.binRel, InstalledAt: now,
			}}
		}
		out = append(out, rt)
	}
	return out
}

func New(registryPath, runtimeDir, updateDir string, baseURL func() string, bus *kernel.Bus, logger *kernel.Logger) (*Service, error) {
	seed := seedRuntimes(runtimeDir)
	store, err := catalog.Open(registryPath, 1, seed, func(rt Runtime) string { return rt.ID }, validate)
	if err != nil {
		return nil, err
	}
	// 旧版 envs.json 只有 opencode/frpc：启动时按现有目录补齐其余运行时，并补 provider。
	for _, rt := range seed {
		old, ok := store.Get(rt.ID)
		if !ok {
			if rt.Current != "" {
				if err := store.Upsert(rt); err != nil {
					return nil, err
				}
			}
			continue
		}
		if old.Provider == "" && rt.Provider != "" {
			old.Provider = rt.Provider
			_ = store.Upsert(old)
		}
	}
	return &Service{
		store: store, runtimeDir: runtimeDir, updateDir: updateDir,
		baseURL: baseURL, bus: bus, log: logger,
		client: &http.Client{Timeout: 20 * time.Minute},
	}, nil
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/envs", "运行环境包清单（含 OpenCode）", s.handleList)
	g.POST("/api/v1/envs", "新增或修改环境包声明", s.handleUpsert)
	g.DELETE("/api/v1/envs/{id}", "删除环境包声明", s.handleDelete)
	g.POST("/api/v1/envs/{id}/check", "检查环境包更新", s.handleCheck)
	g.POST("/api/v1/envs/{id}/update", "下载校验并安装环境包更新", s.handleUpdate)
	g.POST("/api/v1/envs/{id}/rollback", "回滚环境包到上一版本", s.handleRollback)
	g.POST("/api/v1/envs/{id}/channel", "切换环境包更新通道", s.handleChannel)
}

func (s *Service) installedBin(rt Runtime, inst *Installed) string {
	if inst == nil {
		return ""
	}
	dir := inst.Dir
	if dir == "" {
		dir = filepath.Join(rt.ID, rt.Current)
	}
	return filepath.Join(s.runtimeDir, filepath.FromSlash(dir), filepath.FromSlash(inst.BinPath))
}

func (s *Service) view(rt Runtime) map[string]any {
	binPath := ""
	if rt.Current != "" {
		if inst := s.installedEntry(rt, rt.Current); inst != nil {
			binPath = s.installedBin(rt, inst)
		}
	}
	return map[string]any{
		"id": rt.ID, "name": rt.Name, "kind": rt.Kind, "provider": rt.Provider, "channel": rt.Channel,
		"manifestUrl": rt.ManifestURL, "bin": rt.Bin,
		"currentVersion": rt.Current, "previousVersion": rt.Previous,
		"installedVersions": rt.Installed, "installed": binPath != "" && fileExists(binPath),
		"resolvedBin": binPath,
	}
}

func fileExists(path string) bool {
	info, err := os.Stat(path)
	return err == nil && !info.IsDir()
}

func (s *Service) installedEntry(rt Runtime, version string) *Installed {
	for i := range rt.Installed {
		if rt.Installed[i].Version == version {
			return &rt.Installed[i]
		}
	}
	return nil
}

// Resolve returns the current executable of a managed runtime, or ok=false
// when the package has not been installed yet.
func (s *Service) Resolve(id string) (binPath, version string, ok bool) {
	rt, found := s.store.Get(id)
	if !found || rt.Current == "" {
		return "", "", false
	}
	inst := s.installedEntry(rt, rt.Current)
	if inst == nil {
		return "", rt.Current, false
	}
	bin := s.installedBin(rt, inst)
	if !fileExists(bin) {
		return bin, rt.Current, false
	}
	return bin, rt.Current, true
}

func (s *Service) ListViews() []map[string]any {
	items := s.store.List()
	out := make([]map[string]any, 0, len(items))
	for _, rt := range items {
		out = append(out, s.view(rt))
	}
	return out
}

func (s *Service) Check(id string) (map[string]any, error) {
	rt, ok := s.store.Get(id)
	if !ok {
		return nil, errors.New("没有这个环境")
	}
	return s.checkInfo(rt), nil
}

func (s *Service) Update(id, version string) (map[string]any, bool, error) {
	rt, ok := s.store.Get(id)
	if !ok {
		return nil, false, errors.New("没有这个环境")
	}
	res, err := s.install(&rt, strings.TrimSpace(version))
	return res, true, err
}

func (s *Service) Rollback(id string) (map[string]any, error) {
	rt, ok := s.store.Get(id)
	if !ok {
		return nil, errors.New("没有这个环境")
	}
	if rt.Previous == "" || s.installedEntry(rt, rt.Previous) == nil {
		return nil, errors.New("没有可回滚的上一版本")
	}
	from := rt.Current
	rt.Current, rt.Previous = rt.Previous, rt.Current
	if err := s.store.Upsert(rt); err != nil {
		return nil, err
	}
	s.bus.Publish("envs.changed", map[string]any{"id": rt.ID, "from": from, "to": rt.Current, "rollback": true})
	return s.view(rt), nil
}

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	out := s.ListViews()
	gateway.OK(w, map[string]any{"envs": out, "count": len(out), "runtimeDir": s.runtimeDir})
}

func (s *Service) handleUpsert(w http.ResponseWriter, r *http.Request) {
	var rt Runtime
	if err := gateway.DecodeJSON(r, &rt); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if old, ok := s.store.Get(rt.ID); ok {
		rt.Current = old.Current
		rt.Previous = old.Previous
		rt.Installed = old.Installed
	}
	if rt.Channel == "" {
		rt.Channel = "stable"
	}
	if err := s.store.Upsert(rt); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-env", err.Error())
		return
	}
	s.bus.Publish("envs.changed", map[string]any{"id": rt.ID})
	gateway.OK(w, map[string]any{"env": s.view(rt)})
}

func (s *Service) handleDelete(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	removed, err := s.store.Delete(id)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
		return
	}
	if !removed {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个环境")
		return
	}
	s.bus.Publish("envs.changed", map[string]any{"id": id})
	gateway.OK(w, map[string]any{"id": id})
}

func (s *Service) manifestURL(rt Runtime) (string, error) {
	if strings.TrimSpace(rt.ManifestURL) != "" {
		return rt.ManifestURL, nil
	}
	base := strings.TrimRight(strings.TrimSpace(s.baseURL()), "/")
	if base == "" {
		return "", errors.New("未配置更新地址，且该环境没有单独指定 manifestUrl")
	}
	return base + "/dl/runtime/" + url.PathEscape(rt.ID) + "/manifest.json", nil
}

func (s *Service) fetchManifest(rt Runtime) (Manifest, string, error) {
	var m Manifest
	mu, err := s.manifestURL(rt)
	if err != nil {
		return m, "", err
	}
	resp, err := s.client.Get(mu)
	if err != nil {
		return m, mu, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return m, mu, fmt.Errorf("manifest HTTP %d", resp.StatusCode)
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if err != nil {
		return m, mu, err
	}
	if err := json.Unmarshal(raw, &m); err != nil {
		return m, mu, fmt.Errorf("manifest 解析失败: %w", err)
	}
	if m.ID != "" && m.ID != rt.ID {
		return m, mu, fmt.Errorf("manifest id=%q 与环境 %q 不一致", m.ID, rt.ID)
	}
	return m, mu, nil
}

func pickRelease(m Manifest, version string) (Release, error) {
	if version != "" {
		for _, r := range m.Releases {
			if r.Version == version {
				return r, nil
			}
		}
		if m.Latest.Version == version {
			return m.Latest, nil
		}
		return Release{}, fmt.Errorf("manifest 里没有版本 %s", version)
	}
	if m.Latest.Version != "" {
		return m.Latest, nil
	}
	var best Release
	for _, r := range m.Releases {
		if best.Version == "" || compareVersions(best.Version, r.Version) < 0 {
			best = r
		}
	}
	if best.Version == "" {
		return Release{}, errors.New("manifest 里没有任何版本")
	}
	return best, nil
}

func (s *Service) checkInfo(rt Runtime) map[string]any {
	out := map[string]any{
		"id": rt.ID, "name": rt.Name, "channel": rt.Channel, "currentVersion": rt.Current,
		"latestVersion": rt.Current, "updateAvailable": false, "checkedAt": time.Now().UTC().Format(time.RFC3339),
	}
	rel, note, err := providerRelease(rt)
	if err != nil {
		out["message"] = "检查更新失败: " + err.Error()
		return out
	}
	if rel.Version != "" && rel.URL != "" && rel.SHA256 != "" {
		s.writeRuntimeManifest(rt.ID, rel)
		out["manifestUrl"] = s.baseURL() + "/dl/runtime/" + rt.ID + "/manifest.json"
	} else if rel.Version != "" && rel.Version == rt.Current {
		// 保留已有清单，不在手动源上伪造可下载包
		out["manifestUrl"] = s.baseURL() + "/dl/runtime/" + rt.ID + "/manifest.json"
	}
	out["latestVersion"] = rel.Version
	if rel.Size > 0 {
		out["size"] = rel.Size
	}
	if rel.SHA256 != "" {
		out["sha256"] = rel.SHA256
	}
	if note != "" {
		out["message"] = note
		return out
	}
	if rt.Current == "" || (rel.Version != "" && compareVersions(rt.Current, rel.Version) < 0) {
		out["updateAvailable"] = true
		out["message"] = fmt.Sprintf("发现新版本 %s（当前 %s）", rel.Version, displayVersion(rt.Current))
	}
	return out
}

func displayVersion(v string) string {
	if v == "" {
		return "未安装"
	}
	return v
}

func (s *Service) handleCheck(w http.ResponseWriter, r *http.Request) {
	rt, ok := s.store.Get(gateway.Param(r, "id"))
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个环境")
		return
	}
	gateway.OK(w, s.checkInfo(rt))
}

func (s *Service) handleUpdate(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	rt, ok := s.store.Get(id)
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个环境")
		return
	}
	var body struct {
		Version string `json:"version"`
	}
	_ = gateway.DecodeJSON(r, &body)
	res, err := s.install(&rt, strings.TrimSpace(body.Version))
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "install-failed", err.Error())
		return
	}
	gateway.OK(w, res)
}

func (s *Service) install(rt *Runtime, wanted string) (map[string]any, error) {
	m, mu, err := s.fetchManifest(*rt)
	if err != nil {
		return nil, err
	}
	rel, err := pickRelease(m, wanted)
	if err != nil {
		return nil, err
	}
	if rel.Version == rt.Current && s.installedEntry(*rt, rel.Version) != nil {
		return map[string]any{"id": rt.ID, "version": rt.Current, "changed": false, "env": s.view(*rt)}, nil
	}
	if rel.SHA256 == "" {
		return nil, errors.New("release 缺少 sha256，拒绝安装")
	}
	if _, err := resolveURL(mu, rel.URL); err != nil {
		return nil, err
	}
	binRel := filepath.ToSlash(strings.TrimSpace(rel.BinPath))
	if binRel == "" {
		binRel = filepath.ToSlash(rt.Bin)
	}
	var sum string
	if exe := updaterExecutable(); exe != "" {
		res, err := runUpdater(exe, UpdateJob{
			ManifestURL: mu, ID: rt.ID, Version: rel.Version, Bin: rt.Bin,
			RuntimeDir: s.runtimeDir, UpdateDir: s.updateDir,
		})
		if err != nil {
			return nil, err
		}
		if res.Version != rel.Version || res.SHA256 == "" {
			return nil, errors.New("独立更新进程返回的版本或校验值不一致")
		}
		binRel = res.BinPath
		if binRel == "" {
			binRel = filepath.ToSlash(strings.TrimSpace(rel.BinPath))
		}
		if binRel == "" {
			binRel = filepath.ToSlash(rt.Bin)
		}
		sum = res.SHA256
	} else {
		// 测试或无独立可执行文件时走进程内实现（生产二进制始终走独立 env-update 进程）。
		downloadURL, err := resolveURL(mu, rel.URL)
		if err != nil {
			return nil, err
		}
		if err := os.MkdirAll(s.updateDir, 0o755); err != nil {
			return nil, err
		}
		archive := filepath.Join(s.updateDir, fmt.Sprintf("%s-%s.download", rt.ID, rel.Version))
		part := archive + ".part"
		var size int64
		sum, size, err = s.download(downloadURL, part)
		if err != nil {
			_ = os.Remove(part)
			return nil, err
		}
		if !strings.EqualFold(sum, rel.SHA256) {
			_ = os.Remove(part)
			return nil, fmt.Errorf("sha256 不匹配：期望 %s 实际 %s", rel.SHA256, sum)
		}
		if rel.Size > 0 && size != rel.Size {
			_ = os.Remove(part)
			return nil, fmt.Errorf("包大小不匹配：期望 %d 实际 %d", rel.Size, size)
		}
		if err := os.Rename(part, archive); err != nil {
			_ = os.Remove(part)
			return nil, err
		}
		defer os.Remove(archive)
		staging := filepath.Join(s.runtimeDir, rt.ID, fmt.Sprintf(".staging-%s-%d", rel.Version, time.Now().UnixNano()))
		if err := os.MkdirAll(staging, 0o755); err != nil {
			return nil, err
		}
		defer os.RemoveAll(staging)
		if err := extractArchive(archive, staging); err != nil {
			return nil, err
		}
		binAbs := filepath.Join(staging, filepath.FromSlash(binRel))
		if !fileExists(binAbs) {
			return nil, fmt.Errorf("安装包里找不到可执行文件 %s", binRel)
		}
		if err := os.Chmod(binAbs, 0o755); err != nil {
			return nil, err
		}
		target := filepath.Join(s.runtimeDir, rt.ID, rel.Version)
		if _, err := os.Stat(target); err == nil {
			if rt.Current == rel.Version {
				return nil, fmt.Errorf("版本 %s 已在使用中", rel.Version)
			}
			if err := os.RemoveAll(target); err != nil {
				return nil, err
			}
		}
		if err := os.Rename(staging, target); err != nil {
			return nil, err
		}
	}
	old := rt.Current
	rt.Previous = old
	if old == rel.Version {
		rt.Previous = ""
	}
	rt.Current = rel.Version
	entry := Installed{
		Version: rel.Version, Dir: filepath.ToSlash(filepath.Join(rt.ID, rel.Version)),
		BinPath: binRel, SHA256: rel.SHA256, InstalledAt: time.Now().Format(time.RFC3339),
	}
	replaced := false
	for i := range rt.Installed {
		if rt.Installed[i].Version == rel.Version {
			rt.Installed[i] = entry
			replaced = true
			break
		}
	}
	if !replaced {
		rt.Installed = append(rt.Installed, entry)
	}
	if err := s.store.Upsert(*rt); err != nil {
		return nil, err
	}
	s.bus.Publish("envs.changed", map[string]any{"id": rt.ID, "from": old, "to": rt.Current})
	s.log.Printf("环境包 %s 已更新 %s -> %s sha256=%s（独立更新进程，不重启运行中的进程）", rt.ID, displayVersion(old), rt.Current, sum)
	return map[string]any{
		"id": rt.ID, "version": rt.Current, "previous": rt.Previous, "changed": true,
		"restartRequired": rt.ID == "opencode", "env": s.view(*rt),
	}, nil
}

func (s *Service) download(rawURL, dest string) (string, int64, error) {
	resp, err := s.client.Get(rawURL)
	if err != nil {
		return "", 0, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", 0, fmt.Errorf("下载 HTTP %d", resp.StatusCode)
	}
	f, err := os.OpenFile(dest, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return "", 0, err
	}
	h := sha256.New()
	n, cpErr := io.Copy(io.MultiWriter(f, h), resp.Body)
	closeErr := f.Close()
	if cpErr != nil {
		return "", 0, cpErr
	}
	if closeErr != nil {
		return "", 0, closeErr
	}
	return hex.EncodeToString(h.Sum(nil)), n, nil
}

func resolveURL(manifestURL, rel string) (string, error) {
	rel = strings.TrimSpace(rel)
	if rel == "" {
		return "", errors.New("release 缺少下载地址")
	}
	u, err := url.Parse(rel)
	if err != nil {
		return "", err
	}
	if u.IsAbs() {
		return rel, nil
	}
	base, err := url.Parse(manifestURL)
	if err != nil {
		return "", err
	}
	return base.ResolveReference(u).String(), nil
}

func (s *Service) handleRollback(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	rt, ok := s.store.Get(id)
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个环境")
		return
	}
	if rt.Previous == "" || s.installedEntry(rt, rt.Previous) == nil {
		gateway.Fail(w, http.StatusBadRequest, "no-previous", "没有可回滚的上一版本")
		return
	}
	from := rt.Current
	rt.Current, rt.Previous = rt.Previous, rt.Current
	if err := s.store.Upsert(rt); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
		return
	}
	s.bus.Publish("envs.changed", map[string]any{"id": rt.ID, "from": from, "to": rt.Current, "rollback": true})
	s.log.Printf("环境包 %s 已回滚 %s -> %s", rt.ID, from, rt.Current)
	gateway.OK(w, map[string]any{"version": rt.Current, "env": s.view(rt)})
}

func (s *Service) handleChannel(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	rt, ok := s.store.Get(id)
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个环境")
		return
	}
	var body struct {
		Channel string `json:"channel"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	ch := strings.ToLower(strings.TrimSpace(body.Channel))
	if ch != "stable" && ch != "pinned" {
		gateway.Fail(w, http.StatusBadRequest, "invalid-channel", "channel 只支持 stable 或 pinned")
		return
	}
	rt.Channel = ch
	if err := s.store.Upsert(rt); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-env", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"env": s.view(rt)})
}

func compareVersions(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(strings.TrimSpace(a), "v"), ".")
	pb := strings.Split(strings.TrimPrefix(strings.TrimSpace(b), "v"), ".")
	n := len(pa)
	if len(pb) > n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		var va, vb int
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
