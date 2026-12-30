package modules

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func testDefs() []Definition {
	return []Definition{
		{ID: "bridge", Name: "对话", Required: true, Default: true},
		{ID: "modules", Name: "功能模块", Required: true, Default: true},
		{ID: "devices", Name: "设备", Required: true, Default: true, Editions: []string{"full"}},
		{ID: "modeling", Name: "3D 建模", Package: true, Runtimes: []string{"blender"}},
		{ID: "model3d", Name: "照片重建", Package: true, Platforms: []string{"darwin"}},
		{ID: "files", Name: "文件", Package: true},
		{ID: "demo", Name: "演示包", Package: true},
	}
}

func newTestService(t *testing.T, edition, platform string, opts PackageOptions) (*Service, *gateway.Gateway) {
	t.Helper()
	svc := New(testDefs(), edition, platform, nil)
	base := opts.ModulesDir
	if base == "" {
		base = filepath.Join(t.TempDir(), "modules")
	}
	if opts.UpdateDir == "" {
		opts.UpdateDir = filepath.Join(t.TempDir(), "update")
	}
	if opts.LogsDir == "" {
		opts.LogsDir = filepath.Join(t.TempDir(), "logs")
	}
	if opts.StateDir == "" {
		opts.StateDir = filepath.Join(t.TempDir(), "state")
	}
	if opts.DataDir == "" {
		opts.DataDir = filepath.Dir(base)
	}
	opts.ModulesDir = base
	svc.SetPackageOptions(opts)
	gw := gateway.New("test", "0", edition, nil, nil)
	svc.Mount(gw)
	t.Cleanup(svc.Stop)
	return svc, gw
}

func findModule(list []Module, id string) (Module, bool) {
	for _, m := range list {
		if m.ID == id {
			return m, true
		}
	}
	return Module{}, false
}

func TestBuiltinOnlyCannotBeDisabled(t *testing.T) {
	svc, _ := newTestService(t, "full", "darwin", PackageOptions{})
	if _, err := svc.SetEnabled("bridge", false); err != ErrRequired {
		t.Fatalf("builtin should be required, got %v", err)
	}
	m, ok := findModule(svc.List(), "bridge")
	if !ok || !m.Required || !m.Enabled || m.Installable || m.Status != "ready" {
		t.Fatalf("builtin view mismatch: %+v", m)
	}
}

func TestLiteHidesFullBuiltinsButKeepsPackages(t *testing.T) {
	svc, _ := newTestService(t, "lite", "darwin", PackageOptions{})
	seen := map[string]Module{}
	for _, m := range svc.List() {
		seen[m.ID] = m
	}
	if _, ok := seen["devices"]; ok {
		t.Fatal("lite must not list full-only host builtin")
	}
	if _, ok := seen["model3d"]; !ok {
		t.Fatal("darwin lite should list model3d package")
	}
	for _, id := range []string{"modeling", "files"} {
		m, ok := seen[id]
		if !ok || !m.Installable || m.Required {
			t.Fatalf("lite should still list package %s: %+v", id, m)
		}
	}
	winSvc, _ := newTestService(t, "lite", "windows", PackageOptions{})
	if _, ok := findModule(winSvc.List(), "model3d"); ok {
		t.Fatal("model3d package is macOS only")
	}
	if _, ok := findModule(winSvc.List(), "files"); !ok {
		t.Fatal("files package must be available on windows lite")
	}
}

func TestRuntimeGateFollowsPackageState(t *testing.T) {
	svc, _ := newTestService(t, "full", "darwin", PackageOptions{})
	if err := svc.RuntimeGate("blender"); err == nil {
		t.Fatal("blender must be blocked before modeling package installed")
	}
}

