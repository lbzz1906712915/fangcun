package auth

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"fangcun-guard/internal/gateway"
)

func newTestService(t *testing.T, lite bool) *Service {
	t.Helper()
	svc, err := New(filepath.Join(t.TempDir(), "auth.json"), lite, nil, nil)
	if err != nil {
		t.Fatal(err)
	}
	return svc
}

func TestPairClaimAndAuth(t *testing.T) {
	host := newTestService(t, false)
	code, err := host.NewPairCode()
	if err != nil {
		t.Fatal(err)
	}
	token, client, err := host.Claim(code, "phone-1", "手机", "android")
	if err != nil {
		t.Fatal(err)
	}
	if token == "" || client.ID != "phone-1" {
		t.Fatalf("unexpected claim: %q %+v", token, client)
	}
	p, ok := host.Authenticate(token)
	if !ok || p.Kind != KindClient || p.ID != "phone-1" {
		t.Fatalf("token auth failed: %+v %v", p, ok)
	}
	if _, _, err := host.Claim(code, "phone-2", "手机2", "android"); err == nil {
		t.Fatal("pair code must be single use")
	}
}

func TestAllowlistSyncAndLiteAuth(t *testing.T) {
	host := newTestService(t, false)
	host.SetKnownPeerLookup(func(id string) bool { return id == "win-1" })
	lite := newTestService(t, true)
	lite.SetHostBase(func() string { return "http://127.0.0.1" })

	// 主机先生成子机迁移令牌（模拟 peers.json 里认识的旧子机）。
	allowed, pending := host.AuthorizeNodeConnect("", "win-1", "子机")
	if !allowed || pending == "" {
		t.Fatalf("expected migration token, got allowed=%v pending=%q", allowed, pending)
	}
	host.MarkNodeDelivered("win-1")
	if allowed, _ := host.AuthorizeNodeConnect("", "win-1", "子机"); allowed {
		t.Fatal("repeat unauthenticated connect must be rejected after delivery")
	}
	if allowed, _ := host.AuthorizeNodeConnect(pending, "win-1", "子机"); !allowed {
		t.Fatal("node token should be accepted")
	}
	if err := lite.SetNodeIdentity("win-1", pending); err != nil {
		t.Fatal(err)
	}

	// 手机在主机上配对后，子机同步到哈希并能在本地校验手机令牌。
	code, _ := host.NewPairCode()
	phoneToken, _, err := host.Claim(code, "phone-1", "手机", "android")
	if err != nil {
		t.Fatal(err)
	}
	clients := host.Allowlist()
	lite.applyAllowlist(clients)
	if p, ok := lite.Authenticate(phoneToken); !ok || p.Kind != KindClient {
		t.Fatalf("lite should accept synced client token: %+v %v", p, ok)
	}
	if p, ok := lite.Authenticate(pending); !ok || p.Kind != KindNode {
		t.Fatalf("lite should accept own node token: %+v %v", p, ok)
	}
	if tok := host.NodeTokenFor("win-1"); tok != pending {
		t.Fatalf("host node lookup = %q, want issued token", tok)
	}
}

func TestMiddlewareMainVsTunnel(t *testing.T) {
	host := newTestService(t, false)
	next := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { _, _ = w.Write([]byte("ok")) })

	// 主入口回环放行（本机桌面/内部进程）。
	req := httptest.NewRequest(http.MethodGet, "/api/v1/snapshot", nil)
	req.Host = "127.0.0.1:8888"
	req.RemoteAddr = "127.0.0.1:12345"
	rec := httptest.NewRecorder()
	host.Wrap(next, true, false).ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("main loopback should pass, got %d", rec.Code)
	}

	// 隧道入口即使来源是 127.0.0.1（frp 转发）也必须带令牌。
	rec = httptest.NewRecorder()
	host.Wrap(next, false, true).ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("tunnel ingress without token should 401, got %d", rec.Code)
	}

	// 非核心/三方入口走隧道不要求设备令牌：网页入口由 App 自己校验登录，分享链接靠链接自带的随机 token。
	for _, tc := range []struct{ method, path string }{
		{http.MethodGet, "/hetu/api/invoices"},
		{http.MethodPost, "/hetu/api/invoices"},
		{http.MethodGet, "/s/abcdefghijklmnop"},
		{http.MethodGet, "/s/abcdefghijklmnop/sub/file.txt"},
		{http.MethodHead, "/s/abcdefghijklmnop"},
		{http.MethodGet, "/"},
		{http.MethodGet, "/h5/gomoku/index.html"},
	} {
		req = httptest.NewRequest(tc.method, tc.path, nil)
		req.Host = "47.108.81.129:16178"
		req.RemoteAddr = "127.0.0.1:12345"
		rec = httptest.NewRecorder()
		host.Wrap(next, false, true).ServeHTTP(rec, req)
		if rec.Code != http.StatusOK {
			t.Fatalf("tunnel %s %s should pass, got %d", tc.method, tc.path, rec.Code)
		}
	}
	// 核心/管理接口未带令牌仍然 401。
	for _, path := range []string{"/api/v1/snapshot", "/api/v1/files", "/api/v1/share", "/api/v1/bridge/prompt", "/api/v1/settings"} {
		req = httptest.NewRequest(http.MethodGet, path, nil)
		req.Host = "47.108.81.129:16178"
		req.RemoteAddr = "127.0.0.1:12345"
		rec = httptest.NewRecorder()
		host.Wrap(next, false, true).ServeHTTP(rec, req)
		if rec.Code != http.StatusUnauthorized {
			t.Fatalf("tunnel %s without token should 401, got %d", path, rec.Code)
		}
	}

	// 公开探测面不要求令牌，但 discovery 不返回设备表（这里只验状态码）。
	req = httptest.NewRequest(http.MethodGet, "/api/v1/discovery", nil)
	req.Host = "192.168.1.65:8888"
	req.RemoteAddr = "192.168.1.20:5555"
	rec = httptest.NewRecorder()
	host.Wrap(next, true, false).ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("public discovery should pass, got %d", rec.Code)
	}

	// 带令牌的主机 /dl 公开、其他接口通过。
	code, _ := host.NewPairCode()
	token, _, _ := host.Claim(code, "p", "", "")
	req = httptest.NewRequest(http.MethodGet, "/api/v1/snapshot", nil)
	req.Host = "192.168.1.65:8888"
	req.RemoteAddr = "192.168.1.20:5555"
	req.Header.Set("Authorization", "Bearer "+token)
	rec = httptest.NewRecorder()
	host.Wrap(next, true, false).ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("client token should pass, got %d", rec.Code)
	}
}

