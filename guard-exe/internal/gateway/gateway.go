package gateway

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"strconv"
	"strings"
	"sync"

	"fangcun-guard/internal/kernel"
)

type route struct {
	method  string
	pattern string
	parts   []string
	summary string
	handler http.HandlerFunc
}

type Gateway struct {
	mu      sync.RWMutex
	routes  []route
	name    string
	version string
	edition string
	bus     *kernel.Bus
	log     *kernel.Logger
}

func New(name, version, edition string, bus *kernel.Bus, log *kernel.Logger) *Gateway {
	return &Gateway{name: name, version: version, edition: edition, bus: bus, log: log}
}

func (g *Gateway) Handle(method, pattern, summary string, h http.HandlerFunc) {
	parts := splitPath(pattern)
	g.mu.Lock()
	g.routes = append(g.routes, route{
		method:  strings.ToUpper(method),
		pattern: pattern,
		parts:   parts,
		summary: summary,
		handler: h,
	})
	g.mu.Unlock()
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

func (g *Gateway) Routes() []map[string]any {
	g.mu.RLock()
	defer g.mu.RUnlock()
	out := make([]map[string]any, 0, len(g.routes))
	for _, r := range g.routes {
		out = append(out, map[string]any{
			"method": r.method, "path": r.pattern, "summary": r.summary,
		})
	}
	return out
}

func (g *Gateway) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Access-Control-Allow-Origin", "*")
	w.Header().Set("Access-Control-Allow-Headers", "Content-Type, X-Device-ID")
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
	g.mu.RLock()
	routes := append([]route(nil), g.routes...)
	g.mu.RUnlock()
	methodMismatch := false
	for _, rt := range routes {
		params, ok := match(rt.parts, segments)
		if !ok {
			continue
		}
		if rt.method != r.Method {
			methodMismatch = true
			continue
		}
		ctx := context.WithValue(r.Context(), paramsKey{}, params)
		rt.handler(w, r.WithContext(ctx))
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