// TestHelperModuleProcess 被临时脚本拉起，模拟独立模块进程。
func TestHelperModuleProcess(t *testing.T) {
	if os.Getenv("FANGCUN_TEST_MODULE") != "1" {
		return
	}
	port := os.Getenv("FANGCUN_MODULE_PORT")
	if port == "" {
		os.Exit(2)
	}
	token := os.Getenv("FANGCUN_MODULE_TOKEN")
	mux := http.NewServeMux()
	mux.HandleFunc("/health", func(w http.ResponseWriter, _ *http.Request) {
		_, _ = io.WriteString(w, `{"ok":true,"status":"ok"}`)
	})
	mux.HandleFunc("/api/v1/echo", func(w http.ResponseWriter, r *http.Request) {
		if token != "" && r.Header.Get(modulekit.TokenHeader) != token {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		_, _ = io.WriteString(w, `{"ok":true,"from":"module"}`)
	})
	_ = http.ListenAndServe("127.0.0.1:"+port, mux)
	os.Exit(0)
}

func makeTestPackage(t *testing.T, id, version string) ([]byte, string) {
	t.Helper()
	exe, err := os.Executable()
	if err != nil {
		t.Fatal(err)
	}
	script := fmt.Sprintf("#!/bin/sh\nFANGCUN_TEST_MODULE=1 exec %q -test.run=TestHelperModuleProcess\n", exe)
	return makeTestPackageScript(t, id, version, script)
}

func makeTestPackageScript(t *testing.T, id, version, script string) ([]byte, string) {
	t.Helper()
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	manifest := PackageManifest{
		SchemaVersion: 1, ID: id, Name: "演示包", Version: version, Entry: id,
		RoutePrefixes: []string{"/api/v1"}, HealthPath: "/health",
		Runtimes: []string{"fake-rt"},
	}
	raw, _ := json.MarshalIndent(manifest, "", "  ")
	w, err := zw.Create("manifest.json")
	if err != nil {
		t.Fatal(err)
	}
	_, _ = w.Write(raw)
	h := &zip.FileHeader{Name: id, Method: zip.Deflate}
	h.SetMode(0o755)
	w, err = zw.CreateHeader(h)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = io.WriteString(w, script)
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(buf.Bytes())
	return buf.Bytes(), hex.EncodeToString(sum[:])
}

func TestPackageInstallProxyListAndUninstall(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("test helper uses a shell script")
	}
	id := "demo"
	zipBytes, sum := makeTestPackage(t, id, "1.2.3")
	var installedRuntime atomic.Int32
	var removedRuntime atomic.Int32
	key := platformKey()

	var srv *httptest.Server
	srv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		manifest := PackageManifest{
			SchemaVersion: 1, ID: id, Name: "演示包", Description: "演示", Version: "1.2.3",
			Entry: id, RoutePrefixes: []string{"/api/v1"}, HealthPath: "/health",
			Runtimes: []string{"fake-rt"},
			Builds: map[string]PackageBuild{
				key: {URL: "/dl/modules/demo/demo.zip", Size: int64(len(zipBytes)), SHA256: sum},
			},
		}
		switch r.URL.Path {
		case "/dl/modules/index.json":
			_ = json.NewEncoder(w).Encode(PackageIndex{SchemaVersion: 1, Packages: []PackageManifest{manifest}})
		case "/dl/modules/demo/manifest.json":
			_ = json.NewEncoder(w).Encode(manifest)
		case "/dl/modules/demo/demo.zip":
			_, _ = w.Write(zipBytes)
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	dirs := t.TempDir()
	svc, gw := newTestService(t, "full", runtime.GOOS, PackageOptions{
		ModulesDir: filepath.Join(dirs, "modules"),
		UpdateDir:  filepath.Join(dirs, "update"),
		LogsDir:    filepath.Join(dirs, "logs"),
		StateDir:   filepath.Join(dirs, "state"),
		DataDir:    dirs,
		BaseURL:    func() string { return srv.URL },
		InstallRuntime: func(rt string) error {
			if rt != "fake-rt" {
				return fmt.Errorf("unexpected runtime %s", rt)
			}
			installedRuntime.Add(1)
			return nil
		},
		RemoveRuntime: func(rt string) error {
			if rt != "fake-rt" {
				return fmt.Errorf("unexpected runtime %s", rt)
			}
			removedRuntime.Add(1)
			return nil
		},
	})

	if err := svc.RefreshIndex(0, 2*time.Second); err != nil {
		t.Fatalf("refresh index: %v", err)
	}
	mod, ok := findModule(svc.List(), id)
	if !ok || mod.Status != "off" || mod.SizeBytes != int64(len(zipBytes)) || mod.Version != "1.2.3" {
		t.Fatalf("uninstalled package should show manifest size/version: %+v", mod)
	}
	if mod.Version == "" {
		t.Fatal("version should be filled")
	}

	if _, err := svc.SetEnabled(id, true); err != nil {
		t.Fatalf("enable package: %v", err)
	}
	deadline := time.Now().Add(8 * time.Second)
	for {
		mod, _ := findModule(svc.List(), id)
		if mod.Status == "ready" && mod.Enabled {
			if mod.SizeBytes <= 0 {
				t.Fatalf("installed package size should come from directory: %+v", mod)
			}
			break
		}
		if mod.Status == "failed" {
			t.Fatalf("install failed: %+v", mod)
		}
		if time.Now().After(deadline) {
			t.Fatalf("package did not become ready: %+v", mod)
		}
		time.Sleep(50 * time.Millisecond)
	}
	if installedRuntime.Load() != 1 {
		t.Fatalf("runtime dependency should be installed once, got %d", installedRuntime.Load())
	}
	if _, err := os.Stat(filepath.Join(dirs, "modules", id, "manifest.json")); err != nil {
		t.Fatalf("extracted package missing manifest: %v", err)
	}
	if _, err := os.Stat(filepath.Join(dirs, "modules", "registry.json")); err != nil {
		t.Fatalf("registry missing: %v", err)
	}
	if err := svc.RuntimeGate("fake-rt"); err != nil {
		t.Fatalf("runtime gate should allow installed package runtime: %v", err)
	}

	req := httptest.NewRequest(http.MethodGet, "/api/v1/echo", nil)
	rec := httptest.NewRecorder()
	gw.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"from":"module"`) {
		t.Fatalf("proxy failed: code=%d body=%s", rec.Code, rec.Body.String())
	}

	if _, err := svc.SetEnabled(id, false); err != nil {
		t.Fatalf("uninstall: %v", err)
	}
	if removedRuntime.Load() != 1 {
		t.Fatalf("runtime dependency should be removed once, got %d", removedRuntime.Load())
	}
	if _, err := os.Stat(filepath.Join(dirs, "modules", id)); !os.IsNotExist(err) {
		t.Fatalf("package dir should be deleted, stat err=%v", err)
	}
	mod, _ = findModule(svc.List(), id)
	if mod.Enabled || mod.Status != "off" {
		t.Fatalf("uninstalled package should be off: %+v", mod)
	}
	rec = httptest.NewRecorder()
	gw.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/echo", nil))
	if rec.Code != http.StatusNotFound {
		t.Fatalf("proxy prefix should be removed after uninstall, got %d", rec.Code)
	}
}

func TestCompareVersions(t *testing.T) {
	cases := []struct {
		a, b string
		want int
	}{
		{"1.0.0", "1.0.0", 0},
		{"1.0.0", "1.0.1", -1},
		{"1.0.10", "1.0.2", 1},
		{"v2.1", "2.1.0", 0},
		{"0.9.9", "1.0.0", -1},
	}
	for _, c := range cases {
		if got := compareVersions(c.a, c.b); got != c.want {
			t.Fatalf("compareVersions(%s, %s) = %d, want %d", c.a, c.b, got, c.want)
		}
	}
}

type testPackageServer struct {
	t   *testing.T
	id  string
	mu  sync.RWMutex
	pkg PackageManifest
	zip []byte
	srv *httptest.Server
}

func newTestPackageServer(t *testing.T, id string) *testPackageServer {
	t.Helper()
	s := &testPackageServer{t: t, id: id}
	s.srv = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		s.mu.RLock()
		manifest, zipBytes := s.pkg, s.zip
		s.mu.RUnlock()
		switch r.URL.Path {
		case "/dl/modules/index.json":
			_ = json.NewEncoder(w).Encode(PackageIndex{SchemaVersion: 1, Packages: []PackageManifest{manifest}})
		case "/dl/modules/" + id + "/manifest.json":
			_ = json.NewEncoder(w).Encode(manifest)
		case "/dl/modules/" + id + "/" + id + ".zip":
			_, _ = w.Write(zipBytes)
		default:
			http.NotFound(w, r)
		}
	}))
	t.Cleanup(s.srv.Close)
	return s
}

func (s *testPackageServer) index() PackageIndex {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return PackageIndex{SchemaVersion: 1, Packages: []PackageManifest{s.pkg}}
}

func (s *testPackageServer) publish(version string) {
	s.t.Helper()
	zipBytes, sum := makeTestPackage(s.t, s.id, version)
	s.publishBuild(version, zipBytes, sum)
}

func (s *testPackageServer) publishBuild(version string, zipBytes []byte, sum string) {
	s.t.Helper()
	manifest := PackageManifest{
		SchemaVersion: 1, ID: s.id, Name: "演示包", Description: "演示", Version: version,
		Entry: s.id, RoutePrefixes: []string{"/api/v1"}, HealthPath: "/health",
		Builds: map[string]PackageBuild{
			platformKey(): {URL: "/dl/modules/" + s.id + "/" + s.id + ".zip", Size: int64(len(zipBytes)), SHA256: sum},
		},
	}
	s.mu.Lock()
	s.pkg, s.zip = manifest, zipBytes
	s.mu.Unlock()
}

func waitModuleReady(t *testing.T, svc *Service, id, version string) Module {
	t.Helper()
	deadline := time.Now().Add(8 * time.Second)
	for {
		mod, ok := findModule(svc.List(), id)
		if ok && mod.Status == "ready" && mod.Version == version {
			return mod
		}
		if mod.Status == "failed" {
			t.Fatalf("module update failed: %+v", mod)
		}
		if time.Now().After(deadline) {
			t.Fatalf("module did not reach ready %s: %+v", version, mod)
		}
		time.Sleep(50 * time.Millisecond)
	}
}

func TestModuleAutoUpdateAndManualUpdateEndpoint(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("test helper uses a shell script")
	}
	id := "demo"
	srv := newTestPackageServer(t, id)
	srv.publish("1.0.0")
	dirs := t.TempDir()
	svc, gw := newTestService(t, "full", runtime.GOOS, PackageOptions{
		ModulesDir: filepath.Join(dirs, "modules"),
		UpdateDir:  filepath.Join(dirs, "update"),
		LogsDir:    filepath.Join(dirs, "logs"),
		StateDir:   filepath.Join(dirs, "state"),
		DataDir:    dirs,
		BaseURL:    func() string { return srv.srv.URL },
	})
	if err := svc.RefreshIndex(0, 2*time.Second); err != nil {
		t.Fatalf("refresh index: %v", err)
	}
	if _, err := svc.SetEnabled(id, true); err != nil {
		t.Fatalf("enable package: %v", err)
	}
	waitModuleReady(t, svc, id, "1.0.0")

	srv.publish("1.1.0")
	if err := svc.RefreshIndex(0, 2*time.Second); err != nil {
		t.Fatalf("refresh index for auto update: %v", err)
	}
	mod := waitModuleReady(t, svc, id, "1.1.0")
	if mod.UpdateAvailable || mod.LatestVersion != "1.1.0" {
		t.Fatalf("auto updated module state mismatch: %+v", mod)
	}
	rec := httptest.NewRecorder()
	gw.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/echo", nil))
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"from":"module"`) {
		t.Fatalf("proxy after auto update failed: code=%d body=%s", rec.Code, rec.Body.String())
	}

	srv.publish("1.2.0")
	req := httptest.NewRequest(http.MethodPost, "/api/v1/modules/"+id+"/update", strings.NewReader("{}"))
	req.Header.Set("Content-Type", "application/json")
	rec = httptest.NewRecorder()
	gw.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("manual update endpoint code=%d body=%s", rec.Code, rec.Body.String())
	}
	mod = waitModuleReady(t, svc, id, "1.2.0")
	if mod.UpdateAvailable {
		t.Fatalf("manual updated module still marked update available: %+v", mod)
	}
}

