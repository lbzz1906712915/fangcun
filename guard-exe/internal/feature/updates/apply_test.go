package updates

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"

	"fangcun-guard/internal/kernel"
)

func makeUpdateZip(t *testing.T) []byte {
	t.Helper()
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	w, err := zw.CreateHeader(&zip.FileHeader{Name: "fangcun-backend", Method: zip.Deflate})
	if err != nil {
		t.Fatal(err)
	}
	_, _ = w.Write([]byte("new-binary"))
	aw, err := zw.Create("assets/h5/index.html")
	if err != nil {
		t.Fatal(err)
	}
	_, _ = aw.Write([]byte("<html>new</html>"))
	if err := zw.Close(); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func TestCheckAndApply(t *testing.T) {
	pkg := makeUpdateZip(t)
	sum := sha256.Sum256(pkg)
	sha := hex.EncodeToString(sum[:])
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/dl/versions.json":
			_ = json.NewEncoder(w).Encode(map[string]any{"items": []map[string]any{{
				"project": "fangcun-backend-macos", "versionName": "9.9.9",
				"size": len(pkg), "sha256": sha, "url": "/dl/update.zip",
			}}})
		case "/dl/update.zip":
			_, _ = w.Write(pkg)
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()

	dir := t.TempDir()
	exe := filepath.Join(dir, "fangcun-backend")
	if err := os.WriteFile(exe, []byte("old-binary"), 0o755); err != nil {
		t.Fatal(err)
	}
	runtimeDir := filepath.Join(dir, "app", "runtime")
	if err := os.MkdirAll(runtimeDir, 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(runtimeDir, "keep.txt"), []byte("runtime"), 0o644); err != nil {
		t.Fatal(err)
	}
	paths := kernel.Paths{
		DataDir: dir, StateDir: filepath.Join(dir, "state"), LogsDir: filepath.Join(dir, "logs"),
		RuntimeDir: runtimeDir, UpdateDir: filepath.Join(dir, "update"),
		AssetsDir: filepath.Join(dir, "app", "assets"), Executable: exe,
	}
	svc := New(func() string { return srv.URL }, func() string { return "fangcun-backend-macos" }, paths, kernel.NewLogger(filepath.Join(dir, "test.log")))
	info := svc.Check(true)
	if info["updateAvailable"] != true {
		t.Fatalf("expected update available: %v", info)
	}
	if err := svc.Apply(info); err != nil {
		t.Fatal(err)
	}
	if raw, _ := os.ReadFile(exe); string(raw) != "new-binary" {
		t.Fatalf("executable not replaced: %q", raw)
	}
	if raw, _ := os.ReadFile(filepath.Join(paths.AssetsDir, "h5", "index.html")); string(raw) != "<html>new</html>" {
		t.Fatalf("assets not updated: %q", raw)
	}
	if raw, _ := os.ReadFile(filepath.Join(runtimeDir, "keep.txt")); string(raw) != "runtime" {
		t.Fatalf("runtime dir touched: %q", raw)
	}
}
