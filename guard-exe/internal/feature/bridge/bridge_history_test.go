package bridge

import (
	"net/http"
	"net/http/httptest"
	"net/url"
	"strconv"
	"strings"
	"testing"
	"time"

	"fangcun-guard/internal/kernel"
)

func TestHistoryAttachTags(t *testing.T) {
	files := []any{
		map[string]any{
			"name": "55525.jpg",
			"mime": "image/jpeg",
			"source": map[string]any{
				"type": "uri",
				"uri":  "file:///Users/mac/Project/.tmp/55525-174830775.jpg",
			},
		},
		map[string]any{
			"name": "note.txt",
			"mime": "text/plain",
			"source": map[string]any{
				"type": "uri",
				"uri":  "file:///Users/mac/Project/.tmp/note-1.txt",
			},
		},
	}
	got := strings.Join(historyAttachTags(files), "\n")
	want := "[图片 55525.jpg](/Users/mac/Project/.tmp/55525-174830775.jpg)\n[附件 note.txt](/Users/mac/Project/.tmp/note-1.txt)"
	if got != want {
		t.Fatalf("historyAttachTags() = %q, want %q", got, want)
	}
	win := []any{
		map[string]any{
			"name": "a.png",
			"mime": "image/png",
			"source": map[string]any{
				"type": "uri",
				"uri":  "file:///C:/Users/mac/Project/.tmp/a.png",
			},
		},
	}
	if got, want := strings.Join(historyAttachTags(win), "\n"), "[图片 a.png](C:/Users/mac/Project/.tmp/a.png)"; got != want {
		t.Fatalf("historyAttachTags(windows) = %q, want %q", got, want)
	}
}

func TestHistoryToolLine(t *testing.T) {
	part := map[string]any{
		"type": "tool",
		"name": "shell",
		"state": map[string]any{
			"status": "completed",
			"input":  map[string]any{"command": "go test ./..."},
		},
	}
	if got, want := historyToolLine(part), "⚙ shell：go test ./... · 完成"; got != want {
		t.Fatalf("historyToolLine() = %q, want %q", got, want)
	}
	part["state"] = map[string]any{"status": "error", "input": map[string]any{"path": "a.go"}}
	if got, want := historyToolLine(part), "⚙ shell：a.go · 出错"; got != want {
		t.Fatalf("historyToolLine(error) = %q, want %q", got, want)
	}
}

func TestReconcileActiveClearsStaleBusy(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/api/session/active" {
			http.NotFound(w, r)
			return
		}
		_, _ = w.Write([]byte(`{"data":{"s_busy":{"type":"running"}}}`))
	}))
	defer srv.Close()
	u, _ := url.Parse(srv.URL)
	port, _ := strconv.Atoi(u.Port())
	svc := &Service{
		port: port, password: "pw", client: srv.Client(),
		paths: kernel.Paths{StateDir: t.TempDir()},
	}
	h := newChatHub(svc)
	stale := h.sess("s_stale")
	stale.status = "busy"
	stale.tools["t1"] = map[string]any{"toolId": "t1"}
	running := h.sess("s_busy")
	running.status = "busy"
	h.reconcileActive()
	if stale.status != "idle" || len(stale.tools) != 0 {
		t.Fatalf("stale session not cleared: status=%q tools=%d", stale.status, len(stale.tools))
	}
	if running.status != "busy" {
		t.Fatalf("active session changed: %q", running.status)
	}
	deadline := time.Now().Add(time.Second)
	for time.Now().Before(deadline) {
		h.mu.Lock()
		seq := h.seq
		h.mu.Unlock()
		if seq > 0 {
			break
		}
		time.Sleep(10 * time.Millisecond)
	}
}
