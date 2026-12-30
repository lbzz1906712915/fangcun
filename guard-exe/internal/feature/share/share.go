package share

import (
	"crypto/rand"
	"encoding/base64"
	"fmt"
	"html"
	"mime"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const (
	shareDefaultTTL = 24
	shareMaxTTL     = 7 * 24
)

var shareTokenRe = regexp.MustCompile(`^[A-Za-z0-9_-]{10,64}$`)

type Service struct {
	aiRoot string
}

func New() *Service { return &Service{aiRoot: kernel.AIRoot()} }

type shareStore struct {
	mu sync.Mutex
}

var shares = &shareStore{}

func (s *Service) shareStatePath() string {
	return filepath.Join(kernel.StateRoot(), "share-links.json")
}

func (s *Service) shareLoad() map[string]any {
	var doc map[string]any
	_ = kernel.ReadJSON(s.shareStatePath(), &doc)
	if doc == nil {
		return map[string]any{}
	}
	items, _ := doc["items"].(map[string]any)
	if items == nil {
		return map[string]any{}
	}
	return items
}

func (s *Service) shareSave(items map[string]any) {
	_ = kernel.WriteJSONAtomic(s.shareStatePath(), map[string]any{
		"version": 1, "updatedAt": time.Now().UTC().Format("2006-01-02T15:04:05Z"), "items": items,
	}, 0o600)
}

func shareNum(v any) float64 {
	switch n := v.(type) {
	case float64:
		return n
	case int:
		return float64(n)
	case int64:
		return float64(n)
	}
	return 0
}

func shareAlive(entry map[string]any, now float64) bool {
	expires := shareNum(entry["expiresAt"])
	if expires <= now {
		return false
	}
	limit := shareNum(entry["maxDownloads"])
	hits := shareNum(entry["hits"])
	if limit > 0 && hits >= limit {
		return false
	}
	return true
}

func (s *Service) sharePrune(items map[string]any) bool {
	now := float64(time.Now().Unix())
	changed := false
	for k, v := range items {
		entry, _ := v.(map[string]any)
		if entry == nil || !shareAlive(entry, now) {
			delete(items, k)
			changed = true
		}
	}
	return changed
}

func (s *Service) sharePublicBase() string {
	host := "127.0.0.1"
	port := 8888
	var st struct {
		Tunnel struct {
			ServerAddr string `json:"serverAddr"`
			RemotePort int    `json:"remotePort"`
		} `json:"tunnel"`
	}
	if kernel.ReadJSON(filepath.Join(kernel.DefaultPaths().StateDir, "settings.json"), &st) == nil && st.Tunnel.ServerAddr != "" && st.Tunnel.RemotePort > 0 {
		host, port = st.Tunnel.ServerAddr, st.Tunnel.RemotePort
	}
	scheme := "http"
	if host != "127.0.0.1" && net.ParseIP(strings.TrimSpace(host)) == nil {
		scheme = "https"
	}
	return fmt.Sprintf("%s://%s:%d", scheme, host, port)
}

func lanIP() string {
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return ""
	}
	var out []string
	for _, a := range addrs {
		if ipnet, ok := a.(*net.IPNet); ok && !ipnet.IP.IsLoopback() {
			if ip4 := ipnet.IP.To4(); ip4 != nil && !ip4.IsLinkLocalUnicast() {
				out = append(out, ip4.String())
			}
		}
	}
	if len(out) == 0 {
		return ""
	}
	sort.Strings(out)
	return out[0]
}

func shareSizeText(n int64) string {
	if n < 1024 {
		return fmt.Sprintf("%d B", n)
	}
	units := []string{"KB", "MB", "GB", "TB"}
	v := float64(n)
	for _, u := range units {
		v /= 1024
		if v < 1024 {
			if v < 10 {
				return fmt.Sprintf("%.1f %s", v, u)
			}
			return fmt.Sprintf("%.0f %s", v, u)
		}
	}
	return fmt.Sprintf("%.0f PB", v)
}

