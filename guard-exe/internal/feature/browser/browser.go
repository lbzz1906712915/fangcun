package browser

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/db"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

const (
	bookmarkMax = 2000
	downloadMax = 500
	urlMax      = 4000
	titleMax    = 200
)

type Service struct {
	mu       sync.Mutex
	root     string
	db       *db.Service
	imported bool
}

func New() *Service {
	s := &Service{root: kernel.AIRoot(), db: db.New(nil)}
	kernel.MigrateLegacyStateFiles(
		s.stateDir(),
		filepath.Join(s.root, "assets", "state"),
		"browser-downloads.json",
	)
	return s
}

func (s *Service) stateDir() string {
	return kernel.StateRoot()
}

func (s *Service) bookmarksFile() string {
	return filepath.Join(s.stateDir(), "browser-bookmarks.json")
}

func (s *Service) legacyBookmarksFile() string {
	return filepath.Join(s.root, "assets", "state", "browser-bookmarks.json")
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

type bookmarkRow struct {
	ID        string
	URL       string
	Title     string
	Order     float64
	CreatedAt time.Time
	UpdatedAt time.Time
}

func (b bookmarkRow) wire() map[string]any {
	return map[string]any{
		"id": b.ID, "url": b.URL, "title": b.Title, "order": b.Order,
		"createdAt": b.CreatedAt.Format("2006-01-02T15:04:05"),
		"updatedAt": b.UpdatedAt.Format("2006-01-02T15:04:05"),
	}
}

func parseLegacyTime(v any) time.Time {
	raw, _ := v.(string)
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return time.Time{}
	}
	for _, layout := range []string{"2006-01-02T15:04:05", time.RFC3339} {
		if t, err := time.ParseInLocation(layout, raw, time.Local); err == nil {
			return t
		}
	}
	return time.Time{}
}

func (s *Service) bookmarksPool(ctx context.Context) (*pgxpool.Pool, error) {
	pool, err := s.db.Pool(ctx)
	if err != nil {
		return nil, err
	}
	if err := s.ensureBookmarksImported(ctx, pool); err != nil {
		return nil, err
	}
	return pool, nil
}

// ensureBookmarksImported 把旧 JSON 书签搬进库一次，登记在 core.bootstraps。
func (s *Service) ensureBookmarksImported(ctx context.Context, pool *pgxpool.Pool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.imported {
		return nil
	}
	var done bool
	if err := pool.QueryRow(ctx, "select exists(select 1 from core.bootstraps where name='browser-bookmarks-import')").Scan(&done); err != nil {
		return err
	}
	if done {
		s.imported = true
		return nil
	}
	paths := []string{s.bookmarksFile(), s.legacyBookmarksFile()}
	var raw []byte
	for _, p := range paths {
		if b, err := os.ReadFile(p); err == nil && len(strings.TrimSpace(string(b))) > 0 {
			raw = b
			break
		}
	}
	if len(raw) > 0 {
		var doc struct {
			Items []map[string]any `json:"items"`
		}
		_ = json.Unmarshal(raw, &doc)
		tx, err := pool.Begin(ctx)
		if err != nil {
			return err
		}
		now := time.Now()
		for _, it := range doc.Items {
			u, _ := it["url"].(string)
			if strings.TrimSpace(u) == "" {
				continue
			}
			id, _ := it["id"].(string)
			if strings.TrimSpace(id) == "" {
				id = randomID()
			}
			title, _ := it["title"].(string)
			order, _ := it["order"].(float64)
			createdAt := parseLegacyTime(it["createdAt"])
			if createdAt.IsZero() {
				createdAt = now
			}
			updatedAt := parseLegacyTime(it["updatedAt"])
			if updatedAt.IsZero() {
				updatedAt = createdAt
			}
			if _, err := tx.Exec(ctx, `insert into browser.bookmarks(id, url, title, sort_order, created_at, updated_at)
values ($1,$2,$3,$4,$5,$6) on conflict (id) do nothing`, id, u, title, order, createdAt, updatedAt); err != nil {
				_ = tx.Rollback(ctx)
				return err
			}
		}
		if _, err := tx.Exec(ctx, "insert into core.bootstraps(name) values ('browser-bookmarks-import') on conflict do nothing"); err != nil {
			_ = tx.Rollback(ctx)
			return err
		}
		if err := tx.Commit(ctx); err != nil {
			return err
		}
		for _, p := range paths {
			_ = os.Remove(p)
		}
	} else if _, err := pool.Exec(ctx, "insert into core.bootstraps(name) values ('browser-bookmarks-import') on conflict do nothing"); err != nil {
		return err
	}
	s.imported = true
	return nil
}

