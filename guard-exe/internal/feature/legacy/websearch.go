package legacy

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/platform"
)

const websearchPort = 18893

var websearchMu sync.Mutex

func (s *Service) websearchHealthy() bool {
	c := &http.Client{Timeout: 2 * time.Second}
	resp, err := c.Get(fmt.Sprintf("http://127.0.0.1:%d/health", websearchPort))
	if err != nil {
		return false
	}
	defer resp.Body.Close()
	var doc map[string]any
	_ = json.NewDecoder(resp.Body).Decode(&doc)
	return doc["status"] == "ok"
}

func (s *Service) ensureWebsearch() error {
	if s.websearchHealthy() {
		return nil
	}
	websearchMu.Lock()
	defer websearchMu.Unlock()
	if s.websearchHealthy() {
		return nil
	}
	root := filepath.Join(s.aiRoot, "assets", "runtime", "websearch")
	entry := filepath.Join(root, "node_modules", "open-websearch", "build", "index.js")
	node := os.Getenv("GUARD_WEBSEARCH_NODE")
	if node == "" {
		if bin, ok := envs.ResolveBin("node"); ok {
			node = bin
		} else {
			p := filepath.Join(s.aiRoot, "assets", "runtime", "node", "v26.13.1", "bin", "node")
			if _, err := os.Stat(p); err == nil {
				node = p
			} else {
				node = "node"
			}
		}
	}
	cmd := exec.Command(node, entry, "serve", "--port", strconv.Itoa(websearchPort))
	platform.HideConsole(cmd)
	cmd.Dir = root
	env := os.Environ()
	env = append(env, "DEFAULT_SEARCH_ENGINE=baidu", "ALLOWED_SEARCH_ENGINES=baidu,bing")
	cmd.Env = env
	devnull, _ := os.OpenFile(os.DevNull, os.O_WRONLY, 0)
	if devnull != nil {
		cmd.Stdout, cmd.Stderr = devnull, devnull
	}
	if err := cmd.Start(); err != nil {
		return err
	}
	s.wsMu.Lock()
	s.wsCmd = cmd
	s.wsMu.Unlock()
	go func(c *exec.Cmd) {
		_ = c.Wait()
		s.wsMu.Lock()
		if s.wsCmd == c {
			s.wsCmd = nil
		}
		s.wsMu.Unlock()
	}(cmd)
	deadline := time.Now().Add(6 * time.Second)
	for time.Now().Before(deadline) {
		if s.websearchHealthy() {
			return nil
		}
		time.Sleep(250 * time.Millisecond)
	}
	return fmt.Errorf("联网搜索上游未就绪")
}

func (s *Service) websearchJSON(method, path string, payload any, timeout time.Duration) (map[string]any, int, error) {
	if err := s.ensureWebsearch(); err != nil {
		return nil, 503, err
	}
	var body io.Reader
	if payload != nil {
		raw, _ := json.Marshal(payload)
		body = bytes.NewReader(raw)
	}
	req, err := http.NewRequest(method, fmt.Sprintf("http://127.0.0.1:%d%s", websearchPort, path), body)
	if err != nil {
		return nil, 502, err
	}
	if payload != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := (&http.Client{Timeout: timeout}).Do(req)
	if err != nil {
		return nil, 502, err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return nil, 502, err
	}
	var doc map[string]any
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil, 502, fmt.Errorf("上游回包不是 JSON")
	}
	return doc, resp.StatusCode, nil
}

func websearchFail(w http.ResponseWriter, code string, msg string, status int) {
	gateway.Fail(w, status, "search_"+code, msg)
}

func (s *Service) handleWebsearchStatus(w http.ResponseWriter, _ *http.Request) {
	doc, code, err := s.websearchJSON(http.MethodGet, "/status", nil, 5*time.Second)
	if err != nil || code < 200 || code >= 300 {
		status := 503
		if code == 502 {
			status = 502
		}
		websearchFail(w, "upstream_unreachable", fmt.Sprint(err), status)
		return
	}
	data, _ := doc["data"].(map[string]any)
	if data == nil {
		data = map[string]any{}
	}
	data["guard"] = map[string]any{
		"port": websearchPort, "defaultEngine": "baidu", "allowedEngines": []string{"baidu", "bing"},
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "data": data})
}

type websearchPayload struct {
	Query    string   `json:"query"`
	Q        string   `json:"q"`
	Limit    any      `json:"limit"`
	Engines  []string `json:"engines"`
	URL      string   `json:"url"`
	MaxChars any      `json:"maxChars"`
	Render   string   `json:"renderMode"`
	MaxC     any      `json:"max_chars"`
}

func pickString(m map[string]any, keys ...string) string {
	for _, k := range keys {
		if v, ok := m[k].(string); ok && strings.TrimSpace(v) != "" {
			return strings.TrimSpace(v)
		}
	}
	return ""
}