func (s *Service) shareDescribe(entry map[string]any) map[string]any {
	out := map[string]any{}
	for k, v := range entry {
		out[k] = v
	}
	token, _ := entry["token"].(string)
	now := float64(time.Now().Unix())
	expires := shareNum(entry["expiresAt"])
	created := shareNum(entry["createdAt"])
	out["url"] = s.sharePublicBase() + "/s/" + token
	if ip := lanIP(); ip != "" {
		out["lanUrl"] = "http://" + ip + ":8888/s/" + token
	} else {
		out["lanUrl"] = nil
	}
	out["createdAtIso"] = time.Unix(int64(created), 0).UTC().Format("2006-01-02T15:04:05Z")
	out["expiresAtIso"] = time.Unix(int64(expires), 0).UTC().Format("2006-01-02T15:04:05Z")
	if expires > now {
		out["remainingHours"] = float64(int64((expires-now)/36+0.5)) / 100
	} else {
		out["remainingHours"] = 0
	}
	out["expired"] = !shareAlive(entry, now)
	delete(out, "expiresAt")
	delete(out, "createdAt")
	return out
}

func expandPath(aiRoot, raw string) string {
	t := strings.TrimSpace(raw)
	if t == "" {
		return ""
	}
	if t == "~" || strings.HasPrefix(t, "~/") {
		home, _ := os.UserHomeDir()
		t = filepath.Join(home, strings.TrimPrefix(t, "~"))
	}
	if !filepath.IsAbs(t) {
		t = filepath.Join(aiRoot, t)
	}
	if abs, err := filepath.Abs(t); err == nil {
		return abs
	}
	return filepath.Clean(t)
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/share", "临时分享链接清单", s.handleShareList)
	g.POST("/api/v1/share/create", "创建临时分享链接", s.handleShareCreate)
	g.POST("/api/v1/share/revoke", "撤销分享链接", s.handleShareRevoke)
	g.GET("/s/{token}", "打开分享链接", s.handleSharePublic)
	g.GET("/s/{token}/{rest...}", "打开分享链接子路径", s.handleSharePublic)
}

func (s *Service) handleShareList(w http.ResponseWriter, _ *http.Request) {
	shares.mu.Lock()
	items := s.shareLoad()
	if s.sharePrune(items) {
		s.shareSave(items)
	}
	rows := []map[string]any{}
	for _, v := range items {
		if entry, ok := v.(map[string]any); ok {
			rows = append(rows, s.shareDescribe(entry))
		}
	}
	shares.mu.Unlock()
	sort.SliceStable(rows, func(i, j int) bool {
		a, _ := rows[i]["createdAtIso"].(string)
		b, _ := rows[j]["createdAtIso"].(string)
		return a > b
	})
	lan := ""
	if ip := lanIP(); ip != "" {
		lan = "http://" + ip + ":8888"
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "count": len(rows), "items": rows, "publicBase": s.sharePublicBase(), "lanBase": lan,
	})
}

