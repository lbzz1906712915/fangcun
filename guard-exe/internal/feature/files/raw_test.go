package files

import (
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"testing"
)

func rawTestRequest(t *testing.T, path, rangeHeader string) *httptest.ResponseRecorder {
	t.Helper()
	s := &Service{aiRoot: filepath.Dir(path)}
	req := httptest.NewRequest(http.MethodGet, "/api/v1/files/raw?path="+url.QueryEscape(path), nil)
	if rangeHeader != "" {
		req.Header.Set("Range", rangeHeader)
	}
	rec := httptest.NewRecorder()
	s.handleRaw(rec, req)
	return rec
}

func TestHandleRawSupportsRangeForStreaming(t *testing.T) {
	path := filepath.Join(t.TempDir(), "video.mp4")
	data := make([]byte, 1024)
	for i := range data {
		data[i] = byte(i % 251)
	}
	if err := os.WriteFile(path, data, 0o644); err != nil {
		t.Fatal(err)
	}

	full := rawTestRequest(t, path, "")
	if full.Code != http.StatusOK {
		t.Fatalf("full status = %d", full.Code)
	}
	if got := full.Header().Get("Accept-Ranges"); got != "bytes" {
		t.Fatalf("Accept-Ranges = %q", got)
	}
	if got := full.Header().Get("Content-Length"); got != "1024" {
		t.Fatalf("Content-Length = %q", got)
	}
	if got := full.Body.Bytes(); len(got) != len(data) || got[17] != data[17] {
		t.Fatalf("full body mismatch len=%d", len(got))
	}

	part := rawTestRequest(t, path, "bytes=100-199")
	if part.Code != http.StatusPartialContent {
		t.Fatalf("range status = %d", part.Code)
	}
	if got := part.Header().Get("Content-Range"); got != "bytes 100-199/1024" {
		t.Fatalf("Content-Range = %q", got)
	}
	if got := part.Header().Get("Content-Length"); got != "100" {
		t.Fatalf("range Content-Length = %q", got)
	}
	if got := part.Body.Bytes(); len(got) != 100 || got[0] != data[100] || got[99] != data[199] {
		t.Fatalf("range body mismatch len=%d", len(got))
	}

	openEnd := rawTestRequest(t, path, "bytes=1000-")
	if openEnd.Code != http.StatusPartialContent {
		t.Fatalf("open end status = %d", openEnd.Code)
	}
	if got := openEnd.Header().Get("Content-Range"); got != "bytes 1000-1023/1024" {
		t.Fatalf("open end Content-Range = %q", got)
	}
	if got, _ := io.ReadAll(openEnd.Body); len(got) != 24 {
		t.Fatalf("open end body len=%d", len(got))
	}

	suffix := rawTestRequest(t, path, "bytes=-16")
	if suffix.Code != http.StatusPartialContent {
		t.Fatalf("suffix status = %d", suffix.Code)
	}
	if got := suffix.Header().Get("Content-Range"); got != "bytes 1008-1023/1024" {
		t.Fatalf("suffix Content-Range = %q", got)
	}

	bad := rawTestRequest(t, path, "bytes=5000-6000")
	if bad.Code != http.StatusRequestedRangeNotSatisfiable {
		t.Fatalf("bad range status = %d", bad.Code)
	}
	if got := bad.Header().Get("Content-Range"); got != "bytes */1024" {
		t.Fatalf("bad range Content-Range = %q", got)
	}
}
