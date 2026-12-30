package memory

import (
	"bytes"
	"io"
	"net/http"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
)

// proxyWrite 把子机的记忆写类请求原样转给主机；主机是 Agent 仓库唯一写入源。
func (s *Service) proxyWrite(w http.ResponseWriter, r *http.Request, base string) {
	body, err := io.ReadAll(io.LimitReader(r.Body, 8<<20))
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-body", err.Error())
		return
	}
	url := strings.TrimRight(strings.TrimSpace(base), "/") + r.URL.RequestURI()
	req, err := http.NewRequestWithContext(r.Context(), r.Method, url, bytes.NewReader(body))
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "proxy-failed", err.Error())
		return
	}
	if ct := r.Header.Get("Content-Type"); ct != "" {
		req.Header.Set("Content-Type", ct)
	}
	if id := r.Header.Get("X-Device-ID"); id != "" {
		req.Header.Set("X-Device-ID", id)
	}
	if authz := r.Header.Get("Authorization"); authz != "" {
		req.Header.Set("Authorization", authz)
	}
	client := &http.Client{Timeout: 120 * time.Second}
	resp, err := client.Do(req)
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "host-unreachable", "主机不可达，记忆写入未提交："+err.Error())
		return
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if ct := resp.Header.Get("Content-Type"); ct != "" {
		w.Header().Set("Content-Type", ct)
	}
	w.WriteHeader(resp.StatusCode)
	_, _ = w.Write(raw)
}
