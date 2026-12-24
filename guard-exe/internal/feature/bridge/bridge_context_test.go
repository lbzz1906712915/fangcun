package bridge

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strconv"
	"strings"
	"testing"

	"fangcun-guard/internal/kernel"
)

func TestHandleSessionsContextUsage(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/api/session":
			_, _ = w.Write([]byte(`{"data":[` +
				`{"id":"s1","title":"one","model":{"id":"m1","providerID":"p1"},"time":{"updated":123}},` +
				`{"id":"s2","title":"two","model":{"id":"m2","providerID":"p1"},"time":{"updated":123}}` +
				`]}`))
		case r.URL.Path == "/api/model":
			_, _ = w.Write([]byte(`{"data":[` +
				`{"providerID":"p1","modelID":"m1","limit":{"context":1000}},` +
				`{"providerID":"p1","modelID":"m2","limit":{"context":2000}}` +
				`]}`))
		case r.URL.Path == "/api/session/s1/message":
			_, _ = w.Write([]byte(`{"data":[{"type":"assistant","model":{"id":"m1","providerID":"p1"},"tokens":{"input":100,"output":50,"reasoning":25,"cache":{"read":300,"write":0}},"time":{"created":1000,"completed":2000}}]}`))
		case r.URL.Path == "/api/session/s2/message":
			lim, _ := strconv.Atoi(r.URL.Query().Get("limit"))
			if lim == 1 {
				_, _ = w.Write([]byte(`{"data":[{"type":"assistant","model":{"id":"m2","providerID":"p1"},"time":{"created":3000}}]}`))
				return
			}
			_, _ = w.Write([]byte(`{"data":[` +
				`{"type":"assistant","model":{"id":"m2","providerID":"p1"},"time":{"created":3000}},` +
				`{"type":"assistant","model":{"id":"m2","providerID":"p1"},"tokens":{"input":500,"output":100},"time":{"created":2000,"completed":2500}}` +
				`]}`))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	u, _ := url.Parse(srv.URL)
	port, _ := strconv.Atoi(u.Port())
	svc := &Service{
		port: port, password: "pw", client: srv.Client(),
		paths: kernel.Paths{StateDir: t.TempDir()},
		locks: map[string]bool{}, archives: map[string]bool{},
	}
	rec := httptest.NewRecorder()
	svc.handleSessions(rec, httptest.NewRequest(http.MethodGet, "/api/v1/bridge/sessions", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("status = %d, body=%s", rec.Code, rec.Body.String())
	}
	var env struct {
		OK       bool             `json:"ok"`
		Sessions []map[string]any `json:"sessions"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &env); err != nil {
		t.Fatalf("decode: %v body=%s", err, rec.Body.String())
	}
	if !env.OK || len(env.Sessions) != 2 {
		t.Fatalf("unexpected envelope: %s", rec.Body.String())
	}
	byID := map[string]map[string]any{}
	for _, s := range env.Sessions {
		byID[strVal(s, "id")] = s
	}
	s1 := byID["s1"]
	if got := int(numVal(s1["contextPct"])); got != 48 {
		t.Fatalf("s1 contextPct = %d, want 48 (row=%v)", got, s1)
	}
	ctx1 := mapVal(s1, "context")
	if int(numVal(ctx1["tokens"])) != 475 || strVal(ctx1, "modelId") != "m1" ||
		strVal(ctx1, "providerId") != "p1" || int64(numVal(ctx1["at"])) != 2000 {
		t.Fatalf("s1 context = %v", ctx1)
	}
	s2 := byID["s2"]
	if got := int(numVal(s2["contextPct"])); got != 30 {
		t.Fatalf("s2 contextPct = %d, want 30 (row=%v)", got, s2)
	}
	ctx2 := mapVal(s2, "context")
	if int(numVal(ctx2["tokens"])) != 600 || int64(numVal(ctx2["at"])) != 2500 {
		t.Fatalf("s2 context = %v", ctx2)
	}
}

func TestSessionContextUsesUsageEndpoint(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch {
		case r.URL.Path == "/api/experimental/session/s1/context/usage":
			// 压缩后 measured 归零，只有 estimatedTotal 可用
			_, _ = w.Write([]byte(`{"data":{"estimatedTotal":4000,"window":{"measured":0,"limit":20000,"model":{"id":"m1","providerID":"p1"}}}}`))
		case r.URL.Path == "/api/session/s1/message":
			// 旧助手消息还挂着压缩前的大 token，不能被它覆盖
			_, _ = w.Write([]byte(`{"data":[{"type":"assistant","model":{"id":"m1","providerID":"p1"},"tokens":{"input":15000,"output":100},"time":{"created":1000}}]}`))
		default:
			http.NotFound(w, r)
		}
	}))
	defer srv.Close()
	u, _ := url.Parse(srv.URL)
	port, _ := strconv.Atoi(u.Port())
	svc := &Service{port: port, password: "pw", client: srv.Client()}
	ctx, pct, ok := svc.sessionContext("s1", map[string]any{}, map[string]int{"p1/m1": 20000})
	if !ok {
		t.Fatal("expected context usage")
	}
	if got := int(numVal(ctx["tokens"])); got != 4000 {
		t.Fatalf("tokens = %d, want 4000", got)
	}
	if pct != 20 {
		t.Fatalf("pct = %d, want 20", pct)
	}
	if strVal(ctx, "modelId") != "m1" || strVal(ctx, "providerId") != "p1" {
		t.Fatalf("ctx = %v", ctx)
	}
}

func TestSessionContextSkipsUnknownModel(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasSuffix(r.URL.Path, "/message") {
			_, _ = w.Write([]byte(`{"data":[{"type":"assistant","model":{"id":"x","providerID":"p"},"tokens":{"input":10},"time":{"created":1}}]}`))
			return
		}
		http.NotFound(w, r)
	}))
	defer srv.Close()
	u, _ := url.Parse(srv.URL)
	port, _ := strconv.Atoi(u.Port())
	svc := &Service{port: port, password: "pw", client: srv.Client()}
	if _, _, ok := svc.sessionContext("s1", map[string]any{}, map[string]int{"p/m": 1000}); ok {
		t.Fatal("expected unknown model to produce no context")
	}
}