func (s *Service) doWebsearchSearch(w http.ResponseWriter, q string, limit any, engines []string) {
	if q == "" {
		websearchFail(w, "bad_request", "q 不能为空", 400)
		return
	}
	allowed := map[string]bool{"baidu": true, "bing": true}
	for _, e := range engines {
		if !allowed[e] {
			websearchFail(w, "engine_not_allowed", "引擎不在允许清单内", 400)
			return
		}
	}
	payload := map[string]any{"query": q}
	if limit != nil {
		payload["limit"] = limit
	}
	if len(engines) > 0 {
		payload["engines"] = engines
	}
	start := time.Now()
	doc, code, err := s.websearchJSON(http.MethodPost, "/search", payload, 20*time.Second)
	if err != nil {
		websearchFail(w, "upstream_unreachable", err.Error(), 502)
		return
	}
	if code < 200 || code >= 300 || doc["status"] != "ok" {
		msg := fmt.Sprintf("搜索失败 HTTP %d", code)
		if e, ok := doc["error"].(map[string]any); ok {
			if m, _ := e["message"].(string); m != "" {
				msg = m
			}
		}
		websearchFail(w, "search_failed", msg, 502)
		return
	}
	data, _ := doc["data"].(map[string]any)
	results, _ := data["results"].([]any)
	if results == nil {
		results = []any{}
	}
	eng := engines
	if len(eng) == 0 {
		eng = []string{"baidu"}
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "query": q, "engines": eng, "count": len(results),
		"seconds": round2(time.Since(start)), "results": results,
		"partialFailures": data["partialFailures"],
	})
}

func round2(d time.Duration) float64 {
	return float64(int64(d/time.Millisecond)) / 100.0
}

func (s *Service) handleWebsearchSearch(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		websearchFail(w, "bad_request", "请求体要是一段 JSON", 400)
		return
	}
	var engines []string
	if arr, ok := body["engines"].([]any); ok {
		for _, v := range arr {
			if s, ok := v.(string); ok && strings.TrimSpace(s) != "" {
				engines = append(engines, strings.TrimSpace(s))
			}
		}
	}
	if s, ok := body["engine"].(string); ok && strings.TrimSpace(s) != "" {
		engines = append(engines, strings.TrimSpace(s))
	}
	s.doWebsearchSearch(w, pickString(body, "q", "query"), body["limit"], engines)
}

func parseKVInt(raw any) any {
	switch v := raw.(type) {
	case float64:
		return int(v)
	case string:
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil {
			return n
		}
	}
	return nil
}

func (s *Service) doWebsearchFetch(w http.ResponseWriter, target string, maxChars any, render string) {
	if target == "" {
		websearchFail(w, "bad_request", "url 不能为空", 400)
		return
	}
	payload := map[string]any{"url": target}
	if n := parseKVInt(maxChars); n != nil {
		iv := n.(int)
		if iv < 1000 || iv > 200000 {
			websearchFail(w, "bad_request", "maxChars 取值 1000-200000", 400)
			return
		}
		payload["maxChars"] = iv
	}
	if render != "" {
		payload["renderMode"] = render
	}
	doc, code, err := s.websearchJSON(http.MethodPost, "/fetch-web", payload, 30*time.Second)
	if err != nil {
		websearchFail(w, "upstream_unreachable", err.Error(), 502)
		return
	}
	if code < 200 || code >= 300 || doc["status"] != "ok" {
		websearchFail(w, "fetch_failed", fmt.Sprintf("抓取失败 HTTP %d", code), 502)
		return
	}
	data, _ := doc["data"].(map[string]any)
	if data == nil {
		data = map[string]any{}
	}
	if _, ok := data["ok"]; !ok {
		data["ok"] = true
	}
	gateway.WriteJSON(w, http.StatusOK, data)
}

func (s *Service) handleWebsearchFetch(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		websearchFail(w, "bad_request", "请求体要是一段 JSON", 400)
		return
	}
	s.doWebsearchFetch(w, pickString(body, "url"), body["maxChars"], pickString(body, "renderMode"))
}

func (s *Service) handleV1Search(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	text := strings.TrimSpace(q.Get("q"))
	if text == "" {
		text = strings.TrimSpace(q.Get("query"))
	}
	var engines []string
	for _, e := range strings.Split(q.Get("engines"), ",") {
		if e = strings.TrimSpace(e); e != "" {
			engines = append(engines, e)
		}
	}
	limit := q.Get("limit")
	var limitVal any
	if n, err := strconv.Atoi(limit); err == nil {
		limitVal = n
	}
	s.doWebsearchSearch(w, text, limitVal, engines)
}

func (s *Service) handleV1SearchFetch(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	target := strings.TrimSpace(q.Get("url"))
	if target == "" {
		websearchFail(w, "bad_request", "url 必填", 400)
		return
	}
	if u, err := url.Parse(target); err != nil || (u.Scheme != "http" && u.Scheme != "https") {
		websearchFail(w, "bad_request", "url 必须是 http(s) 地址", 400)
		return
	}
	s.doWebsearchFetch(w, target, q.Get("maxChars"), strings.TrimSpace(q.Get("renderMode")))
}
