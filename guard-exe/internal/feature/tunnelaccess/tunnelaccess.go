package tunnelaccess

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
)

var alwaysOn = map[string]bool{
	"GET /api/v1/discovery":     true,
	"GET /api/v1/api-docs":      true,
	"GET /api/v1/api-docs/md":   true,
	"POST /api/v1/tunnel/route": true,
}

var defaultOn = map[string]bool{
	"GET /api/v1/discovery": true, "GET /api/v1/snapshot": true, "GET /api/v1/tools": true,
	"GET /api/v1/api-docs": true, "GET /api/v1/api-docs/md": true, "GET /api/v1/memory": true,
	"GET /api/v1/units": true, "GET /api/v1/units/{id}": true,
	"POST /api/v1/units/{id}/actions/{action}": true, "GET /api/v1/asset-graph": true,
	"GET /api/v1/mac/processes": true, "POST /api/v1/mac/processes/close": true,
	"GET /api/v1/mac/volume": true, "POST /api/v1/mac/volume": true,
	"GET /api/v1/logs": true, "GET /api/v1/logs/detail": true, "GET /api/v1/logs/stream": true,
	"GET /api/v1/files": true, "GET /api/v1/files/content": true, "GET /api/v1/files/preview": true,
	"GET /api/v1/files/raw": true, "GET /api/v1/files/zip-list": true, "GET /api/v1/files/zip-entry": true,
	"POST /api/v1/files/upload": true, "POST /api/v1/files/rename": true, "POST /api/v1/files/delete": true,
	"POST /api/v1/files/write": true, "POST /api/v1/files/compress": true,
	"GET /api/v1/rules": true, "POST /api/v1/rules/edit": true, "POST /api/v1/rules/delete": true,
	"GET /api/v1/skills": true, "GET /api/v1/skills/{name}": true,
	"GET /api/v1/settings": true, "POST /api/v1/settings": true, "GET /api/v1/models": true,
	"GET /api/v1/bridge/sessions": true, "GET /api/v1/bridge/session": true,
	"POST /api/v1/bridge/session/delete": true, "POST /api/v1/bridge/session/fork": true,
	"POST /api/v1/bridge/session/lock": true, "POST /api/v1/bridge/session/archive": true, "POST /api/v1/bridge/prompt": true,
	"POST /api/v1/bridge/abort": true, "POST /api/v1/bridge/revert": true,
	"POST /api/v1/bridge/compact": true, "GET /api/v1/bridge/model": true,
	"POST /api/v1/bridge/model": true, "GET /api/v1/bridge/inbox": true,
	"POST /api/v1/bridge/inbox/remove": true,
	"GET /api/v1/chat/events":          true, "GET /api/v1/chat/snapshot": true,
	"GET /api/v1/notifications": true, "GET /api/v1/notifications/events": true,
	"POST /api/v1/bridge/question/reply": true, "POST /api/v1/bridge/question/reject": true,
	"POST /api/v1/bridge/permission/reply": true,
	"GET /api/v1/browser/bookmarks":        true, "POST /api/v1/browser/bookmarks/save": true,
	"POST /api/v1/browser/bookmarks/delete": true, "POST /api/v1/browser/download": true,
	"GET /api/v1/tunnel/overview": true, "POST /api/v1/tunnel/checkin": true,
	"POST /api/v1/tunnel/route": true, "GET /api/v1/h5/tools": true, "GET /api/v1/h5/pull": true,
	"GET /api/v1/model3d/jobs": true, "POST /api/v1/model3d/jobs": true,
	"GET /api/v1/model3d/jobs/{id}": true, "POST /api/v1/model3d/jobs/{id}/scale": true,
	"DELETE /api/v1/model3d/jobs/{id}": true, "GET /api/v1/model3d/jobs/{id}/file/{name}": true,
	"GET /api/v1/model3d/jobs/{id}/result": true, "GET /api/v1/model3d/result/latest": true,
}

type Store struct {
	mu   sync.Mutex
	path string
}