func (s *Service) handleShareCreate(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON，带上 path")
		return
	}
	raw, _ := body["path"].(string)
	target := expandPath(s.aiRoot, raw)
	info, err := os.Stat(target)
	if target == "" || err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "这个位置不存在")
		return
	}
	ttl := shareDefaultTTL
	if v, ok := body["ttlHours"]; ok && v != nil {
		if f, ok := v.(float64); ok {
			ttl = int(f)
		}
	}
	if ttl < 1 || ttl > shareMaxTTL {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", fmt.Sprintf("ttlHours 要在 1–%d 小时之间", shareMaxTTL))
		return
	}
	limit := 0
	if f, ok := body["maxDownloads"].(float64); ok {
		limit = int(f)
	}
	if limit < 0 {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "maxDownloads 不能是负数")
		return
	}
	label, _ := body["label"].(string)
	label = strings.TrimSpace(label)
	if len([]rune(label)) > 80 {
		label = string([]rune(label)[:80])
	}
	shares.mu.Lock()
	items := s.shareLoad()
	s.sharePrune(items)
	var token string
	for i := 0; i < 5; i++ {
		b := make([]byte, 16)
		_, _ = rand.Read(b)
		token = base64.RawURLEncoding.EncodeToString(b)
		if _, exists := items[token]; !exists {
			break
		}
	}
	now := time.Now().Unix()
	entry := map[string]any{
		"token": token, "kind": "file", "path": target, "name": filepath.Base(target),
		"label": label, "createdAt": now, "expiresAt": now + int64(ttl)*3600, "ttlHours": ttl,
		"maxDownloads": limit, "hits": 0, "bytesSent": 0, "lastHitAt": nil,
	}
	if info.IsDir() {
		entry["kind"] = "dir"
		entry["size"] = nil
		entry["sizeText"] = ""
	} else {
		entry["size"] = info.Size()
		entry["sizeText"] = shareSizeText(info.Size())
	}
	items[token] = entry
	s.shareSave(items)
	desc := s.shareDescribe(entry)
	shares.mu.Unlock()
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "share": desc})
}

func (s *Service) handleShareRevoke(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON")
		return
	}
	token, _ := body["token"].(string)
	expiredOnly, _ := body["expiredOnly"].(bool)
	shares.mu.Lock()
	items := s.shareLoad()
	removed := []string{}
	if expiredOnly || strings.TrimSpace(token) == "" {
		now := float64(time.Now().Unix())
		for k, v := range items {
			entry, _ := v.(map[string]any)
			if entry == nil || !shareAlive(entry, now) {
				delete(items, k)
				removed = append(removed, k)
			}
		}
	} else if _, ok := items[token]; ok {
		delete(items, token)
		removed = append(removed, token)
	}
	if len(removed) > 0 {
		s.shareSave(items)
	}
	shares.mu.Unlock()
	if token != "" && !expiredOnly && len(removed) == 0 {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这条链接，可能已经过期或被撤销")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "removed": removed, "count": len(removed)})
}

var sharePreviewMIME = map[string]string{
	".mp4":  "video/mp4",
	".m4v":  "video/mp4",
	".mov":  "video/quicktime",
	".webm": "video/webm",
	".mkv":  "video/x-matroska",
	".mp3":  "audio/mpeg",
	".m4a":  "audio/mp4",
	".wav":  "audio/wav",
	".ogg":  "audio/ogg",
	".png":  "image/png",
	".jpg":  "image/jpeg",
	".jpeg": "image/jpeg",
	".gif":  "image/gif",
	".webp": "image/webp",
	".pdf":  "application/pdf",
}

// 分享链接要让手机浏览器/播放器直接在线预览，不能一律按二进制附件下发。
func shareContentType(name string) string {
	ext := strings.ToLower(filepath.Ext(name))
	if ct, ok := sharePreviewMIME[ext]; ok {
		return ct
	}
	if ct := mime.TypeByExtension(ext); ct != "" {
		return ct
	}
	return "application/octet-stream"
}

func shareDisposition(contentType string) string {
	base := strings.ToLower(strings.TrimSpace(strings.Split(contentType, ";")[0]))
	if strings.HasPrefix(base, "video/") || strings.HasPrefix(base, "audio/") ||
		strings.HasPrefix(base, "image/") || base == "application/pdf" {
		return "inline"
	}
	return "attachment"
}