func TestHostPushedIndexUpdatesInstalledModule(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("test helper uses a shell script")
	}
	id := "demo"
	srv := newTestPackageServer(t, id)
	srv.publish("1.0.0")
	dirs := t.TempDir()
	svc, gw := newTestService(t, "full", runtime.GOOS, PackageOptions{
		ModulesDir: filepath.Join(dirs, "modules"),
		UpdateDir:  filepath.Join(dirs, "update"),
		LogsDir:    filepath.Join(dirs, "logs"),
		StateDir:   filepath.Join(dirs, "state"),
		DataDir:    dirs,
		BaseURL:    func() string { return srv.srv.URL },
	})
	if err := svc.RefreshIndex(0, 2*time.Second); err != nil {
		t.Fatalf("refresh index: %v", err)
	}
	if _, err := svc.SetEnabled(id, true); err != nil {
		t.Fatalf("enable package: %v", err)
	}
	waitModuleReady(t, svc, id, "1.0.0")

	// 主机直接把新索引推过来，子机不主动向更新通道轮询。
	srv.publish("2.0.0")
	body, _ := json.Marshal(srv.index())
	req := httptest.NewRequest(http.MethodPost, "/api/v1/modules/apply", bytes.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	gw.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("apply pushed index code=%d body=%s", rec.Code, rec.Body.String())
	}
	waitModuleReady(t, svc, id, "2.0.0")
}

