package envs

import (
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
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strconv"
	"strings"
	"time"

	"fangcun-guard/internal/catalog"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

type Release struct {
	Version string `json:"version"`
	URL     string `json:"url"`
	SHA256  string `json:"sha256"`
	SHA1    string `json:"sha1,omitempty"`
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

type ChangelogEntry struct {
	Version string `json:"version"`
	Date    string `json:"date,omitempty"`
	Note    string `json:"note"`
}

// Runtime is both the declaration of an external runtime package (OpenCode,
// frpc, ...) and its version state. Secrets never live here.
type Runtime struct {
	ID            string           `json:"id"`
	Name          string           `json:"name"`
	Kind          string           `json:"kind,omitempty"`
	Provider      string           `json:"provider,omitempty"`
	Channel       string           `json:"channel"`
	ManifestURL   string           `json:"manifestUrl,omitempty"`
	Bin           string           `json:"bin"`
	Description   string           `json:"description,omitempty"`
	Changelog     []ChangelogEntry `json:"changelog,omitempty"`
	Current       string           `json:"currentVersion,omitempty"`
	Previous      string           `json:"previousVersion,omitempty"`
	TargetVersion string           `json:"targetVersion,omitempty"`
	// LastSize 是上次卸载时记下的体积，用来在未安装状态下继续显示模块大小。
	LastSize  int64       `json:"lastSize,omitempty"`
	Installed []Installed `json:"installed,omitempty"`
}

type Service struct {
	store       *catalog.File[Runtime]
	runtimeDir  string
	updateDir   string
	baseURL     func() string
	bus         *kernel.Bus
	log         *kernel.Logger
	client      *http.Client
	runtimeGate func(string) error
}

// SetRuntimeGate 由功能模块表注入：模块关闭时它依赖的运行时不下发，也不允许检查或下载。
func (s *Service) SetRuntimeGate(fn func(runtimeID string) error) {
	s.runtimeGate = fn
}

func (s *Service) gateRuntime(id string) error {
	if s.runtimeGate == nil {
		return nil
	}
	return s.runtimeGate(id)
}

var idRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]*$`)

// 环境解析器由主进程注入，其他模块按环境 id 取当前实际安装的可执行文件，不再写死版本目录。
var currentResolver func(id string) (string, bool)

func SetResolver(fn func(id string) (string, bool)) { currentResolver = fn }

func ResolveBin(id string) (string, bool) {
	if currentResolver == nil {
		return "", false
	}
	return currentResolver(id)
}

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
	ID          string           `json:"id"`
	Name        string           `json:"name"`
	Kind        string           `json:"kind"`
	Provider    string           `json:"provider"`
	Channel     string           `json:"channel"`
	Version     string           `json:"version"`
	Dir         string           `json:"dir"`
	Bin         string           `json:"bin"`
	Description string           `json:"description"`
	Changelog   []ChangelogEntry `json:"changelog"`
}

var seedSpecs = []seedSpec{
	{ID: "android-sdk", Name: "Android SDK", Kind: "android-sdk", Provider: "android-sdkmanager", Channel: "stable", Version: "16111833", Dir: "android-sdk/16111833", Bin: "platform-tools/adb"},
	{ID: "frpc", Name: "frpc", Kind: "frpc", Provider: "github-release", Channel: "stable", Version: "0.72.0", Dir: "frpc/0.72.0", Bin: "frpc"},
	{ID: "go", Name: "Go", Kind: "go", Provider: "golang", Channel: "stable", Version: "1.27.5", Dir: "go/go", Bin: "bin/go"},
	{ID: "gradle", Name: "Gradle", Kind: "gradle", Provider: "gradle-services", Channel: "stable", Version: "9.9.2", Dir: "gradle/9.9.2", Bin: "bin/gradle"},
	{ID: "jdk", Name: "JDK", Kind: "jdk", Provider: "temurin", Channel: "stable", Version: "17.0.21.1+2", Dir: "jdk/temurin-17.0.21.1+2", Bin: "Contents/Home/bin/java"},
	{ID: "node", Name: "Node.js", Kind: "node", Provider: "nodejs-dist", Channel: "stable", Version: "26.13.1", Dir: "node/v26.13.1", Bin: "bin/node"},
	{ID: "opencode", Name: "OpenCode", Kind: "opencode", Provider: "opencode-npm", Channel: "stable", Version: "2.6.3", Dir: "opencode/2.6.3", Bin: "bin/opencode"},
	{ID: "postgresql", Name: "PostgreSQL", Kind: "postgresql", Provider: "postgresql-binaries", Channel: "stable", Version: "19.0.0", Dir: "postgresql/19.0.0", Bin: "bin/postgres"},
	{ID: "python", Name: "Python", Kind: "python", Provider: "python-build-standalone", Channel: "stable", Version: "3.14.10", Dir: "python/cpython-3.14.10", Bin: "bin/python3.14"},
	{ID: "uv", Name: "uv", Kind: "uv", Provider: "github-release", Channel: "stable", Version: "0.13.9", Dir: "uv/0.13.9", Bin: "uv"},
	{ID: "git", Name: "Git", Kind: "git", Provider: "git-for-windows", Channel: "stable", Version: "2.56.1.2", Dir: "git/2.56.1.2", Bin: "cmd/git.exe", Description: "子机内置 Git（MinGit），用于自动拉取 Agent 私有仓库。"},
}

// loadSeedSpecs 优先读 Agent 仓库的环境声明表，读不到时回落到内置清单。
func loadSeedSpecs() []seedSpec {
	raw, err := os.ReadFile(filepath.Join(kernel.AgentRoot(), "assets", "runtimes.json"))
	if err != nil {
		return seedSpecs
	}
	var doc struct {
		Runtimes []seedSpec `json:"runtimes"`
	}
	if json.Unmarshal(raw, &doc) != nil || len(doc.Runtimes) == 0 {
		return seedSpecs
	}
	out := make([]seedSpec, 0, len(doc.Runtimes))
	for _, sp := range doc.Runtimes {
		if strings.TrimSpace(sp.ID) == "" || strings.TrimSpace(sp.Name) == "" || strings.TrimSpace(sp.Bin) == "" {
			continue
		}
		if sp.ID == "git" && runtime.GOOS != "windows" {
			continue
		}
		if sp.Channel == "" {
			sp.Channel = "stable"
		}
		sp.Bin = platformBinOverride(sp.ID, sp.Bin)
		out = append(out, sp)
	}
	if len(out) == 0 {
		return seedSpecs
	}
	return out
}

func findRuntimeBin(runtimeDir, baseDir, bin string) (string, bool) {
	base := filepath.Join(runtimeDir, filepath.FromSlash(baseDir))
	candidates := []string{filepath.FromSlash(bin)}
	if baseName := filepath.Base(filepath.FromSlash(bin)); baseName != filepath.FromSlash(bin) {
		candidates = append(candidates, baseName)
	}
	for _, rel := range candidates {
		p := filepath.Join(base, rel)
		if fileExists(p) {
			if toSlash, err := filepath.Rel(base, p); err == nil {
				return filepath.ToSlash(toSlash), true
			}
			return filepath.ToSlash(rel), true
		}
	}
	if _, err := os.Stat(base); err != nil {
		return "", false
	}
	// 某些发布包解压后顶层目录名与声明不同（jdk-17...、python/ 等），按 basename 在浅层内兜底查找。
	want := strings.ToLower(filepath.Base(filepath.FromSlash(bin)))
	found := ""
	_ = filepath.WalkDir(base, func(p string, d os.DirEntry, err error) error {
		if err != nil || found != "" || d == nil {
			return nil
		}
		rel, _ := filepath.Rel(base, p)
		if len(strings.Split(filepath.ToSlash(rel), "/")) > 4 {
			if d.IsDir() {
				return filepath.SkipDir
			}
			return nil
		}
		if !d.IsDir() && strings.ToLower(d.Name()) == want {
			found = filepath.ToSlash(rel)
			return filepath.SkipAll
		}
		return nil
	})
	if found != "" {
		return found, true
	}
	return "", false
}

func seedRuntimes(runtimeDir string) []Runtime {
	now := time.Now().Format(time.RFC3339)
	specs := loadSeedSpecs()
	out := make([]Runtime, 0, len(specs))
	for _, sp := range specs {
		if sp.ID == "git" && runtime.GOOS != "windows" {
			continue
		}
		sp.Bin = platformBinOverride(sp.ID, sp.Bin)
		rt := Runtime{
			ID: sp.ID, Name: sp.Name, Kind: sp.Kind, Provider: sp.Provider,
			Channel: sp.Channel, Bin: sp.Bin, TargetVersion: sp.Version,
			Description: sp.Description, Changelog: sp.Changelog,
		}
		if sp.Dir == "" {
			sp.Dir = filepath.ToSlash(filepath.Join(sp.ID, sp.Version))
		}
		dir, ver, binRel := sp.Dir, sp.Version, ""
		if b, ok := findRuntimeBin(runtimeDir, dir, sp.Bin); ok {
			binRel = b
		} else if entries, err := os.ReadDir(filepath.Join(runtimeDir, sp.ID)); err == nil {
			best := ""
			bestBin := ""
			for _, e := range entries {
				if !e.IsDir() || strings.HasPrefix(e.Name(), ".staging") || strings.Contains(e.Name(), ".prev-") {
					continue
				}
				rel := filepath.ToSlash(filepath.Join(sp.ID, e.Name()))
				b, ok := findRuntimeBin(runtimeDir, rel, sp.Bin)
				if !ok {
					continue
				}
				if best == "" || compareVersions(strings.TrimPrefix(best, "v"), strings.TrimPrefix(e.Name(), "v")) < 0 {
					best, bestBin = e.Name(), b
				}
			}
			if best != "" {
				dir, ver, binRel = filepath.ToSlash(filepath.Join(sp.ID, best)), best, bestBin
			}
		}
		if binRel != "" {
			rt.Current = ver
			rt.Installed = []Installed{{
				Version: ver, Dir: dir, BinPath: binRel, InstalledAt: now,
			}}
		}
		out = append(out, rt)
	}
	return out
}

func sameChangelog(a, b []ChangelogEntry) bool {
	if len(a) != len(b) {
		return false
	}
	for i := range a {
		if a[i] != b[i] {
			return false
		}
	}
	return true
}

func New(registryPath, runtimeDir, updateDir string, baseURL func() string, bus *kernel.Bus, logger *kernel.Logger) (*Service, error) {
	seed := seedRuntimes(runtimeDir)
	store, err := catalog.Open(registryPath, 1, seed, func(rt Runtime) string { return rt.ID }, validate)
	if err != nil {
		return nil, err
	}
	// 环境声明以 Agent 仓库的 runtimes.json 为准：补齐缺失项，并把旧条目的声明字段同步过来。
	for _, rt := range seed {
		old, ok := store.Get(rt.ID)
		if !ok {
			if err := store.Upsert(rt); err != nil {
				return nil, err
			}
			continue
		}
		changed := false
		if old.Provider == "" && rt.Provider != "" {
			old.Provider, changed = rt.Provider, true
		}
		if old.Kind == "" && rt.Kind != "" {
			old.Kind, changed = rt.Kind, true
		}
		if old.Name == "" && rt.Name != "" {
			old.Name, changed = rt.Name, true
		}
		if old.Bin == "" && rt.Bin != "" {
			old.Bin, changed = rt.Bin, true
		}
		if old.TargetVersion == "" && rt.TargetVersion != "" {
			old.TargetVersion, changed = rt.TargetVersion, true
		}
		if old.Channel == "" && rt.Channel != "" {
			old.Channel, changed = rt.Channel, true
		}
		if rt.Description != "" && old.Description != rt.Description {
			old.Description, changed = rt.Description, true
		}
		if len(rt.Changelog) > 0 && !sameChangelog(old.Changelog, rt.Changelog) {
			old.Changelog, changed = rt.Changelog, true
		}
		if changed {
			if err := store.Upsert(old); err != nil {
				return nil, err
			}
		}
	}
	svc := &Service{
		store: store, runtimeDir: runtimeDir, updateDir: updateDir,
		baseURL: baseURL, bus: bus, log: logger,
		client: newHTTPClient(20 * time.Minute),
	}
	// OpenCode 的对外入口固定为 opencode/opencode（不带版本号），系统按路径+签名
	// 记授权时升级才不会换身份；版本目录仍负责安装、更新与回滚，这里启动时先对齐一次。
	_, _, _ = svc.Resolve("opencode")
	svc.WriteShellEnv()
	return svc, nil
}

func (s *Service) Register(g *gateway.Gateway) { s.registerAt(g, "/api/v1/envs") }

// RegisterInternal 供 env 模块进程反向代理到常驻底座的环境登记服务。
func (s *Service) RegisterInternal(g *gateway.Gateway) { s.registerAt(g, "/internal/envs") }

func (s *Service) registerAt(g *gateway.Gateway, base string) {
	g.GET(base, "运行环境包清单（含 OpenCode）", s.handleList)
	g.POST(base, "新增或修改环境包声明", s.handleUpsert)
	g.DELETE(base+"/{id}", "删除环境包声明", s.handleDelete)
	g.POST(base+"/{id}/check", "检查环境包更新", s.handleCheck)
	g.POST(base+"/{id}/update", "下载校验并安装环境包更新", s.handleUpdate)
	g.POST(base+"/{id}/rollback", "回滚环境包到上一版本", s.handleRollback)
	g.POST(base+"/{id}/cleanup", "清理旧版本目录与残留安装包", s.handleCleanup)
	g.POST(base+"/{id}/channel", "切换环境包更新通道", s.handleChannel)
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

// 稳定入口只是版本目录里可执行文件的硬链接（跨盘时退回拷贝），
// 版本目录继续保留给环境管理做多版本、自检和回滚。
func (s *Service) usesStableEntry(rt Runtime) bool {
	return rt.ID == "opencode"
}

func (s *Service) stableEntryPath(rt Runtime) string {
	return filepath.Join(s.runtimeDir, rt.ID, filepath.Base(filepath.FromSlash(rt.Bin)))
}

func linkStableEntry(target, stable string) error {
	if st, err := os.Stat(stable); err == nil {
		if tg, terr := os.Stat(target); terr == nil && os.SameFile(st, tg) {
			return nil
		}
	}
	if err := os.MkdirAll(filepath.Dir(stable), 0o755); err != nil {
		return err
	}
	tmp := fmt.Sprintf("%s.tmp-%d", stable, time.Now().UnixNano())
	_ = os.Remove(tmp)
	if err := os.Link(target, tmp); err != nil {
		in, oerr := os.Open(target)
		if oerr != nil {
			return oerr
		}
		out, cerr := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
		if cerr != nil {
			in.Close()
			return cerr
		}
		_, cpErr := io.Copy(out, in)
		in.Close()
		closeErr := out.Close()
		if cpErr != nil {
			_ = os.Remove(tmp)
			return cpErr
		}
		if closeErr != nil {
			_ = os.Remove(tmp)
			return closeErr
		}
		_ = os.Chmod(tmp, 0o755)
	}
	if err := os.Rename(tmp, stable); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

func (s *Service) withStableEntry(rt Runtime, versioned string) string {
	if !s.usesStableEntry(rt) {
		return versioned
	}
	stable := s.stableEntryPath(rt)
	if err := linkStableEntry(versioned, stable); err != nil {
		if s.log != nil {
			s.log.Printf("OpenCode 稳定入口对齐失败，暂用版本目录: %v", err)
		}
		return versioned
	}
	return stable
}

func (s *Service) view(rt Runtime) map[string]any {
	binPath := ""
	if rt.Current != "" {
		if inst := s.installedEntry(rt, rt.Current); inst != nil {
			binPath = s.installedBin(rt, inst)
			if s.usesStableEntry(rt) && fileExists(s.stableEntryPath(rt)) {
				binPath = s.stableEntryPath(rt)
			}
		}
	}
	return map[string]any{
		"id": rt.ID, "name": rt.Name, "kind": rt.Kind, "provider": rt.Provider, "channel": rt.Channel,
		"manifestUrl": rt.ManifestURL, "bin": rt.Bin,
		"description": rt.Description, "changelog": rt.Changelog,
		"currentVersion": rt.Current, "previousVersion": rt.Previous, "targetVersion": rt.TargetVersion,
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
// when the package has not been installed yet. Current is preferred; if it is
// missing on disk, fall back to the previous version so an interrupted or bad
// update does not make the runtime unusable.
func (s *Service) Resolve(id string) (binPath, version string, ok bool) {
	rt, found := s.store.Get(id)
	if !found {
		return "", "", false
	}
	try := func(ver string) (string, string, bool) {
		if ver == "" {
			return "", "", false
		}
		inst := s.installedEntry(rt, ver)
		if inst == nil {
			return "", ver, false
		}
		bin := s.installedBin(rt, inst)
		if !fileExists(bin) {
			return bin, ver, false
		}
		return s.withStableEntry(rt, bin), ver, true
	}
	if bin, ver, good := try(rt.Current); good {
		return bin, ver, true
	}
	if bin, ver, good := try(rt.Previous); good {
		if s.log != nil {
			s.log.Printf("环境包 %s 当前版本 %s 不可用，回落到上一版本 %s", id, displayVersion(rt.Current), ver)
		}
		return bin, ver, true
	}
	return "", rt.Current, false
}

func smokeArgs(id string) []string {
	switch id {
	case "android-sdk":
		return []string{"version"}
	case "frpc":
		return []string{"-v"}
	case "go":
		return []string{"version"}
	case "gradle":
		return []string{"--version"}
	case "jdk":
		return []string{"-version"}
	case "node":
		return []string{"--version"}
	case "opencode":
		return []string{"--version"}
	case "python":
		return []string{"--version"}
	case "uv":
		return []string{"--version"}
	}
	return nil
}

// smokeCheck 在切换 Current 之前先跑一次新版本自检，失败就不切，旧版本继续可用。
func (s *Service) smokeCheck(rt Runtime, bin string) error {
	if st, err := os.Stat(bin); err != nil || st.IsDir() {
		return fmt.Errorf("新版本缺少可执行文件 %s", bin)
	}
	if err := os.Chmod(bin, 0o755); err != nil {
		return err
	}
	args := smokeArgs(rt.ID)
	if len(args) == 0 {
		return nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), 45*time.Second)
	defer cancel()
	exe, cmdArgs := platformCommand(bin, args...)
	cmd := exec.CommandContext(ctx, exe, cmdArgs...)
	platform.HideConsole(cmd)
	env := append([]string(nil), os.Environ()...)
	if rt.ID == "gradle" {
		if jbin, ok := ResolveBin("jdk"); ok {
			env = append(env, "JAVA_HOME="+platformJavaHome(jbin))
		}
	}
	cmd.Env = env
	out, err := cmd.CombinedOutput()
	if err != nil {
		msg := strings.TrimSpace(string(out))
		if len([]rune(msg)) > 200 {
			msg = string([]rune(msg)[:200])
		}
		return fmt.Errorf("新版本自检失败: %v %s", err, msg)
	}
	return nil
}

func (s *Service) ListViews() []map[string]any {
	items := s.store.List()
	out := make([]map[string]any, 0, len(items))
	for _, rt := range items {
		if s.gateRuntime(rt.ID) != nil {
			continue
		}
		out = append(out, s.view(rt))
	}
	return out
}

func (s *Service) Check(id string) (map[string]any, error) {
	rt, ok := s.store.Get(id)
	if !ok {
		return nil, errors.New("没有这个环境")
	}
	if err := s.gateRuntime(id); err != nil {
		return nil, err
	}
	return s.checkInfo(rt), nil
}

func (s *Service) Update(id, version string) (map[string]any, bool, error) {
	rt, ok := s.store.Get(id)
	if !ok {
		return nil, false, errors.New("没有这个环境")
	}
	if err := s.gateRuntime(id); err != nil {
		return nil, false, err
	}
	res, err := s.install(&rt, strings.TrimSpace(version))
	return res, true, err
}

// HasRuntime 判断环境声明表里是否有这个 id（模块加载时用它跳过尚未登记的内容）。
func (s *Service) HasRuntime(id string) bool {
	_, ok := s.store.Get(id)
	return ok
}

// RuntimeSize 返回某个环境当前占用的字节数；已卸载时退回上次卸载记下的体积。
func (s *Service) RuntimeSize(id string) int64 {
	rt, ok := s.store.Get(id)
	if !ok {
		return 0
	}
	if size := dirSize(filepath.Join(s.runtimeDir, id)); size > 0 {
		return size
	}
	return rt.LastSize
}

func dirSize(root string) int64 {
	var total int64
	_ = filepath.WalkDir(root, func(path string, d os.DirEntry, err error) error {
		if err != nil || d == nil || d.IsDir() {
			return nil
		}
		if info, ierr := d.Info(); ierr == nil && !info.IsDir() {
			total += info.Size()
		}
		return nil
	})
	return total
}

// Uninstall 清掉某个环境的全部已安装内容（版本目录、稳定入口与下载残留），保留声明表条目。
// 功能模块关闭时走这里，让“关掉即清掉内容”与是否还能再下载解耦。
func (s *Service) Uninstall(id string) error {
	rt, ok := s.store.Get(id)
	if !ok {
		return errors.New("没有这个环境")
	}
	base := filepath.Join(s.runtimeDir, rt.ID)
	if rel, err := filepath.Rel(s.runtimeDir, base); err != nil || rel == "." || strings.HasPrefix(rel, "..") {
		return errors.New("非法的环境目录")
	}
	if size := dirSize(base); size > 0 {
		rt.LastSize = size
	}
	if err := os.RemoveAll(base); err != nil {
		return err
	}
	if entries, err := os.ReadDir(s.updateDir); err == nil {
		for _, e := range entries {
			name := e.Name()
			if strings.HasPrefix(name, rt.ID+"-") && (strings.HasSuffix(name, ".download") || strings.HasSuffix(name, ".zip")) {
				_ = os.Remove(filepath.Join(s.updateDir, name))
			}
		}
	}
	rt.Current = ""
	rt.Previous = ""
	rt.Installed = nil
	if err := s.store.Upsert(rt); err != nil {
		return err
	}
	s.WriteShellEnv()
	s.bus.Publish("envs.changed", map[string]any{"id": id, "removed": true, "to": ""})
	if s.log != nil {
		s.log.Printf("环境包 %s 已移除", id)
	}
	return nil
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
	_, _, _ = s.Resolve(rt.ID)
	s.WriteShellEnv()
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
	s.WriteShellEnv()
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
	s.WriteShellEnv()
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
	if rel.Version != "" && rel.URL != "" && (rel.SHA256 != "" || rel.SHA1 != "") {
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
	if err := s.gateRuntime(rt.ID); err != nil {
		gateway.Fail(w, http.StatusConflict, "module-disabled", err.Error())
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
	if err := s.gateRuntime(id); err != nil {
		gateway.Fail(w, http.StatusConflict, "module-disabled", err.Error())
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
	if err := s.gateRuntime(rt.ID); err != nil {
		return nil, err
	}
	var rel Release
	var mu string
	if runtime.GOOS == "windows" {
		// Windows 不能读 Mac 端生成的运行时清单（同一文件里放的是 darwin 包）；
		// 每次按当前平台直接解析上游发行包，再走与 Mac 相同的校验/解包/自检流程。
		var note string
		var perr error
		rel, note, perr = providerRelease(*rt)
		if perr != nil {
			return nil, perr
		}
		if note != "" {
			return nil, errors.New(note)
		}
		if wanted != "" && rel.Version != wanted {
			return nil, fmt.Errorf("Windows 运行时只支持上游最新版本 %s，未找到版本 %s", rel.Version, wanted)
		}
		mu, _ = s.manifestURL(*rt)
	} else {
		m, murl, err := s.fetchManifest(*rt)
		if err != nil {
			if rel2, note, perr := providerRelease(*rt); perr == nil && rel2.Version != "" && rel2.URL != "" && (rel2.SHA256 != "" || rel2.SHA1 != "") {
				s.writeRuntimeManifest(rt.ID, rel2)
				m, murl, err = s.fetchManifest(*rt)
			} else if perr != nil {
				return nil, perr
			} else if note != "" {
				return nil, errors.New(note)
			}
		}
		if err != nil {
			return nil, err
		}
		mu = murl
		rel, err = pickRelease(m, wanted)
		if err != nil {
			return nil, err
		}
	}
	if rel.Version == rt.Current && s.installedEntry(*rt, rel.Version) != nil {
		_, _, _ = s.Resolve(rt.ID)
		return map[string]any{"id": rt.ID, "version": rt.Current, "changed": false, "env": s.view(*rt)}, nil
	}
	if rt.Kind == "android-sdk" || rt.ID == "android-sdk" {
		if rel.URL == "" || (rel.SHA256 == "" && rel.SHA1 == "") {
			pr, note, perr := providerRelease(*rt)
			if perr != nil {
				return nil, perr
			}
			if note != "" {
				return nil, errors.New(note)
			}
			s.writeRuntimeManifest(rt.ID, pr)
			rel = pr
			mu, _ = s.manifestURL(*rt)
		}
		sum, binRel, err := s.installAndroidSDK(rt, mu, rel)
		if err != nil {
			return nil, err
		}
		return s.finishInstall(rt, rel, binRel, sum)
	}
	if rel.SHA256 == "" {
		if _, note, perr := providerRelease(*rt); perr == nil && note != "" {
			return nil, errors.New(note)
		}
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
			// 发布包顶层目录名在不同平台/版本间可能不同（例如 jdk-17.../、python/），
			// 按目标文件名在解压结果里唯一匹配。
			want := filepath.Base(filepath.FromSlash(strings.TrimSpace(rel.BinPath)))
			if want == "." || want == "" {
				want = filepath.Base(filepath.FromSlash(rt.Bin))
			}
			var matches []string
			_ = filepath.WalkDir(staging, func(p string, d os.DirEntry, err error) error {
				if err == nil && !d.IsDir() && strings.EqualFold(d.Name(), want) {
					matches = append(matches, p)
				}
				return nil
			})
			if len(matches) != 1 {
				return nil, fmt.Errorf("安装包里找不到可执行文件 %s", binRel)
			}
			if rel, err := filepath.Rel(staging, matches[0]); err == nil {
				binRel = filepath.ToSlash(rel)
				binAbs = matches[0]
			}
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
	target := filepath.Join(s.runtimeDir, rt.ID, rel.Version)
	if err := s.smokeCheck(*rt, filepath.Join(target, filepath.FromSlash(binRel))); err != nil {
		_ = os.RemoveAll(target)
		return nil, err
	}
	return s.finishInstall(rt, rel, binRel, sum)
}

func (s *Service) finishInstall(rt *Runtime, rel Release, binRel, sum string) (map[string]any, error) {
	old := rt.Current
	rt.Current = rel.Version
	rt.TargetVersion = rel.Version
	rt.Previous = ""
	entry := Installed{
		Version: rel.Version, Dir: filepath.ToSlash(filepath.Join(rt.ID, rel.Version)),
		BinPath: binRel, SHA256: sum, InstalledAt: time.Now().Format(time.RFC3339),
	}
	rt.Installed = []Installed{entry}
	if err := s.store.Upsert(*rt); err != nil {
		return nil, err
	}
	_, _, _ = s.Resolve(rt.ID)
	s.cleanupOld(rt)
	s.WriteShellEnv()
	s.bus.Publish("envs.changed", map[string]any{"id": rt.ID, "from": old, "to": rt.Current})
	s.log.Printf("环境包 %s 已更新 %s -> %s sha256=%s（已清理旧版本）", rt.ID, displayVersion(old), rt.Current, sum)
	return map[string]any{
		"id": rt.ID, "version": rt.Current, "previous": old, "changed": true,
		"restartRequired": rt.ID == "opencode", "env": s.view(*rt),
	}, nil
}

// cleanupOld 在新版本通过自检并切换后清掉旧版本目录与残留安装包。
func (s *Service) cleanupOld(rt *Runtime) {
	keep := filepath.ToSlash(filepath.Join(rt.ID, rt.Current))
	if inst := s.installedEntry(*rt, rt.Current); inst != nil && inst.Dir != "" {
		keep = inst.Dir
	}
	if entries, err := os.ReadDir(filepath.Join(s.runtimeDir, rt.ID)); err == nil {
		for _, e := range entries {
			if !e.IsDir() {
				continue
			}
			rel := filepath.ToSlash(filepath.Join(rt.ID, e.Name()))
			if rel == keep {
				continue
			}
			_ = os.RemoveAll(filepath.Join(s.runtimeDir, filepath.FromSlash(rel)))
		}
	}
	if entries, err := os.ReadDir(s.updateDir); err == nil {
		for _, e := range entries {
			name := e.Name()
			if strings.HasPrefix(name, rt.ID+"-") && strings.HasSuffix(name, ".download") {
				_ = os.Remove(filepath.Join(s.updateDir, name))
			}
		}
	}
}

func (s *Service) Cleanup(id string) (map[string]any, error) {
	rt, ok := s.store.Get(id)
	if !ok {
		return nil, errors.New("没有这个环境")
	}
	if rt.Current != "" {
		var kept []Installed
		for _, inst := range rt.Installed {
			if inst.Version == rt.Current {
				kept = append(kept, inst)
			}
		}
		if len(kept) == 0 {
			dir := filepath.Join(rt.ID, rt.Current)
			if inst := s.installedEntry(rt, rt.Current); inst != nil && inst.Dir != "" {
				dir = inst.Dir
			}
			kept = []Installed{{Version: rt.Current, Dir: filepath.ToSlash(dir), BinPath: rt.Bin}}
		}
		rt.Installed = kept
		rt.TargetVersion = rt.Current
	}
	rt.Previous = ""
	if err := s.store.Upsert(rt); err != nil {
		return nil, err
	}
	_, _, _ = s.Resolve(rt.ID)
	s.cleanupOld(&rt)
	s.WriteShellEnv()
	return s.view(rt), nil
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
	_, _, _ = s.Resolve(rt.ID)
	s.bus.Publish("envs.changed", map[string]any{"id": rt.ID, "from": from, "to": rt.Current, "rollback": true})
	s.WriteShellEnv()
	s.log.Printf("环境包 %s 已回滚 %s -> %s", rt.ID, from, rt.Current)
	gateway.OK(w, map[string]any{"version": rt.Current, "env": s.view(rt)})
}

func (s *Service) handleCleanup(w http.ResponseWriter, r *http.Request) {
	view, err := s.Cleanup(gateway.Param(r, "id"))
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"env": view})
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
