package envs

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"fangcun-guard/internal/kernel"
	"net/http"
	"net/http/httptest"
)

func zipBytes(t *testing.T, name, content string) []byte {
	t.Helper()
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	w, err := zw.Create(name)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := w.Write([]byte(content)); err != nil {
		t.Fatal(err)
	}
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func TestInstallUpdateRollback(t *testing.T) {
	const script1 = "#!/bin/sh\necho v1\n"
	const script2 = "#!/bin/sh\necho v2\n"
	pkg1 := zipBytes(t, "opencode", script1)
	pkg2 := zipBytes(t, "opencode", script2)
	sum := func(b []byte) string {
		h := sha256.Sum256(b)
		return hex.EncodeToString(h[:])
	}
	var manifest Manifest
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/dl/runtime/opencode/manifest.json":
			_ = json.NewEncoder(w).Encode(manifest)
		case "/pkg/opencode-1.zip":
			_, _ = w.Write(pkg1)
		case "/pkg/opencode-2.zip":
			_, _ = w.Write(pkg2)
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	dir := t.TempDir()
	log := kernel.NewLogger(filepath.Join(dir, "test.log"))
	svc, err := New(filepath.Join(dir, "envs.json"), filepath.Join(dir, "runtime"), filepath.Join(dir, "update"),
		func() string { return srv.URL }, kernel.NewBus(), log)
	if err != nil {
		t.Fatal(err)
	}
	rt, _ := svc.store.Get("opencode")
	rt.ManifestURL = srv.URL + "/dl/runtime/opencode/manifest.json"
	if err := svc.store.Upsert(rt); err != nil {
		t.Fatal(err)
	}
	manifest = Manifest{ID: "opencode", Latest: Release{Version: "1.0", URL: "/pkg/opencode-1.zip",
		SHA256: sum(pkg1), Size: int64(len(pkg1)), BinPath: "opencode"}}
	res, err := svc.install(&rt, "")
	if err != nil {
		t.Fatal(err)
	}
	if res["version"] != "1.0" {
		t.Fatalf("unexpected install result: %v", res)
	}
	bin, ver, ok := svc.Resolve("opencode")
	if !ok || ver != "1.0" {
		t.Fatalf("resolve after install: ok=%v ver=%q bin=%q", ok, ver, bin)
	}
	if raw, _ := os.ReadFile(bin); string(raw) != script1 {
		t.Fatalf("installed content = %q", raw)
	}

	manifest = Manifest{ID: "opencode", Latest: Release{Version: "2.0", URL: "/pkg/opencode-2.zip",
		SHA256: sum(pkg2), Size: int64(len(pkg2)), BinPath: "opencode"}}
	rt, _ = svc.store.Get("opencode")
	if _, err := svc.install(&rt, ""); err != nil {
		t.Fatal(err)
	}
	if _, ver, ok := svc.Resolve("opencode"); !ok || ver != "2.0" {
		t.Fatalf("resolve after update: ok=%v ver=%q", ok, ver)
	}

	// 新版本通过自检后清理旧版本目录与历史记录，只保留当前版本。
	rt, _ = svc.store.Get("opencode")
	if rt.Current != "2.0" || rt.Previous != "" {
		t.Fatalf("current=%q previous=%q", rt.Current, rt.Previous)
	}
	if _, err := os.Stat(filepath.Join(dir, "runtime", "opencode", "1.0")); !os.IsNotExist(err) {
		t.Fatalf("旧版本目录应已清理: %v", err)
	}
}

func TestStableEntryForOpenCode(t *testing.T) {
	root := t.TempDir()
	v1 := filepath.Join(root, "opencode", "1.0", "opencode")
	v2 := filepath.Join(root, "opencode", "2.0", "opencode")
	for path, content := range map[string]string{v1: "v1", v2: "v2"} {
		if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(path, []byte(content), 0o755); err != nil {
			t.Fatal(err)
		}
	}
	svc := &Service{runtimeDir: root}
	rt := Runtime{ID: "opencode", Bin: "bin/opencode"}
	stable := svc.withStableEntry(rt, v1)
	if stable != filepath.Join(root, "opencode", "opencode") {
		t.Fatalf("stable path = %q", stable)
	}
	if raw, _ := os.ReadFile(stable); string(raw) != "v1" {
		t.Fatalf("stable content = %q", raw)
	}
	stable = svc.withStableEntry(rt, v2)
	if raw, _ := os.ReadFile(stable); string(raw) != "v2" {
		t.Fatalf("stable content after switch = %q", raw)
	}
	if raw, _ := os.ReadFile(v1); string(raw) != "v1" {
		t.Fatalf("old version touched: %q", raw)
	}
}

func TestExtractRejectsTraversal(t *testing.T) {
	dir := t.TempDir()
	pkg := filepath.Join(dir, "bad.zip")
	if err := os.WriteFile(pkg, zipBytes(t, "../evil", "x"), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := extractArchive(pkg, filepath.Join(dir, "out")); err == nil {
		t.Fatal("expected traversal rejection")
	}
}

func TestUninstallRemovesRuntimeContentAndKeepsDeclaration(t *testing.T) {
	dir := t.TempDir()
	log := kernel.NewLogger(filepath.Join(dir, "test.log"))
	svc, err := New(filepath.Join(dir, "envs.json"), filepath.Join(dir, "runtime"), filepath.Join(dir, "update"),
		func() string { return "" }, kernel.NewBus(), log)
	if err != nil {
		t.Fatal(err)
	}
	target := filepath.Join(dir, "runtime", "gradle", "9.9.2", "bin")
	if err := os.MkdirAll(target, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(target, "gradle"), []byte("x"), 0o755); err != nil {
		t.Fatal(err)
	}
	rt, _ := svc.store.Get("gradle")
	rt.Current = "9.9.2"
	rt.Installed = []Installed{{Version: "9.9.2", Dir: "gradle/9.9.2", BinPath: "bin/gradle"}}
	if err := svc.store.Upsert(rt); err != nil {
		t.Fatal(err)
	}
	if err := svc.Uninstall("gradle"); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(filepath.Join(dir, "runtime", "gradle")); !os.IsNotExist(err) {
		t.Fatalf("runtime content should be removed: %v", err)
	}
	after, ok := svc.store.Get("gradle")
	if !ok {
		t.Fatal("declaration should stay")
	}
	if after.Current != "" || after.Previous != "" || len(after.Installed) != 0 {
		t.Fatalf("installed state should be cleared: %+v", after)
	}
	if _, _, ok := svc.Resolve("gradle"); ok {
		t.Fatal("resolve should report missing after uninstall")
	}
	if after.LastSize != 1 || svc.RuntimeSize("gradle") != 1 {
		t.Fatalf("uninstall should keep last size for display: last=%d size=%d", after.LastSize, svc.RuntimeSize("gradle"))
	}
}