func TestUpdateFailureRestoresPreviousVersion(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("test helper uses a shell script")
	}
	id := "demo"
	srv := newTestPackageServer(t, id)
	srv.publish("1.0.0")
	dirs := t.TempDir()
	svc, gw := newTestService(t, "full", runtime.GOOS, PackageOptions{
		ModulesDir: filepath.Join(dirs, "modules"),
		UpdateDir:  filepath.Join(dirs, "update"),
		LogsDir:    filepath.Join(dirs, "logs"),
		StateDir:   filepath.Join(dirs, "state"),
		DataDir:    dirs,
		BaseURL:    func() string { return srv.srv.URL },
	})
	if err := svc.RefreshIndex(0, 2*time.Second); err != nil {
		t.Fatalf("refresh index: %v", err)
	}
	if _, err := svc.SetEnabled(id, true); err != nil {
		t.Fatalf("enable package: %v", err)
	}
	waitModuleReady(t, svc, id, "1.0.0")

	brokenZip, brokenSum := makeTestPackageScript(t, id, "2.0.0", "#!/bin/sh\nexit 1\n")
	srv.publishBuild("2.0.0", brokenZip, brokenSum)
	req := httptest.NewRequest(http.MethodPost, "/api/v1/modules/"+id+"/update", strings.NewReader("{}"))
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	gw.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("manual update endpoint code=%d body=%s", rec.Code, rec.Body.String())
	}
	deadline := time.Now().Add(8 * time.Second)
	for {
		mod, _ := findModule(svc.List(), id)
		if mod.Status == "failed" && mod.Version == "1.0.0" {
			if mod.Error == "" {
				t.Fatalf("failed update should report error: %+v", mod)
			}
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("failed update did not roll back in time: %+v", mod)
		}
		time.Sleep(50 * time.Millisecond)
	}
	rec = httptest.NewRecorder()
	gw.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/echo", nil))
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"from":"module"`) {
		t.Fatalf("proxy after rollback failed: code=%d body=%s", rec.Code, rec.Body.String())
	}
}

func TestInstallRejectsChecksumMismatch(t *testing.T) {
	id := "demo"
	zipBytes, _ := makeTestPackage(t, id, "1.0.0")
	key := platformKey()
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		manifest := PackageManifest{
			SchemaVersion: 1, ID: id, Name: "演示包", Version: "1.0.0", Entry: id,
			RoutePrefixes: []string{"/api/v1"}, HealthPath: "/health",
			Builds: map[string]PackageBuild{
				key: {URL: "/dl/modules/demo/demo.zip", Size: int64(len(zipBytes)), SHA256: strings.Repeat("0", 64)},
			},
		}
		switch r.URL.Path {
		case "/dl/modules/demo/manifest.json":
			_ = json.NewEncoder(w).Encode(manifest)
		case "/dl/modules/demo/demo.zip":
			_, _ = w.Write(zipBytes)
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	dirs := t.TempDir()
	svc, _ := newTestService(t, "full", runtime.GOOS, PackageOptions{
		ModulesDir: filepath.Join(dirs, "modules"),
		BaseURL:    func() string { return srv.URL },
	})
	if _, err := svc.SetEnabled(id, true); err != nil {
		t.Fatal(err)
	}
	deadline := time.Now().Add(5 * time.Second)
	for {
		mod, _ := findModule(svc.List(), id)
		if mod.Status == "failed" {
			if !strings.Contains(mod.Error, "sha256") {
				t.Fatalf("unexpected error: %+v", mod)
			}
			if _, err := os.Stat(filepath.Join(dirs, "modules", id)); !os.IsNotExist(err) {
				t.Fatalf("failed install must not leave package dir")
			}
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("install did not fail in time: %+v", mod)
		}
		time.Sleep(30 * time.Millisecond)
	}
}