func (s *Service) handleBookmarks(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	pool, err := s.bookmarksPool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "bookmark-db-unavailable", "书签数据库暂不可用")
		return
	}
	rows, err := pool.Query(ctx, `select id, url, title, sort_order, created_at, updated_at
from browser.bookmarks order by sort_order, created_at, id`)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-read-failed", "书签读取失败")
		return
	}
	defer rows.Close()
	items := make([]map[string]any, 0)
	var updated time.Time
	for rows.Next() {
		var b bookmarkRow
		if err := rows.Scan(&b.ID, &b.URL, &b.Title, &b.Order, &b.CreatedAt, &b.UpdatedAt); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "bookmark-read-failed", "书签读取失败")
			return
		}
		if b.UpdatedAt.After(updated) {
			updated = b.UpdatedAt
		}
		items = append(items, b.wire())
	}
	if err := rows.Err(); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-read-failed", "书签读取失败")
		return
	}
	if updated.IsZero() {
		updated = time.Now()
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "updatedAt": updated.Format("2006-01-02T15:04:05"), "items": items,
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
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	pool, err := s.bookmarksPool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "bookmark-db-unavailable", "书签数据库暂不可用")
		return
	}
	if id != "" {
		var row bookmarkRow
		err := pool.QueryRow(ctx, `update browser.bookmarks set url=$2, title=$3, updated_at=now()
where id=$1 returning id, url, title, sort_order, created_at, updated_at`, id, u, title).
			Scan(&row.ID, &row.URL, &row.Title, &row.Order, &row.CreatedAt, &row.UpdatedAt)
		if err == pgx.ErrNoRows {
			gateway.Fail(w, http.StatusNotFound, "bookmark-not-found", "没有这条书签，可能已被别的设备删掉")
			return
		}
		if err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
			return
		}
		gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "item": row.wire()})
		return
	}
	tx, err := pool.Begin(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	defer func() { _ = tx.Rollback(ctx) }()
	if _, err := tx.Exec(ctx, "select pg_advisory_xact_lock(hashtext('browser.bookmarks'))"); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	var count int
	if err := tx.QueryRow(ctx, "select count(*) from browser.bookmarks").Scan(&count); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	if count >= bookmarkMax {
		gateway.Fail(w, http.StatusBadRequest, "bookmark-limit", "书签已达上限")
		return
	}
	var order float64
	if err := tx.QueryRow(ctx, "select coalesce(max(sort_order), 0) + 10 from browser.bookmarks").Scan(&order); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	var row bookmarkRow
	if err := tx.QueryRow(ctx, `insert into browser.bookmarks(id, url, title, sort_order)
values ($1,$2,$3,$4) returning id, url, title, sort_order, created_at, updated_at`, randomID(), u, title, order).
		Scan(&row.ID, &row.URL, &row.Title, &row.Order, &row.CreatedAt, &row.UpdatedAt); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	if err := tx.Commit(ctx); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "item": row.wire()})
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
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	pool, err := s.bookmarksPool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "bookmark-db-unavailable", "书签数据库暂不可用")
		return
	}
	tag, err := pool.Exec(ctx, "delete from browser.bookmarks where id=$1", id)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "bookmark-write-failed", "书签写入失败")
		return
	}
	if tag.RowsAffected() == 0 {
		gateway.Fail(w, http.StatusNotFound, "bookmark-not-found", "没有这条书签，可能已被别的设备删掉")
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