func TestPairPageRequiresLocalGeneration(t *testing.T) {
	host := newTestService(t, false)
	host.SetSelfRoutes(func() []map[string]any {
		return []map[string]any{{"baseUrl": "http://192.168.1.65:8888/", "transport": "lan", "healthy": true}}
	})
	g := gateway.New("fangcun-backend", "test", "full", nil, nil)
	host.Register(g)

	// 外部地址访问 /pair 不带 code，不能生成配对码。
	req := httptest.NewRequest(http.MethodGet, "/pair", nil)
	req.RemoteAddr = "192.168.1.20:5555"
	req.Host = "192.168.1.65:8888"
	rec := httptest.NewRecorder()
	host.Wrap(g, true, false).ServeHTTP(rec, req)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("remote /pair should be forbidden, got %d", rec.Code)
	}

	// 本机访问 /pair 返回二维码和配对码。
	req = httptest.NewRequest(http.MethodGet, "/pair", nil)
	req.RemoteAddr = "127.0.0.1:5555"
	req.Host = "127.0.0.1:8888"
	rec = httptest.NewRecorder()
	host.Wrap(g, true, false).ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("local /pair should render, got %d", rec.Code)
	}
	body := rec.Body.String()
	if !strings.Contains(body, "data:image/png;base64,") || !strings.Contains(body, "5 分钟内有效") {
		t.Fatalf("pair page missing qr/code text: %s", body[:min(len(body), 300)])
	}
}

