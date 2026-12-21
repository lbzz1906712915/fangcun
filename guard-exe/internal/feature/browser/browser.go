package browser

import (
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const (
	bookmarkMax = 2000
	downloadMax = 500
	urlMax      = 4000
	titleMax    = 200
)

type Service struct {
	mu   sync.Mutex
	root string
}

func aiRoot() string {
	for _, k := range []string{"FANGCUN_AI_ROOT", "GUARD_AI_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Project")
}

func New() *Service { return &Service{root: aiRoot()} }

func (s *Service) stateDir() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_STATE_DIR")); v != "" {
		return v
	}
	return filepath.Join(s.root, "assets", "state")
}

func (s *Service) bookmarksFile() string {
	return filepath.Join(s.stateDir(), "browser-bookmarks.json")
}

func (s *Service) downloadsFile() string {
	return filepath.Join(s.stateDir(), "browser-downloads.json")
}

func (s *Service) tmpDir() string {
	for _, k := range []string{"GUARD_TMP_DIR", "FANGCUN_TMP_DIR"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return filepath.Join(s.root, ".tmp")
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/browser/bookmarks", "内置浏览器书签清单", s.handleBookmarks)
	g.POST("/api/v1/browser/bookmarks/save", "新增或修改一条书签", s.handleBookmarkSave)
	g.POST("/api/v1/browser/bookmarks/delete", "删一条书签", s.handleBookmarkDelete)
	g.GET("/api/v1/browser/downloads", "下载台账", s.handleDownloads)
	g.POST("/api/v1/browser/downloads/delete", "删一条下载记录", s.handleDownloadDelete)
}

func nowISO() string { return time.Now().Format("2006-01-02T15:04:05") }

func randomID() string {
	const chars = "0123456789abcdef"
	b := make([]byte, 12)
	t := time.Now().UnixNano()
	for i := range b {
		b[i] = chars[(t>>uint(i*3))&0xf]
	}
	return string(b)
}

func (s *Service) readBookmarks() map[string]any {
	var doc map[string]any
	_ = kernel.ReadJSON(s.bookmarksFile(), &doc)
	if doc == nil {
		doc = map[string]any{"version": 1, "items": []any{}, "updatedAt": nowISO()}
	}
	raw, _ := doc["items"].([]any)
	items := make([]any, 0, len(raw))
	for _, it := range raw {
		if m, ok := it.(map[string]any); ok {
			if u, _ := m["url"].(string); u != "" {
				items = append(items, m)
			}
		}
	}
	doc["items"] = items
	return doc
}

func (s *Service) writeBookmarks(doc map[string]any) error {
	return kernel.WriteJSONAtomic(s.bookmarksFile(), doc, 0o600)
}

func (s *Service) handleBookmarks(w http.ResponseWriter, _ *http.Request) {
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := s.readBookmarks()
	items := doc["items"].([]any)
	sort.SliceStable(items, func(i, j int) bool {
		a, _ := items[i].(map[string]any)
		b, _ := items[j].(map[string]any)
		ao, _ := a["order"].(float64)
		bo, _ := b["order"].(float64)
		if ao != bo {
			return ao < bo
		}
		ac, _ := a["createdAt"].(string)
		bc, _ := b["createdAt"].(string)
		return ac < bc
	})
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "updatedAt": doc["updatedAt"], "items": items,
	})
}

func cleanURL(raw string) (string, string, bool) {
	raw = strings.TrimSpace(raw)
	if raw == "" || len(raw) > urlMax {
		return "", "url 必填或超长", false
	}
	u, err := url.Parse(raw)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Hostname() == "" {
		return "", "只收 http/https 地址", false
	}
	return raw, "", true
}

func (s *Service) handleBookmarkSave(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON")
		return
	}
	rawURL, _ := body["url"].(string)
	u, msg, ok := cleanURL(rawURL)
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", msg)
		return
	}
	title, _ := body["title"].(string)
	title = strings.TrimSpace(title)
	if len([]rune(title)) > titleMax {
		title = string([]rune(title)[:titleMax])
	}
	if title == "" {
		if parsed, err := url.Parse(u); err == nil {
			title = parsed.Hostname()
		}
	}
	id, _ := body["id"].(string)
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := s.readBookmarks()
	items := doc["items"].([]any)
	now := nowISO()
	if id != "" {
		for _, it := range items {
			m := it.(map[string]any)
			if m["id"] == id {
				m["url"] = u
				m["title"] = title
				m["updatedAt"] = now
				doc["updatedAt"] = now
				if err := s.writeBookmarks(doc); err != nil {
					gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
					return
				}
				gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "item": m})
				return
			}
		}
		gateway.Fail(w, http.StatusNotFound, "bookmark-not-found", "没有这条书签，可能已被别的设备删掉")
		return
	}
	if len(items) >= bookmarkMax {
		gateway.Fail(w, http.StatusBadRequest, "bookmark-limit", "书签已达上限")
		return
	}
	order := 10.0
	if len(items) > 0 {
		if last, ok := items[len(items)-1].(map[string]any); ok {
			if lo, ok := last["order"].(float64); ok {
				order = lo + 10
			}
		}
	}
	item := map[string]any{
		"id": randomID(), "url": u, "title": title, "order": order, "createdAt": now, "updatedAt": now,
	}
	doc["items"] = append(items, item)
	doc["updatedAt"] = now
	if err := s.writeBookmarks(doc); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "item": item})
}

