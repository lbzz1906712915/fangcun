package main

import (
	"bytes"
	"encoding/json"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/kernel"
)

type apiLogWriter struct {
	mu   sync.Mutex
	path string
}

func newAPILogWriter() *apiLogWriter {
	dir := strings.TrimSpace(os.Getenv("GUARD_API_LOGS_DIR"))
	if dir == "" {
		dir = filepath.Join(kernel.AIRoot(), "assets", "state", "api-logs")
	}
	_ = os.MkdirAll(dir, 0o755)
	return &apiLogWriter{path: filepath.Join(dir, "8888.log")}
}

type captureWriter struct {
	http.ResponseWriter
	status int
	buf    bytes.Buffer
	limit  int
}

func (c *captureWriter) WriteHeader(code int) {
	c.status = code
	c.ResponseWriter.WriteHeader(code)
}

func (c *captureWriter) Write(b []byte) (int, error) {
	if c.status == 0 {
		c.status = 200
	}
	if c.buf.Len() < c.limit {
		remain := c.limit - c.buf.Len()
		if len(b) < remain {
			c.buf.Write(b)
		} else {
			c.buf.Write(b[:remain])
		}
	}
	return c.ResponseWriter.Write(b)
}

func (c *captureWriter) Flush() {
	if f, ok := c.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

func skipLog(path string) bool {
	switch {
	case path == "/api/v1/logs" || path == "/logs" || strings.HasPrefix(path, "/api/v1/logs/"):
		return true
	case strings.HasPrefix(path, "/api/v1/files/raw") || strings.HasPrefix(path, "/api/v1/files/preview"):
		return true
	case strings.Contains(path, "/events") || strings.HasPrefix(path, "/api/v1/chat/stream"):
		return true
	case path == "/" || path == "/help" || path == "/api/v1/help":
		return true
	// 配对页、鉴权接口的请求/回包里带配对码与一次性令牌，不落 API 日志。
	case path == "/pair" || strings.HasPrefix(path, "/api/v1/auth/"):
		return true
	// 面板账号下发给已配对客户端，凭据不能落本机 API 日志。
	case path == "/api/v1/tunnel/panel-access":
		return true
	}
	return false
}

// redactQuery 把 token/code 等敏感查询参数替换成 ***，避免写进本机 API 日志。
func redactQuery(raw string) string {
	if raw == "" {
		return ""
	}
	parts := strings.Split(raw, "&")
	for i, part := range parts {
		key := part
		if j := strings.IndexByte(part, '='); j >= 0 {
			key = part[:j]
		}
		switch strings.ToLower(key) {
		case "token", "code", "ticket", "sig", "signature":
			parts[i] = key + "=***"
		}
	}
	return strings.Join(parts, "&")
}

func (w *apiLogWriter) wrap(next http.Handler) http.Handler {
	return http.HandlerFunc(func(rw http.ResponseWriter, r *http.Request) {
		p := r.URL.Path
		if r.Method == "OPTIONS" || skipLog(p) {
			next.ServeHTTP(rw, r)
			return
		}
		cw := &captureWriter{ResponseWriter: rw, limit: 8192}
		next.ServeHTTP(cw, r)
		status := cw.status
		if status == 0 {
			status = 200
		}
		var out any
		trimmed := bytes.TrimSpace(cw.buf.Bytes())
		if len(trimmed) > 0 && trimmed[0] == '{' || (len(trimmed) > 0 && trimmed[0] == '[') {
			var parsed any
			if json.Unmarshal(trimmed, &parsed) == nil {
				out = parsed
			}
		}
		if out == nil && len(trimmed) > 0 {
			s := string(trimmed)
			if len(s) > 2000 {
				s = s[:2000]
			}
			out = s
		}
		remote := r.RemoteAddr
		if host, _, err := net.SplitHostPort(remote); err == nil {
			remote = host
		}
		via := "lan"
		if remote == "127.0.0.1" || remote == "::1" || remote == "localhost" {
			via = "local"
		}
		now := time.Now().UTC().Format(time.RFC3339)
		path := p
		if r.URL.RawQuery != "" {
			path += "?" + redactQuery(r.URL.RawQuery)
		}
		rec := map[string]any{
			"t": now, "port": 8888, "m": r.Method, "p": path,
			"in": map[string]any{"query": redactedQueryMap(r.URL.Query())}, "status": status, "out": out,
			"via": via, "d": now + " :8888 " + r.Method + " " + path,
		}
		raw, err := json.Marshal(rec)
		if err != nil {
			return
		}
		raw = append(raw, '\n')
		w.mu.Lock()
		defer w.mu.Unlock()
		if f, err := os.OpenFile(w.path, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644); err == nil {
			_, _ = f.Write(raw)
			_ = f.Close()
		}
	})
}

func redactedQueryMap(q url.Values) map[string]any {
	out := map[string]any{}
	for k, vs := range q {
		switch strings.ToLower(k) {
		case "token", "code", "ticket", "sig", "signature":
			out[k] = "***"
		default:
			out[k] = vs
		}
	}
	return out
}