func TestLiteSyncAndClaimForwarding(t *testing.T) {
	host := newTestService(t, false)
	host.SetKnownPeerLookup(func(id string) bool { return id == "win-1" })
	lite := newTestService(t, true)
	allowed, nodeToken := host.AuthorizeNodeConnect("", "win-1", "子机")
	if !allowed || nodeToken == "" {
		t.Fatal("migration token missing")
	}
	host.MarkNodeDelivered("win-1")

	hg := gateway.New("fangcun-backend", "test", "full", nil, nil)
	host.Register(hg)
	hs := httptest.NewServer(host.Wrap(hg, false, true))
	defer hs.Close()

	if err := lite.SetNodeIdentity("win-1", nodeToken); err != nil {
		t.Fatal(err)
	}
	lite.SetHostBase(func() string { return hs.URL })
	if err := lite.SyncFromHost(context.Background()); err != nil {
		t.Fatal(err)
	}
	code, err := host.NewPairCode()
	if err != nil {
		t.Fatal(err)
	}
	lg := gateway.New("fangcun-backend", "test", "lite", nil, nil)
	lite.Register(lg)
	ls := httptest.NewServer(lite.Wrap(lg, false, true))
	defer ls.Close()
	body := strings.NewReader(`{"code":"` + code + `","id":"phone-9","name":"手机","platform":"android"}`)
	req, _ := http.NewRequest(http.MethodPost, ls.URL+"/api/v1/auth/pair/claim", body)
	req.Header.Set("Content-Type", "application/json")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		t.Fatalf("claim via lite failed: HTTP %d", resp.StatusCode)
	}
	var out struct {
		OK    bool   `json:"ok"`
		Token string `json:"token"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&out); err != nil || !out.OK || out.Token == "" {
		t.Fatalf("bad claim response: %+v %v", out, err)
	}
	if p, ok := lite.Authenticate(out.Token); !ok || p.ID != "phone-9" {
		t.Fatalf("lite did not remember claimed client: %+v %v", p, ok)
	}
	if p, ok := host.Authenticate(out.Token); !ok || p.ID != "phone-9" {
		t.Fatalf("host did not remember claimed client: %+v %v", p, ok)
	}
}

func TestOriginAndLoopbackHostGate(t *testing.T) {
	host := newTestService(t, false)
	next := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { _, _ = w.Write([]byte("ok")) })
	wrap := host.Wrap(next, true, false)

	req := httptest.NewRequest(http.MethodGet, "http://127.0.0.1:8888/api/v1/snapshot", nil)
	req.RemoteAddr = "127.0.0.1:5555"
	req.Header.Set("Origin", "https://evil.example")
	rec := httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("evil origin should be forbidden, got %d", rec.Code)
	}

	req = httptest.NewRequest(http.MethodGet, "http://evil.example:8888/api/v1/snapshot", nil)
	req.RemoteAddr = "127.0.0.1:5555"
	rec = httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("rebound host should require token, got %d", rec.Code)
	}

	req = httptest.NewRequest(http.MethodGet, "http://127.0.0.1:8888/api/v1/snapshot", nil)
	req.RemoteAddr = "127.0.0.1:5555"
	req.Header.Set("Origin", "http://localhost:1420")
	rec = httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("localhost origin should pass, got %d", rec.Code)
	}
}

func TestNodeTokenScopeAndQueryToken(t *testing.T) {
	host := newTestService(t, false)
	host.SetKnownPeerLookup(func(id string) bool { return id == "win-1" })
	allowed, nodeToken := host.AuthorizeNodeConnect("", "win-1", "子机")
	if !allowed || nodeToken == "" {
		t.Fatal("migration token missing")
	}
	host.MarkNodeDelivered("win-1")
	next := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { _, _ = w.Write([]byte("ok")) })
	wrap := host.Wrap(next, false, true)

	req := httptest.NewRequest(http.MethodGet, "http://host/api/v1/snapshot", nil)
	req.RemoteAddr = "192.168.1.9:5555"
	req.Header.Set("Authorization", "Bearer "+nodeToken)
	rec := httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("node token on snapshot should be forbidden, got %d", rec.Code)
	}
	req = httptest.NewRequest(http.MethodGet, "http://host/api/v1/auth/allowlist", nil)
	req.RemoteAddr = "192.168.1.9:5555"
	req.Header.Set("Authorization", "Bearer "+nodeToken)
	rec = httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("node token on allowlist should pass, got %d", rec.Code)
	}

	code, _ := host.NewPairCode()
	phoneToken, _, err := host.Claim(code, "phone-1", "手机", "android")
	if err != nil {
		t.Fatal(err)
	}
	req = httptest.NewRequest(http.MethodGet, "http://host/api/v1/snapshot?token="+phoneToken, nil)
	req.RemoteAddr = "192.168.1.20:5555"
	rec = httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("query token on snapshot should be rejected, got %d", rec.Code)
	}
	req = httptest.NewRequest(http.MethodGet, "http://host/api/v1/files/raw?path=x&token="+phoneToken, nil)
	req.RemoteAddr = "192.168.1.20:5555"
	rec = httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("query token on read-only media should pass, got %d", rec.Code)
	}
}

func TestUnenrolledLiteBlocksRemote(t *testing.T) {
	lite := newTestService(t, true)
	next := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { _, _ = w.Write([]byte("ok")) })
	wrap := lite.Wrap(next, false, true)
	req := httptest.NewRequest(http.MethodGet, "http://win/api/v1/snapshot", nil)
	req.RemoteAddr = "192.168.1.20:5555"
	rec := httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("unenrolled lite remote snapshot should 401, got %d", rec.Code)
	}
	req = httptest.NewRequest(http.MethodGet, "http://win/api/v1/discovery", nil)
	req.RemoteAddr = "192.168.1.20:5555"
	rec = httptest.NewRecorder()
	wrap.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("public discovery should still pass, got %d", rec.Code)
	}
}

func TestLiteClientAllowlistExpiresWhenHostUnreachable(t *testing.T) {
	lite := newTestService(t, true)
	code, _ := newTestService(t, false).NewPairCode()
	_ = code
	// 直接注入一条客户端哈希并模拟 8 天没同步主机。
	hash := hashToken("phone-token")
	lite.applyAllowlist([]Client{{ID: "p1", TokenHash: hash}})
	if _, ok := lite.Authenticate("phone-token"); !ok {
		t.Fatal("fresh allowlist should accept client token")
	}
	lite.mu.Lock()
	lite.state.LastSyncAt = time.Now().Add(-clientAllowlistTTL - time.Hour).Unix()
	lite.mu.Unlock()
	if _, ok := lite.Authenticate("phone-token"); ok {
		t.Fatal("stale allowlist should reject client token until synced")
	}
	if err := lite.SetNodeIdentity("win-1", "node-secret"); err != nil {
		t.Fatal(err)
	}
	if p, ok := lite.Authenticate("node-secret"); !ok || p.Kind != KindNode {
		t.Fatal("own node token should still work when allowlist stale")
	}
}
