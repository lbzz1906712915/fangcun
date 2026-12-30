package gateway

import (
	"context"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"

	"fangcun-guard/internal/kernel"
)

type route struct {
	method   string
	pattern  string
	parts    []string
	summary  string
	module   string
	fallback bool
	handler  http.HandlerFunc
}

type prefixRoute struct {
	prefix  string
	summary string
	module  string
	handler http.Handler
}

// shared 是同一张路由表；WithModule 出来的视图共用它，只多带一个模块归属（供清单统计）。
type shared struct {
	mu       sync.RWMutex
	routes   []route
	prefixes []prefixRoute
	observer func(method, pattern string, r *http.Request)
}

type Gateway struct {
	shared  *shared
	module  string
	name    string
	version string
	edition string
	bus     *kernel.Bus
	log     *kernel.Logger
}

// SetObserver 在命中已注册路由、进入 handler 之前回调，供用量统计等横切功能使用。
func (g *Gateway) SetObserver(fn func(method, pattern string, r *http.Request)) {
	g.shared.mu.Lock()
	g.shared.observer = fn
	g.shared.mu.Unlock()
}

// WithModule 返回共享同一张路由表、但把新注册接口归属到指定功能模块的网关视图。
func (g *Gateway) WithModule(module string) *Gateway {
	cp := *g
	cp.module = module
	return &cp
}

func New(name, version, edition string, bus *kernel.Bus, log *kernel.Logger) *Gateway {
	return &Gateway{
		shared: &shared{}, name: name, version: version, edition: edition, bus: bus, log: log,
	}
}

func (g *Gateway) Handle(method, pattern, summary string, h http.HandlerFunc) {
	g.handleRoute(method, pattern, summary, h, false)
}

// HandleFallback 注册保底精确路由：仅当没有普通精确路由、也没有模块前缀处理器时才命中。
// 供核心内置的最小文件 I/O 使用，文件模块装好后由模块自己的完整处理器接管同名接口。
func (g *Gateway) HandleFallback(method, pattern, summary string, h http.HandlerFunc) {
	g.handleRoute(method, pattern, summary, h, true)
}

func (g *Gateway) handleRoute(method, pattern, summary string, h http.HandlerFunc, fallback bool) {
	parts := splitPath(pattern)
	g.shared.mu.Lock()
	g.shared.routes = append(g.shared.routes, route{
		method:   strings.ToUpper(method),
		pattern:  pattern,
		parts:    parts,
		summary:  summary,
		module:   g.module,
		fallback: fallback,
		handler:  h,
	})
	g.shared.mu.Unlock()
}

func (g *Gateway) GET(pattern, summary string, h http.HandlerFunc) {
	g.Handle(http.MethodGet, pattern, summary, h)
}

func (g *Gateway) POST(pattern, summary string, h http.HandlerFunc) {
	g.Handle(http.MethodPost, pattern, summary, h)
}

func (g *Gateway) PUT(pattern, summary string, h http.HandlerFunc) {
	g.Handle(http.MethodPut, pattern, summary, h)
}

func (g *Gateway) DELETE(pattern, summary string, h http.HandlerFunc) {
	g.Handle(http.MethodDelete, pattern, summary, h)
}

// HandlePrefix 按路径前缀把请求交给独立模块进程的处理器；精确路由优先于前缀。
func (g *Gateway) HandlePrefix(prefix, summary string, h http.Handler) {
	prefix = strings.TrimSuffix(strings.TrimSpace(prefix), "/")
	if prefix == "" || !strings.HasPrefix(prefix, "/") {
		return
	}
	g.shared.mu.Lock()
	out := g.shared.prefixes[:0]
	for _, p := range g.shared.prefixes {
		if p.prefix != prefix {
			out = append(out, p)
		}
	}
	out = append(out, prefixRoute{prefix: prefix, summary: summary, module: g.module, handler: h})
	g.shared.prefixes = out
	g.shared.mu.Unlock()
}