func (s *Service) handleBookmarkDelete(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON")
		return
	}
	id, _ := body["id"].(string)
	if id == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "id 必填")
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := s.readBookmarks()
	items := doc["items"].([]any)
	kept := make([]any, 0, len(items))
	for _, it := range items {
		m := it.(map[string]any)
		if m["id"] != id {
			kept = append(kept, m)
		}
	}
	if len(kept) == len(items) {
		gateway.Fail(w, http.StatusNotFound, "bookmark-not-found", "没有这条书签，可能已被别的设备删掉")
		return
	}
	doc["items"] = kept
	doc["updatedAt"] = nowISO()
	if err := s.writeBookmarks(doc); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "removed": true})
}

func (s *Service) readDownloads() map[string]any {
	var doc map[string]any
	_ = kernel.ReadJSON(s.downloadsFile(), &doc)
	if doc == nil {
		doc = map[string]any{"version": 1, "items": []any{}, "updatedAt": nowISO()}
	}
	if _, ok := doc["items"].([]any); !ok {
		doc["items"] = []any{}
	}
	return doc
}

// RecordDownload 由 /api/v1/browser/download 成功后调用，追加下载台账。
func RecordDownload(rawURL, target string, written int64) {
	s := New()
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := s.readDownloads()
	items, _ := doc["items"].([]any)
	now := nowISO()
	item := map[string]any{
		"id": randomID(), "url": rawURL, "name": filepath.Base(target), "path": target,
		"bytes": written, "createdAt": now,
	}
	items = append([]any{item}, items...)
	if len(items) > downloadMax {
		items = items[:downloadMax]
	}
	doc["items"] = items
	doc["updatedAt"] = now
	_ = kernel.WriteJSONAtomic(s.downloadsFile(), doc, 0o600)
}

func (s *Service) handleDownloads(w http.ResponseWriter, _ *http.Request) {
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := s.readDownloads()
	raw, _ := doc["items"].([]any)
	items := make([]map[string]any, 0, len(raw))
	for _, it := range raw {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		p, _ := m["path"].(string)
		if p == "" {
			continue
		}
		cp := map[string]any{}
		for k, v := range m {
			cp[k] = v
		}
		_, err := os.Stat(p)
		cp["missing"] = err != nil
		items = append(items, cp)
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "updatedAt": doc["updatedAt"], "expiresDays": 1, "items": items,
	})
}

func (s *Service) handleDownloadDelete(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON")
		return
	}
	id, _ := body["id"].(string)
	if id == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "id 必填")
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	doc := s.readDownloads()
	items := doc["items"].([]any)
	var hit map[string]any
	kept := make([]any, 0, len(items))
	for _, it := range items {
		m, _ := it.(map[string]any)
		if m != nil && m["id"] == id {
			hit = m
			continue
		}
		kept = append(kept, it)
	}
	if hit == nil {
		gateway.Fail(w, http.StatusNotFound, "download-not-found", "没有这条下载记录，可能已被别的设备删掉")
		return
	}
	doc["items"] = kept
	doc["updatedAt"] = nowISO()
	_ = kernel.WriteJSONAtomic(s.downloadsFile(), doc, 0o600)
	result := map[string]any{"ok": true, "removed": true}
	if p, _ := hit["path"].(string); p != "" {
		tmp := filepath.Clean(s.tmpDir())
		if strings.HasPrefix(filepath.Clean(p), tmp+string(filepath.Separator)) {
			if info, err := os.Stat(p); err == nil && !info.IsDir() {
				home, _ := os.UserHomeDir()
				_ = os.MkdirAll(filepath.Join(home, ".Trash"), 0o755)
				dst := filepath.Join(home, ".Trash", filepath.Base(p)+"."+time.Now().Format("20060102150405"))
				if err := os.Rename(p, dst); err == nil {
					result["file"] = map[string]any{"ok": true, "trashed": dst}
				} else if err := os.Remove(p); err == nil {
					result["file"] = map[string]any{"ok": true}
				}
			}
		}
	}
	gateway.WriteJSON(w, http.StatusOK, result)
}