func (s *Service) handleSharePublic(w http.ResponseWriter, r *http.Request) {
	token := gateway.Param(r, "token")
	if !shareTokenRe.MatchString(token) {
		http.NotFound(w, r)
		return
	}
	shares.mu.Lock()
	items := s.shareLoad()
	entry, ok := items[token].(map[string]any)
	if !ok || !shareAlive(entry, float64(time.Now().Unix())) {
		delete(items, token)
		if ok {
			s.shareSave(items)
		}
		shares.mu.Unlock()
		http.NotFound(w, r)
		return
	}
	copyEntry := map[string]any{}
	for k, v := range entry {
		copyEntry[k] = v
	}
	shares.mu.Unlock()
	root, _ := entry["path"].(string)
	sub := gateway.Param(r, "rest")
	target := root
	if sub != "" {
		clean := filepath.Clean(filepath.FromSlash(sub))
		if strings.HasPrefix(clean, "..") {
			http.NotFound(w, r)
			return
		}
		target = filepath.Join(root, clean)
		absRoot, _ := filepath.Abs(root)
		absTarget, _ := filepath.Abs(target)
		if absTarget != absRoot && !strings.HasPrefix(absTarget, absRoot+string(filepath.Separator)) {
			http.NotFound(w, r)
			return
		}
	}
	info, err := os.Stat(target)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	if info.IsDir() {
		entries, _ := os.ReadDir(target)
		var rows strings.Builder
		if sub != "" {
			parent := filepath.ToSlash(filepath.Dir(filepath.Clean(sub)))
			if parent == "." {
				parent = ""
			}
			rows.WriteString(fmt.Sprintf(`<a class="row" href="/s/%s/%s"><span>⬆︎ 返回上一级</span></a>`, html.EscapeString(token), html.EscapeString(parent)))
		}
		for _, e := range entries {
			rel := e.Name()
			if sub != "" {
				rel = strings.TrimSuffix(sub, "/") + "/" + e.Name()
			}
			suffix := ""
			if e.IsDir() {
				suffix = "/"
			}
			rows.WriteString(fmt.Sprintf(`<a class="row" href="/s/%s/%s"><span>%s%s</span></a>`, html.EscapeString(token), html.EscapeString(filepath.ToSlash(rel)), html.EscapeString(e.Name()), suffix))
		}
		if rows.Len() == 0 {
			rows.WriteString("<div>这个目录是空的</div>")
		}
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		fmt.Fprintf(w, `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>%s</title><style>body{font:16px/1.6 -apple-system,sans-serif;padding:20px}.row{display:block;padding:8px 0;text-decoration:none;border-bottom:1px solid #ddd}</style></head><body><h1>%s</h1>%s</body></html>`,
			html.EscapeString(fmt.Sprint(entry["name"])), html.EscapeString(fmt.Sprint(entry["name"])), rows.String())
		shares.mu.Lock()
		if e, ok := s.shareLoad()[token].(map[string]any); ok {
			hits := shareNum(e["hits"])
			e["hits"] = hits + 1
			e["lastHitAt"] = time.Now().Format("2006-01-02T15:04:05")
			it := s.shareLoad()
			it[token] = e
			s.shareSave(it)
		}
		shares.mu.Unlock()
		return
	}
	f, err := os.Open(target)
	if err != nil {
		http.NotFound(w, r)
		return
	}
	defer f.Close()
	name := filepath.Base(target)
	ctype := shareContentType(name)
	w.Header().Set("Content-Type", ctype)
	w.Header().Set("Content-Disposition", fmt.Sprintf(`%s; filename="%s"; filename*=UTF-8''%s`,
		shareDisposition(ctype), strings.ReplaceAll(name, `"`, ""), url.PathEscape(name)))
	http.ServeContent(w, r, filepath.Base(target), info.ModTime(), f)
	shares.mu.Lock()
	items = s.shareLoad()
	if e, ok := items[token].(map[string]any); ok {
		hits := shareNum(e["hits"])
		bytes := shareNum(e["bytesSent"])
		e["hits"] = hits + 1
		e["bytesSent"] = bytes + float64(info.Size())
		e["lastHitAt"] = time.Now().Format("2006-01-02T15:04:05")
		items[token] = e
		s.shareSave(items)
	}
	shares.mu.Unlock()
}