// RemovePrefix 撤掉某个前缀处理器（模块卸载时）。
func (g *Gateway) RemovePrefix(prefix string) {
	prefix = strings.TrimSuffix(strings.TrimSpace(prefix), "/")
	g.shared.mu.Lock()
	out := g.shared.prefixes[:0]
	for _, p := range g.shared.prefixes {
		if p.prefix != prefix {
			out = append(out, p)
		}
	}
	g.shared.prefixes = out
	g.shared.mu.Unlock()
}

func matchPrefix(prefix, path string) bool {
	if prefix == "" {
		return false
	}
	if path == prefix {
		return true
	}
	return strings.HasPrefix(path, prefix+"/")
}

func (g *Gateway) Routes() []map[string]any {
	g.shared.mu.RLock()
	defer g.shared.mu.RUnlock()
	out := make([]map[string]any, 0, len(g.shared.routes))
	for _, r := range g.shared.routes {
		out = append(out, map[string]any{
			"method": r.method, "path": r.pattern, "summary": r.summary, "module": r.module,
		})
	}
	return out
}

// HostOnlyName 去掉端口与方括号，返回主机名。
func HostOnlyName(hostport string) string {
	hostport = strings.TrimSpace(hostport)
	if h, _, err := net.SplitHostPort(hostport); err == nil {
		hostport = h
	} else if strings.HasPrefix(hostport, "[") && strings.HasSuffix(hostport, "]") {
		hostport = strings.Trim(hostport, "[]")
	}
	return strings.TrimSuffix(strings.ToLower(hostport), ".")
}

// IsLocalHostname 判断 Host 或 URL 里的主机名是不是本机回环。
func IsLocalHostname(hostport string) bool {
	host := HostOnlyName(hostport)
	if host == "" {
		return false
	}
	if host == "localhost" || host == "tauri.localhost" {
		return true
	}
	if ip := net.ParseIP(host); ip != nil && ip.IsLoopback() {
		return true
	}
	return false
}

// OriginAllowed 只放行本机来源（桌面预览/本机网页）与同源请求，拒绝任意第三方站点跨域调用。
func OriginAllowed(origin, requestHost string) bool {
	origin = strings.TrimSpace(origin)
	if origin == "" {
		return true
	}
	u, err := url.Parse(origin)
	if err != nil || u.Host == "" {
		return false
	}
	if u.Scheme == "tauri" && (u.Host == "localhost" || u.Host == "127.0.0.1") {
		return true
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return false
	}
	if IsLocalHostname(u.Host) {
		return true
	}
	return strings.EqualFold(u.Host, strings.TrimSpace(requestHost))
}

func (g *Gateway) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	origin := strings.TrimSpace(r.Header.Get("Origin"))
	if origin != "" {
		if !OriginAllowed(origin, r.Host) {
			Fail(w, http.StatusForbidden, "bad-origin", "不允许的跨域来源")
			return
		}
		w.Header().Set("Access-Control-Allow-Origin", origin)
		w.Header().Add("Vary", "Origin")
	}
	w.Header().Set("Access-Control-Allow-Headers", "Content-Type, X-Device-ID, Authorization")
	w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
	if r.Method == http.MethodOptions {
		w.WriteHeader(http.StatusNoContent)
		return
	}
	path := strings.TrimSuffix(r.URL.Path, "/")
	if path == "" {
		path = "/"
	}
	segments := splitPath(path)
	g.shared.mu.RLock()
	routes := append([]route(nil), g.shared.routes...)
	prefixes := append([]prefixRoute(nil), g.shared.prefixes...)
	observer := g.shared.observer
	g.shared.mu.RUnlock()
	methodMismatch := false
	serve := func(rt route, params map[string]string) {
		if observer != nil {
			observer(rt.method, rt.pattern, r)
		}
		ctx := context.WithValue(r.Context(), paramsKey{}, params)
		rt.handler(w, r.WithContext(ctx))
	}
	for _, rt := range routes {
		if rt.fallback {
			continue
		}
		params, ok := match(rt.parts, segments)
		if !ok {
			continue
		}
		if rt.method != r.Method {
			methodMismatch = true
			continue
		}
		serve(rt, params)
		return
	}
	var chosen *prefixRoute
	for i := range prefixes {
		p := &prefixes[i]
		if !matchPrefix(p.prefix, path) {
			continue
		}
		if chosen == nil || len(p.prefix) > len(chosen.prefix) {
			chosen = p
		}
	}
	if chosen != nil {
		if observer != nil {
			observer(r.Method, chosen.prefix+"/{...}", r)
		}
		chosen.handler.ServeHTTP(w, r)
		return
	}
	for _, rt := range routes {
		if !rt.fallback {
			continue
		}
		params, ok := match(rt.parts, segments)
		if !ok {
			continue
		}
		if rt.method != r.Method {
			methodMismatch = true
			continue
		}
		serve(rt, params)
		return
	}
	if methodMismatch {
		Fail(w, http.StatusMethodNotAllowed, "method-not-allowed", "")
		return
	}
	Fail(w, http.StatusNotFound, "not-found", "没有这个接口: "+path)
}

