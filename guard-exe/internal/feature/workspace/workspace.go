package workspace

import (
	"crypto/sha1"
	"encoding/hex"
	"errors"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type State struct {
	SchemaVersion int      `json:"schemaVersion"`
	Roots         []string `json:"roots"`
}

type Project struct {
	ID          string   `json:"id"`
	Name        string   `json:"name"`
	Path        string   `json:"path"`
	Root        string   `json:"root"`
	Kind        string   `json:"kind"`
	Markers     []string `json:"markers"`
	PackageName string   `json:"packageName,omitempty"`
}

type Service struct {
	mu    sync.RWMutex
	path  string
	state State
	bus   *kernel.Bus
}

func New(path string, bus *kernel.Bus) (*Service, error) {
	s := &Service{path: path, bus: bus}
	if err := kernel.ReadJSON(path, &s.state); err != nil {
		if werr := kernel.WriteJSONAtomic(path, State{SchemaVersion: 1, Roots: []string{}}, 0o600); werr != nil {
			return nil, werr
		}
	}
	if s.state.Roots == nil {
		s.state.Roots = []string{}
	}
	return s, nil
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/workspace", "读取项目根目录设置", s.handleGet)
	g.PUT("/api/v1/workspace", "设置项目根目录（外部目录列表）", s.handlePut)
	g.GET("/api/v1/workspace/projects", "扫描项目根目录下的工程", s.handleProjects)
}

func (s *Service) Roots() []string {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return append([]string(nil), s.state.Roots...)
}

func (s *Service) SetRoots(roots []string) ([]string, error) {
	clean := make([]string, 0, len(roots))
	seen := map[string]bool{}
	for _, raw := range roots {
		raw = strings.TrimSpace(raw)
		if raw == "" {
			continue
		}
		abs, err := filepath.Abs(raw)
		if err != nil {
			return nil, err
		}
		info, err := os.Stat(abs)
		if err != nil || !info.IsDir() {
			return nil, errors.New("目录不存在或不是文件夹: " + abs)
		}
		if seen[abs] {
			continue
		}
		seen[abs] = true
		clean = append(clean, abs)
	}
	s.mu.Lock()
	s.state.Roots = clean
	err := kernel.WriteJSONAtomic(s.path, s.state, 0o600)
	s.mu.Unlock()
	if err != nil {
		return nil, err
	}
	s.bus.Publish("workspace.roots.changed", map[string]any{"roots": clean})
	return clean, nil
}

func (s *Service) handleGet(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{"roots": s.Roots()})
}

func (s *Service) handlePut(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Roots []string `json:"roots"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	roots, err := s.SetRoots(body.Roots)
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-roots", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"roots": roots})
}

func (s *Service) handleProjects(w http.ResponseWriter, _ *http.Request) {
	projects := s.Scan()
	gateway.OK(w, map[string]any{"roots": s.Roots(), "projects": projects, "count": len(projects)})
}

// Scan discovers projects below configured roots without importing or owning
// their contents; the folders remain the source of truth.
func (s *Service) Scan() []Project {
	var out []Project
	seen := map[string]bool{}
	for _, root := range s.Roots() {
		scanDir(root, root, 0, 3, &out, seen)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].Path < out[j].Path })
	return out
}

var appIDRe = regexp.MustCompile(`(?:applicationId|namespace)\s*=?\s*["']([A-Za-z0-9_.]+)["']`)

func scanDir(root, dir string, depth, maxDepth int, out *[]Project, seen map[string]bool) {
	if depth > maxDepth {
		return
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		return
	}
	if proj, ok := detect(root, dir, entries); ok {
		if !seen[proj.Path] {
			seen[proj.Path] = true
			*out = append(*out, proj)
		}
		return // recognized project: don't descend into its subdirectories
	}
	for _, e := range entries {
		if !e.IsDir() || strings.HasPrefix(e.Name(), ".") {
			continue
		}
		switch e.Name() {
		case "node_modules", "build", "dist", "target", "vendor", "Pods", "__pycache__":
			continue
		}
		scanDir(root, filepath.Join(dir, e.Name()), depth+1, maxDepth, out, seen)
	}
}

func detect(root, dir string, entries []os.DirEntry) (Project, bool) {
	names := map[string]bool{}
	for _, e := range entries {
		if !e.IsDir() {
			names[e.Name()] = true
		}
	}
	has := func(list ...string) []string {
		var hit []string
		for _, n := range list {
			if names[n] {
				hit = append(hit, n)
			}
		}
		return hit
	}
	var kind string
	var markers []string
	android := false
	if fileExists(filepath.Join(dir, "app", "src", "main", "AndroidManifest.xml")) ||
		fileExists(filepath.Join(dir, "src", "main", "AndroidManifest.xml")) {
		android = true
	}
	gradle := has("gradlew", "settings.gradle", "settings.gradle.kts", "build.gradle", "build.gradle.kts")
	if android || (len(gradle) > 0 && gradleHasAndroid(dir)) {
		kind = "android"
		markers = append(markers, gradle...)
	} else if len(gradle) > 0 {
		kind = "gradle"
		markers = gradle
	} else if m := has("package.json"); len(m) > 0 {
		kind = "node"
		markers = m
	} else if m := has("Cargo.toml"); len(m) > 0 {
		kind = "rust"
		markers = m
	} else if m := has("go.mod"); len(m) > 0 {
		kind = "go"
		markers = m
	} else if m := has("pyproject.toml"); len(m) > 0 {
		kind = "python"
		markers = m
	} else {
		return Project{}, false
	}
	abs, _ := filepath.Abs(dir)
	sum := sha1.Sum([]byte(abs))
	p := Project{
		ID:      hex.EncodeToString(sum[:6]),
		Name:    filepath.Base(abs),
		Path:    abs,
		Root:    root,
		Kind:    kind,
		Markers: markers,
	}
	if kind == "android" {
		p.PackageName = findApplicationID(abs)
	}
	return p, true
}

func fileExists(p string) bool {
	info, err := os.Stat(p)
	return err == nil && !info.IsDir()
}

func gradleHasAndroid(dir string) bool {
	for _, rel := range []string{"app/build.gradle", "app/build.gradle.kts", "build.gradle", "build.gradle.kts"} {
		raw, err := os.ReadFile(filepath.Join(dir, rel))
		if err == nil && strings.Contains(string(raw), "com.android") {
			return true
		}
	}
	return false
}

func findApplicationID(dir string) string {
	for _, rel := range []string{"app/build.gradle.kts", "app/build.gradle"} {
		raw, err := os.ReadFile(filepath.Join(dir, rel))
		if err != nil {
			continue
		}
		if m := appIDRe.FindSubmatch(raw); len(m) == 2 {
			return string(m[1])
		}
	}
	return ""
}