func New() *Store {
	home, _ := os.UserHomeDir()
	aiRoot := strings.TrimSpace(os.Getenv("FANGCUN_AI_ROOT"))
	if aiRoot == "" {
		aiRoot = strings.TrimSpace(os.Getenv("GUARD_AI_ROOT"))
	}
	if aiRoot == "" {
		aiRoot = filepath.Join(home, "Project")
	}
	p := strings.TrimSpace(os.Getenv("GUARD_TUNNEL_ACCESS_FILE"))
	if p == "" {
		p = filepath.Join(aiRoot, "assets", "state", "tunnel-routes.json")
	}
	return &Store{path: p}
}

func (s *Store) load() map[string]bool {
	raw, err := os.ReadFile(s.path)
	if err != nil {
		out := map[string]bool{}
		for k := range defaultOn {
			out[k] = true
		}
		return out
	}
	var doc struct {
		Allowed []string `json:"allowed"`
	}
	if json.Unmarshal(raw, &doc) != nil {
		out := map[string]bool{}
		for k := range defaultOn {
			out[k] = true
		}
		return out
	}
	out := map[string]bool{}
	for _, k := range doc.Allowed {
		out[strings.TrimSpace(k)] = true
	}
	return out
}

var patMu sync.Mutex
var pats = map[string]*regexp.Regexp{}

func matchTemplate(tpl, path string) bool {
	patMu.Lock()
	re := pats[tpl]
	if re == nil {
		parts := regexp.MustCompile(`\{[^/]+\}`).Split(tpl, -1)
		for i, part := range parts {
			parts[i] = regexp.QuoteMeta(part)
		}
		re = regexp.MustCompile("^" + strings.Join(parts, "[^/]+") + "$")
		pats[tpl] = re
	}
	patMu.Unlock()
	return re.MatchString(path)
}

func (s *Store) Allowed(method, path string) bool {
	method = strings.ToUpper(method)
	key := method + " " + path
	if alwaysOn[key] {
		return true
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for item, on := range s.load() {
		if !on {
			continue
		}
		m, p, ok := strings.Cut(item, " ")
		if !ok || strings.ToUpper(m) != method {
			continue
		}
		if matchTemplate(p, path) {
			return true
		}
	}
	return false
}

func Locked(method, path string) bool {
	return alwaysOn[strings.ToUpper(method)+" "+path]
}

func (s *Store) StateOf(method, path string) (bool, bool) {
	return s.Allowed(method, path), Locked(method, path)
}

func (s *Store) Set(method, path string, flag bool) error {
	method = strings.ToUpper(strings.TrimSpace(method))
	path = strings.TrimSpace(path)
	key := method + " " + path
	s.mu.Lock()
	defer s.mu.Unlock()
	values := s.load()
	if flag {
		values[key] = true
	} else {
		delete(values, key)
	}
	list := make([]string, 0, len(values))
	for k, v := range values {
		if v {
			list = append(list, k)
		}
	}
	sort.Strings(list)
	doc := map[string]any{"allowed": list, "updated": time.Now().Format("2006-01-02T15:04:05")}
	return writeJSONAtomic(s.path, doc, 0o644)
}

func writeJSONAtomic(path string, v any, perm os.FileMode) error {
	raw, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return err
	}
	raw = append(raw, '\n')
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, raw, perm); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

func (s *Store) Register(g *gateway.Gateway) {
	g.POST("/api/v1/tunnel/route", "逐接口隧道开关", s.handleSet)
}

func (s *Store) handleSet(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, 400, "bad-request", "要 {method, path, allowed:true|false}")
		return
	}
	method, _ := body["method"].(string)
	path, _ := body["path"].(string)
	flag, ok := body["allowed"].(bool)
	method = strings.ToUpper(strings.TrimSpace(method))
	path = strings.TrimSpace(path)
	if method == "" || path == "" || !ok {
		gateway.Fail(w, 400, "bad-request", "要 {method, path, allowed:true|false}")
		return
	}
	if Locked(method, path) {
		gateway.Fail(w, 400, "bad-request", method+" "+path+" 是连接/自述入口，固定开着，不能关")
		return
	}
	if err := s.Set(method, path, flag); err != nil {
		gateway.Fail(w, 500, "save-failed", err.Error())
		return
	}
	tunnel, locked := s.StateOf(method, path)
	gateway.OK(w, map[string]any{"key": method + " " + path, "tunnel": tunnel, "tunnelLocked": locked})
}