type paramsKey struct{}

func Param(r *http.Request, name string) string {
	if p, ok := r.Context().Value(paramsKey{}).(map[string]string); ok {
		return p[name]
	}
	return ""
}

func splitPath(p string) []string {
	p = strings.Trim(p, "/")
	if p == "" {
		return nil
	}
	return strings.Split(p, "/")
}

func match(pattern, actual []string) (map[string]string, bool) {
	wildcard := len(pattern) > 0 && strings.HasPrefix(pattern[len(pattern)-1], "{") &&
		strings.HasSuffix(pattern[len(pattern)-1], "...}")
	if wildcard {
		prefix := pattern[:len(pattern)-1]
		if len(actual) < len(prefix)+1 {
			return nil, false
		}
		params, ok := match(prefix, actual[:len(prefix)])
		if !ok {
			return nil, false
		}
		name := strings.TrimSuffix(strings.TrimPrefix(pattern[len(pattern)-1], "{"), "...}")
		if params == nil {
			params = map[string]string{}
		}
		params[name] = strings.Join(actual[len(prefix):], "/")
		return params, true
	}
	if len(pattern) != len(actual) {
		return nil, false
	}
	var params map[string]string
	for i, seg := range pattern {
		if strings.HasPrefix(seg, "{") && strings.HasSuffix(seg, "}") {
			if actual[i] == "" {
				return nil, false
			}
			if params == nil {
				params = map[string]string{}
			}
			params[strings.TrimSuffix(strings.TrimPrefix(seg, "{"), "}")] = actual[i]
			continue
		}
		if seg != actual[i] {
			return nil, false
		}
	}
	return params, true
}

type errorBody struct {
	OK      bool   `json:"ok"`
	Error   string `json:"error"`
	Message string `json:"message,omitempty"`
}

func WriteJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}

func OK(w http.ResponseWriter, fields map[string]any) {
	if fields == nil {
		fields = map[string]any{}
	}
	fields["ok"] = true
	WriteJSON(w, http.StatusOK, fields)
}

func Fail(w http.ResponseWriter, code int, errCode, msg string) {
	WriteJSON(w, code, errorBody{OK: false, Error: errCode, Message: msg})
}

func DecodeJSON(r *http.Request, v any) error {
	defer r.Body.Close()
	dec := json.NewDecoder(io.LimitReader(r.Body, 4<<20))
	return dec.Decode(v)
}

func IntQuery(r *http.Request, key string, def int) int {
	q := r.URL.Query().Get(key)
	if n, err := strconv.Atoi(q); err == nil {
		return n
	}
	return def
}

func (g *Gateway) Logger() *kernel.Logger { return g.log }
func (g *Gateway) Bus() *kernel.Bus       { return g.bus }
