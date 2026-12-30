// Package archive 提供 OpenCode 会话读取、提炼台账与清理；Go 实现，不依赖旧 Python Core。
package archive

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/db"
	"fangcun-guard/internal/feature/sessiondigest"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"

	"github.com/jackc/pgx/v5/pgxpool"
)

type Service struct {
	aiRoot   string
	db       *db.Service
	mu       sync.Mutex
	imported bool
}

func New(database *db.Service) *Service { return &Service{aiRoot: kernel.AIRoot(), db: database} }

// legacyLedgerPath 是旧台账文件的位置：只在首次导入时读一次，导入成功后删除。
func (s *Service) legacyLedgerPath() string {
	if v := strings.TrimSpace(os.Getenv("GUARD_ARCHIVE_LEDGER")); v != "" {
		return v
	}
	if v := strings.TrimSpace(os.Getenv("FANGCUN_ARCHIVE_LEDGER")); v != "" {
		return v
	}
	return filepath.Join(s.aiRoot, ".tmp", "archive-ledger.json")
}

func (s *Service) dbPath() string {
	for _, k := range []string{"FANGCUN_OPENCODE_DB_FILE", "GUARD_OPENCODE_DB_FILE"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return filepath.Join(kernel.DefaultPaths().DataDir, "xdg", "data", "opencode", "opencode.db")
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/v1/archive/ledger", "提炼台账（sessionId→处理时间）", s.handleLedgerGet)
	g.POST("/v1/archive/ledger", "写/删提炼台账条目", s.handleLedgerPost)
	g.GET("/v1/archive/imports", "子机归档会话转存清单", s.handleImportList)
	g.POST("/v1/archive/import", "导入子机归档会话摘要", s.handleImportPost)
	g.POST("/v1/archive/import/remove", "删除导入的子机归档会话", s.handleImportRemove)
	g.GET("/v1/opencode/sessions", "列 OpenCode 全部会话（v1/v2 双布局）", s.handleSessions)
	g.GET("/v1/opencode/session/digest", "读 OpenCode 单会话干净正文", s.handleDigest)
}

func envelope(r *http.Request, operation string, payload any) map[string]any {
	env := map[string]any{
		"schemaVersion": "1.1", "ok": true,
		"requestId": func() string {
			if v := strings.TrimSpace(r.Header.Get("X-Request-Id")); v != "" {
				return v
			}
			return fmt.Sprintf("guard-%d", time.Now().UnixMilli())
		}(),
		"operation": operation, "service": "guard",
		"fetchedAt": time.Now().UTC().Format("2006-01-02T15:04:05.000Z"),
		"data":      payload, "warnings": []any{}, "error": nil,
	}
	reserved := map[string]bool{"schemaVersion": true, "ok": true, "requestId": true, "operation": true,
		"service": true, "fetchedAt": true, "data": true, "warnings": true, "error": true}
	if m, ok := payload.(map[string]any); ok {
		for k, v := range m {
			if !reserved[k] {
				env[k] = v
			}
		}
	}
	return env
}

func writeToolFail(w http.ResponseWriter, status int, code, msg string) {
	gateway.WriteJSON(w, status, map[string]any{"ok": false, "error": map[string]any{"code": code, "message": msg, "retryable": false}})
}

// ---- ledger ----

const ledgerAtLayout = "2006-01-02T15:04:05Z"

var sessionIDRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]{7,120}$`)

func canonicalLedgerKey(v string) string {
	k := strings.TrimSpace(v)
	if k == "" {
		return ""
	}
	var tail string
	if strings.HasPrefix(k, "opencode-") {
		tail = k[len("opencode-"):]
	} else if strings.HasPrefix(k, "ses_") || strings.HasPrefix(k, "ses-") {
		tail = k
	} else {
		return k
	}
	if strings.HasPrefix(tail, "ses_") {
		tail = "ses-" + tail[len("ses_"):]
	}
	return "opencode-" + tail
}

func (s *Service) ledgerPool(ctx context.Context) (*pgxpool.Pool, error) {
	pool, err := s.db.Pool(ctx)
	if err != nil {
		return nil, err
	}
	if err := s.ensureImported(ctx, pool); err != nil {
		return nil, err
	}
	return pool, nil
}

// ensureImported 把旧台账文件搬进库，只做一次，登记在 core.bootstraps。
func (s *Service) ensureImported(ctx context.Context, pool *pgxpool.Pool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.imported {
		return nil
	}
	var done bool
	if err := pool.QueryRow(ctx, "select exists(select 1 from core.bootstraps where name='ledger-import')").Scan(&done); err != nil {
		return err
	}
	if done {
		s.imported = true
		return nil
	}
	if err := importLegacyLedger(ctx, pool, s.legacyLedgerPath()); err != nil {
		return err
	}
	if _, err := pool.Exec(ctx, "insert into core.bootstraps(name) values ('ledger-import') on conflict do nothing"); err != nil {
		return err
	}
	s.imported = true
	return nil
}

func importLegacyLedger(ctx context.Context, pool *pgxpool.Pool, path string) error {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil
	}
	var doc struct {
		Entries map[string]struct {
			At string `json:"at"`
		} `json:"entries"`
	}
	if json.Unmarshal(raw, &doc) != nil {
		return nil
	}
	latest := map[string]time.Time{}
	for sid, e := range doc.Entries {
		at, err := time.Parse(time.RFC3339, e.At)
		if err != nil {
			continue
		}
		key := canonicalLedgerKey(sid)
		if old, ok := latest[key]; !ok || at.After(old) {
			latest[key] = at
		}
	}
	tx, err := pool.Begin(ctx)
	if err != nil {
		return err
	}
	for key, at := range latest {
		if _, err := tx.Exec(ctx, "insert into ledger.entries(session_id, processed_at) values ($1,$2) on conflict (session_id) do nothing", key, at.UTC()); err != nil {
			_ = tx.Rollback(ctx)
			return err
		}
	}
	if err := tx.Commit(ctx); err != nil {
		return err
	}
	// 旧文件搬完就删：留着只会被当成另一份真相源
	return os.Remove(path)
}

func ledgerCount(ctx context.Context, pool *pgxpool.Pool) (int, error) {
	var n int
	err := pool.QueryRow(ctx, "select count(*) from ledger.entries").Scan(&n)
	return n, err
}

func (s *Service) LedgerGet() (map[string]any, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.ledgerPool(ctx)
	if err != nil {
		return nil, err
	}
	rows, err := pool.Query(ctx, "select session_id, processed_at from ledger.entries")
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	entries := map[string]any{}
	for rows.Next() {
		var sid string
		var at time.Time
		if err := rows.Scan(&sid, &at); err != nil {
			return nil, err
		}
		entries[sid] = map[string]any{"at": at.UTC().Format(ledgerAtLayout)}
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	return map[string]any{"count": len(entries), "entries": entries}, nil
}

func (s *Service) LedgerAdd(id string) (map[string]any, error) {
	id = strings.TrimSpace(id)
	if !sessionIDRe.MatchString(id) {
		return nil, errors.New("sessionId 格式非法")
	}
	key := canonicalLedgerKey(id)
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.ledgerPool(ctx)
	if err != nil {
		return nil, err
	}
	at := time.Now().UTC()
	if _, err := pool.Exec(ctx, `insert into ledger.entries(session_id, processed_at, updated_at) values ($1,$2,now())
on conflict (session_id) do update set processed_at=excluded.processed_at, updated_at=now()`, key, at); err != nil {
		return nil, err
	}
	count, err := ledgerCount(ctx, pool)
	if err != nil {
		return nil, err
	}
	return map[string]any{"sessionId": key, "entry": map[string]any{"at": at.Format(ledgerAtLayout)}, "count": count}, nil
}

func (s *Service) LedgerRemove(id string) (map[string]any, error) {
	key := canonicalLedgerKey(id)
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.ledgerPool(ctx)
	if err != nil {
		return nil, err
	}
	tag, err := pool.Exec(ctx, "delete from ledger.entries where session_id=$1", key)
	if err != nil {
		return nil, err
	}
	if tag.RowsAffected() == 0 {
		return nil, errors.New("台账中没有该会话: " + id)
	}
	count, err := ledgerCount(ctx, pool)
	if err != nil {
		return nil, err
	}
	return map[string]any{"sessionId": key, "removed": true, "count": count}, nil
}

func (s *Service) LedgerPrune(liveKeys []string) (map[string]any, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.ledgerPool(ctx)
	if err != nil {
		return nil, err
	}
	live := []string{}
	seen := map[string]bool{}
	for _, k := range liveKeys {
		key := canonicalLedgerKey(k)
		if key != "" && !seen[key] {
			seen[key] = true
			live = append(live, key)
		}
	}
	tag, err := pool.Exec(ctx, "delete from ledger.entries where not (session_id = any($1))", live)
	if err != nil {
		return nil, err
	}
	count, err := ledgerCount(ctx, pool)
	if err != nil {
		return nil, err
	}
	return map[string]any{"pruned": int(tag.RowsAffected()), "count": count}, nil
}

func (s *Service) handleLedgerGet(w http.ResponseWriter, r *http.Request) {
	res, err := s.LedgerGet()
	if err != nil {
		writeToolFail(w, 503, "ARCHIVE_UNAVAILABLE", err.Error())
		return
	}
	gateway.WriteJSON(w, 200, envelope(r, "archive.ledger", res))
}

func (s *Service) handleLedgerPost(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		writeToolFail(w, 400, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	var res map[string]any
	var err error
	if remove, _ := body["remove"].(bool); remove {
		sid, _ := body["sessionId"].(string)
		res, err = s.LedgerRemove(sid)
		if err != nil {
			writeToolFail(w, 404, "NOT_FOUND", err.Error())
			return
		}
	} else {
		sid, _ := body["sessionId"].(string)
		res, err = s.LedgerAdd(sid)
		if err != nil {
			writeToolFail(w, 400, "INVALID_ARGUMENT", err.Error())
			return
		}
	}
	gateway.WriteJSON(w, 200, envelope(r, "archive.ledger", res))
}

// ---- 子机归档会话转存 ----

type ImportRecord struct {
	SessionID        string           `json:"sessionId"`
	SourceDeviceID   string           `json:"sourceDeviceId"`
	SourceDeviceName string           `json:"sourceDeviceName"`
	Title            string           `json:"title"`
	Agent            string           `json:"agent"`
	UpdatedAt        string           `json:"updatedAt"`
	TimeCreated      int64            `json:"timeCreated"`
	TimeUpdated      int64            `json:"timeUpdated"`
	MessageCount     int              `json:"messageCount"`
	Messages         []map[string]any `json:"messages"`
	TotalChars       int              `json:"totalChars"`
}

func mapOfImport(v any) map[string]any {
	m, _ := v.(map[string]any)
	return m
}

func listOfImport(v any) []any {
	a, _ := v.([]any)
	return a
}

func importTimeMs(updated string, explicit int64) int64 {
	if explicit > 0 {
		return explicit
	}
	if updated != "" {
		for _, layout := range []string{"2006-01-02T15:04:05", time.RFC3339} {
			loc := time.Local
			if layout == time.RFC3339 {
				loc = time.UTC
			}
			if t, err := time.ParseInLocation(layout, updated, loc); err == nil {
				return t.UnixMilli()
			}
		}
	}
	return time.Now().UnixMilli()
}

func sanitizeImportMessages(raw []any) ([]map[string]any, int) {
	out := []map[string]any{}
	total := 0
	for _, item := range raw {
		m := mapOfImport(item)
		if m == nil {
			continue
		}
		role := strings.ToLower(strings.TrimSpace(strOf(m, "role")))
		if role != "user" && role != "assistant" {
			continue
		}
		text := strOf(m, "text")
		if strings.TrimSpace(text) == "" {
			continue
		}
		if len(out) >= 500 || total >= 80000 {
			break
		}
		shown := runeTake(text, 12000)
		if rem := 80000 - total; runeLen(shown) > rem {
			shown = runeTake(shown, rem)
		}
		chars := runeLen(shown)
		if chars <= 0 {
			break
		}
		out = append(out, map[string]any{
			"role": role, "chars": chars, "truncated": runeLen(shown) < runeLen(text), "text": shown,
		})
		total += chars
	}
	return out, total
}

func (s *Service) ImportSession(body map[string]any) (map[string]any, error) {
	sid := strings.TrimSpace(strOf(body, "sessionId"))
	if !sessionIDRe.MatchString(sid) {
		return nil, errors.New("sessionId 格式非法")
	}
	digest := mapOfImport(body["digest"])
	if digest == nil {
		digest = body
	}
	raw := listOfImport(digest["messages"])
	messages, totalChars := sanitizeImportMessages(raw)
	updatedAt := strings.TrimSpace(strOf(body, "updatedAt"))
	if updatedAt == "" {
		updatedAt = time.Now().Format("2006-01-02T15:04:05")
	}
	timeUpdated := importTimeMs(updatedAt, numOf(body, "timeUpdated"))
	timeCreated := numOf(body, "timeCreated")
	if timeCreated <= 0 {
		timeCreated = timeUpdated
	}
	rec := ImportRecord{
		SessionID:        sid,
		SourceDeviceID:   runeTake(strings.TrimSpace(strOf(body, "sourceDeviceId")), 120),
		SourceDeviceName: runeTake(strings.TrimSpace(strOf(body, "sourceDeviceName")), 80),
		Title:            runeTake(strings.TrimSpace(strOf(body, "title")), 200),
		Agent:            runeTake(strings.TrimSpace(strOf(body, "agent")), 40),
		UpdatedAt:        runeTake(updatedAt, 40),
		TimeCreated:      timeCreated,
		TimeUpdated:      timeUpdated,
		MessageCount:     int(numOf(body, "messageCount")),
		Messages:         messages,
		TotalChars:       totalChars,
	}
	if rec.Title == "" {
		rec.Title = sid
	}
	rawJSON, _ := json.Marshal(messages)
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.db.Pool(ctx)
	if err != nil {
		return nil, err
	}
	_, err = pool.Exec(ctx, `insert into archive.session_imports
(session_id, source_device_id, source_device_name, title, agent, updated_at, time_created, time_updated, message_count, messages, total_chars)
values ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10::jsonb,$11)
on conflict (session_id) do update set
 source_device_id=excluded.source_device_id, source_device_name=excluded.source_device_name,
 title=excluded.title, agent=excluded.agent, updated_at=excluded.updated_at,
 time_created=excluded.time_created, time_updated=excluded.time_updated,
 message_count=excluded.message_count, messages=excluded.messages,
 total_chars=excluded.total_chars, imported_at=now()`,
		rec.SessionID, rec.SourceDeviceID, rec.SourceDeviceName, rec.Title, rec.Agent, rec.UpdatedAt,
		rec.TimeCreated, rec.TimeUpdated, rec.MessageCount, string(rawJSON), rec.TotalChars)
	if err != nil {
		return nil, err
	}
	return map[string]any{"sessionId": sid, "imported": true, "messages": len(messages), "totalChars": totalChars}, nil
}

func (s *Service) ImportList() ([]ImportRecord, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.db.Pool(ctx)
	if err != nil {
		return nil, err
	}
	rows, err := pool.Query(ctx, `select session_id, source_device_id, source_device_name, title, agent,
updated_at, time_created, time_updated, message_count, messages::text, total_chars
from archive.session_imports order by time_updated desc, imported_at desc`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	out := []ImportRecord{}
	for rows.Next() {
		var r ImportRecord
		var rawMsgs string
		if err := rows.Scan(&r.SessionID, &r.SourceDeviceID, &r.SourceDeviceName, &r.Title, &r.Agent,
			&r.UpdatedAt, &r.TimeCreated, &r.TimeUpdated, &r.MessageCount, &rawMsgs, &r.TotalChars); err != nil {
			return nil, err
		}
		_ = json.Unmarshal([]byte(rawMsgs), &r.Messages)
		if r.Messages == nil {
			r.Messages = []map[string]any{}
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

func (s *Service) ImportGet(sessionID string) (*ImportRecord, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.db.Pool(ctx)
	if err != nil {
		return nil, err
	}
	var r ImportRecord
	var rawMsgs string
	err = pool.QueryRow(ctx, `select session_id, source_device_id, source_device_name, title, agent,
updated_at, time_created, time_updated, message_count, messages::text, total_chars
from archive.session_imports where session_id=$1`, sessionID).Scan(
		&r.SessionID, &r.SourceDeviceID, &r.SourceDeviceName, &r.Title, &r.Agent,
		&r.UpdatedAt, &r.TimeCreated, &r.TimeUpdated, &r.MessageCount, &rawMsgs, &r.TotalChars)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	_ = json.Unmarshal([]byte(rawMsgs), &r.Messages)
	if r.Messages == nil {
		r.Messages = []map[string]any{}
	}
	return &r, nil
}

func (s *Service) ImportRemove(sessionID string) (map[string]any, error) {
	sessionID = strings.TrimSpace(sessionID)
	if sessionID == "" {
		return nil, errors.New("缺少 sessionId")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
	defer cancel()
	pool, err := s.db.Pool(ctx)
	if err != nil {
		return nil, err
	}
	tag, err := pool.Exec(ctx, `delete from archive.session_imports where session_id=$1`, sessionID)
	if err != nil {
		return nil, err
	}
	return map[string]any{"sessionId": sessionID, "removed": tag.RowsAffected() > 0}, nil
}

// ImportViews 把导入记录转成宿主会话清单和侧栏归档能直接用的行。
func (s *Service) ImportViews() []map[string]any {
	recs, err := s.ImportList()
	if err != nil {
		return nil
	}
	out := make([]map[string]any, 0, len(recs))
	for _, r := range recs {
		updatedAt := r.UpdatedAt
		if updatedAt == "" {
			updatedAt = msISO(r.TimeUpdated)
		}
		count := r.MessageCount
		if count <= 0 {
			count = len(r.Messages)
		}
		out = append(out, map[string]any{
			"id": r.SessionID, "name": r.Title, "agent": r.Agent, "updatedAt": updatedAt,
			"messageCount": count, "sub": false, "locked": false, "archived": true,
			"deviceTag": r.SourceDeviceName, "sourceDeviceId": r.SourceDeviceID, "imported": true,
		})
	}
	return out
}

// ImportHistory 给归档里的导入副本提供只读历史（就是精炼用过的轮次摘要）。
func (s *Service) ImportHistory(sessionID string) (map[string]any, bool) {
	rec, err := s.ImportGet(strings.TrimSpace(sessionID))
	if err != nil || rec == nil {
		return nil, false
	}
	lines := make([]map[string]any, 0, len(rec.Messages))
	for i, m := range rec.Messages {
		lines = append(lines, map[string]any{
			"role": strOf(m, "role"), "text": strOf(m, "text"), "id": fmt.Sprintf("import-%d", i),
		})
	}
	return map[string]any{
		"session":  map[string]any{"id": rec.SessionID, "name": rec.Title, "messageCount": len(lines)},
		"messages": lines, "totalMessages": len(lines), "olderMessages": 0, "hasMore": false,
	}, true
}

func (s *Service) handleImportList(w http.ResponseWriter, r *http.Request) {
	recs, err := s.ImportList()
	if err != nil {
		writeToolFail(w, 503, "ARCHIVE_UNAVAILABLE", err.Error())
		return
	}
	gateway.WriteJSON(w, 200, envelope(r, "archive.imports.list", map[string]any{"imports": recs, "count": len(recs)}))
}

func (s *Service) handleImportPost(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		writeToolFail(w, 400, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	res, err := s.ImportSession(body)
	if err != nil {
		writeToolFail(w, 400, "INVALID_ARGUMENT", err.Error())
		return
	}
	gateway.WriteJSON(w, 200, envelope(r, "archive.import", res))
}

func (s *Service) handleImportRemove(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		writeToolFail(w, 400, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	sid := strings.TrimSpace(strOf(body, "sessionId"))
	res, err := s.ImportRemove(sid)
	if err != nil {
		writeToolFail(w, 503, "ARCHIVE_UNAVAILABLE", err.Error())
		return
	}
	gateway.WriteJSON(w, 200, envelope(r, "archive.import.remove", res))
}

// ---- sqlite（Go 驱动，直接读写 OpenCode 本地会话库） ----

func (s *Service) openDB(readOnly bool) (*sql.DB, error) {
	dbPath := s.dbPath()
	if _, err := os.Stat(dbPath); err != nil {
		return nil, fmt.Errorf("OpenCode 会话库不存在: %s", dbPath)
	}
	mode := "rw"
	if readOnly {
		mode = "ro"
	}
	dsn := "file:" + filepath.ToSlash(dbPath) + "?mode=" + mode + "&_pragma=busy_timeout(5000)"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(1)
	if err := db.Ping(); err != nil {
		_ = db.Close()
		return nil, err
	}
	return db, nil
}

func (s *Service) sqliteJSON(query string) ([]map[string]any, error) {
	db, err := s.openDB(true)
	if err != nil {
		return nil, err
	}
	defer db.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	rows, err := db.QueryContext(ctx, query)
	if err != nil {
		return nil, fmt.Errorf("sqlite: %w", err)
	}
	defer rows.Close()
	cols, err := rows.Columns()
	if err != nil {
		return nil, err
	}
	out := []map[string]any{}
	for rows.Next() {
		vals := make([]any, len(cols))
		ptrs := make([]any, len(cols))
		for i := range vals {
			ptrs[i] = &vals[i]
		}
		if err := rows.Scan(ptrs...); err != nil {
			return nil, err
		}
		row := make(map[string]any, len(cols))
		for i, c := range cols {
			if b, ok := vals[i].([]byte); ok {
				row[c] = string(b)
			} else {
				row[c] = vals[i]
			}
		}
		out = append(out, row)
	}
	if err := rows.Err(); err != nil {
		return nil, err
	}
	return out, nil
}

func (s *Service) sqliteExec(stmts []string) error {
	db, err := s.openDB(false)
	if err != nil {
		return err
	}
	defer db.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	conn, err := db.Conn(ctx)
	if err != nil {
		return err
	}
	defer conn.Close()
	for _, stmt := range stmts {
		stmt = strings.TrimSpace(stmt)
		if stmt == "" {
			continue
		}
		if _, err := conn.ExecContext(ctx, stmt); err != nil {
			_, _ = conn.ExecContext(context.Background(), "rollback")
			return fmt.Errorf("sqlite delete: %w", err)
		}
	}
	return nil
}

func sqlStr(s string) string { return "'" + strings.ReplaceAll(s, "'", "''") + "'" }

func (s *Service) tableExists(name string) bool {
	rows, err := s.sqliteJSON("select name from sqlite_master where type='table' and name=" + sqlStr(name))
	return err == nil && len(rows) > 0
}

func (s *Service) layoutOf(sessionID string) (string, error) {
	exists := func(table string) bool {
		if !s.tableExists(table) {
			return false
		}
		rows, err := s.sqliteJSON("select 1 as ok from " + table + " where id=" + sqlStr(sessionID))
		return err == nil && len(rows) > 0
	}
	if exists("session_v2") {
		return "v2", nil
	}
	if exists("session") {
		return "v1", nil
	}
	return "", nil
}

func strOf(m map[string]any, k string) string {
	if v, ok := m[k]; ok && v != nil {
		if s, ok := v.(string); ok {
			return s
		}
		return fmt.Sprint(v)
	}
	return ""
}

func numOf(m map[string]any, k string) int64 {
	switch v := m[k].(type) {
	case float64:
		return int64(v)
	case int64:
		return v
	case int:
		return int64(v)
	case string:
		var n int64
		fmt.Sscanf(v, "%d", &n)
		return n
	}
	return 0
}

type Session struct {
	ID           string `json:"id"`
	Title        string `json:"title"`
	Layout       string `json:"layout"`
	Version      string `json:"version"`
	Directory    string `json:"directory,omitempty"`
	MessageCount int    `json:"messageCount"`
	CreatedAt    string `json:"createdAt"`
	UpdatedAt    string `json:"updatedAt"`
	TimeCreated  int64  `json:"timeCreated"`
	TimeUpdated  int64  `json:"timeUpdated"`
}

func msISO(ms int64) string {
	if ms <= 0 {
		return ""
	}
	return time.UnixMilli(ms).Format("2006-01-02T15:04:05")
}

func (s *Service) ListSessions() ([]Session, error) {
	out := []Session{}
	for _, layout := range []string{"v1", "v2"} {
		table, msgTable := "session", "message"
		if layout == "v2" {
			table, msgTable = "session_v2", "session_message"
		}
		if !s.tableExists(table) {
			continue
		}
		counts := map[string]int{}
		if s.tableExists(msgTable) {
			q := "select session_id sid, count(*) c from " + msgTable + " group by session_id"
			if layout == "v2" {
				q = "select session_id sid, count(*) c from session_message where type in ('user','assistant') group by session_id"
			}
			if rows, err := s.sqliteJSON(q); err == nil {
				for _, r := range rows {
					counts[strOf(r, "sid")] = int(numOf(r, "c"))
				}
			}
		}
		rows, err := s.sqliteJSON("select * from " + table)
		if err != nil {
			return nil, err
		}
		for _, r := range rows {
			sid := strings.TrimSpace(strOf(r, "id"))
			if sid == "" {
				continue
			}
			tc := numOf(r, "time_created")
			tu := numOf(r, "time_updated")
			out = append(out, Session{
				ID: sid, Title: strOf(r, "title"), Layout: layout, Version: strOf(r, "version"),
				Directory: strOf(r, "directory"), MessageCount: counts[sid],
				CreatedAt: msISO(tc), UpdatedAt: msISO(tu), TimeCreated: tc, TimeUpdated: tu,
			})
		}
	}
	if recs, err := s.ImportList(); err == nil {
		for _, r := range recs {
			updated := r.UpdatedAt
			if updated == "" {
				updated = msISO(r.TimeUpdated)
			}
			created := msISO(r.TimeCreated)
			if created == "" {
				created = updated
			}
			out = append(out, Session{
				ID: r.SessionID, Title: r.Title, Layout: "import", MessageCount: r.MessageCount,
				CreatedAt: created, UpdatedAt: updated, TimeCreated: r.TimeCreated, TimeUpdated: r.TimeUpdated,
			})
		}
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].TimeUpdated > out[j].TimeUpdated })
	return out, nil
}

func (s *Service) DeleteSession(sessionID string) (map[string]any, error) {
	sessionID = strings.TrimSpace(sessionID)
	if sessionID == "" {
		return nil, errors.New("缺少 sessionId")
	}
	layout, err := s.layoutOf(sessionID)
	if err != nil {
		return nil, err
	}
	if layout == "" {
		res, err := s.ImportRemove(sessionID)
		if err != nil {
			return nil, err
		}
		if removed, _ := res["removed"].(bool); removed {
			return map[string]any{"id": sessionID, "deleted": true, "layout": "import", "method": "import"}, nil
		}
		return map[string]any{"id": sessionID, "deleted": false, "layout": nil, "method": "none"}, nil
	}
	tables := []string{"part", "message", "session"}
	if layout == "v2" {
		tables = []string{"session_part", "session_message", "session_v2"}
	}
	sql := []string{"begin immediate;"}
	for _, name := range tables {
		if !s.tableExists(name) {
			continue
		}
		if name == "session" || name == "session_v2" {
			sql = append(sql, "delete from "+name+" where id="+sqlStr(sessionID)+";")
		} else {
			sql = append(sql, "delete from "+name+" where session_id="+sqlStr(sessionID)+";")
		}
	}
	for _, name := range []string{"todo", "session_inbox", "session_share"} {
		if s.tableExists(name) {
			sql = append(sql, "delete from "+name+" where session_id="+sqlStr(sessionID)+";")
		}
	}
	sql = append(sql, "commit;")
	if err := s.sqliteExec(sql); err != nil {
		return nil, err
	}
	return map[string]any{"id": sessionID, "deleted": true, "layout": layout, "method": "sqlite"}, nil
}

func runeTake(s string, n int) string {
	r := []rune(s)
	if len(r) <= n {
		return s
	}
	return string(r[:n])
}

func runeLen(s string) int { return len([]rune(s)) }

func (s *Service) Digest(sessionID string, maxMessages, maxChars int) (map[string]any, error) {
	sessionID = strings.TrimSpace(sessionID)
	if !sessionIDRe.MatchString(sessionID) {
		return nil, errors.New("sessionId 格式非法")
	}
	if maxMessages <= 0 {
		maxMessages = 200
	}
	if maxMessages > 500 {
		maxMessages = 500
	}
	if maxChars <= 0 {
		maxChars = 160000
	}
	if maxChars < 2000 {
		maxChars = 2000
	}
	if maxChars > 160000 {
		maxChars = 160000
	}
	dbPath := s.dbPath()
	layout, err := sessiondigest.Layout(dbPath, sessionID)
	if err != nil {
		return nil, err
	}
	if layout != "" {
		return sessiondigest.Digest(dbPath, sessionID, layout, maxMessages, maxChars)
	}
	rec, err := s.ImportGet(sessionID)
	if err != nil {
		return nil, err
	}
	if rec == nil {
		return nil, fmt.Errorf("会话不存在: %s", sessionID)
	}
	msgs := []map[string]any{}
	total := 0
	for _, m := range rec.Messages {
		if len(msgs) >= maxMessages || total >= maxChars {
			break
		}
		text := strOf(m, "text")
		if strings.TrimSpace(text) == "" {
			continue
		}
		shown := runeTake(text, 12000)
		take := runeLen(shown)
		if rem := maxChars - total; take > rem {
			take = rem
		}
		if take <= 0 {
			break
		}
		msgs = append(msgs, map[string]any{
			"role": strOf(m, "role"), "chars": take, "truncated": runeLen(shown) < runeLen(text),
			"text": runeTake(shown, take),
		})
		total += take
	}
	return map[string]any{
		"sessionId": sessionID, "layout": "import", "title": rec.Title, "messages": msgs,
		"totalMessages": len(msgs), "totalChars": total,
		"skippedInjected": 0, "skippedDuplicate": 0, "truncated": len(msgs) < len(rec.Messages),
	}, nil
}

func (s *Service) handleSessions(w http.ResponseWriter, r *http.Request) {
	sessions, err := s.ListSessions()
	if err != nil {
		writeToolFail(w, 503, "SESSION_UNAVAILABLE", err.Error())
		return
	}
	gateway.WriteJSON(w, 200, envelope(r, "opencode.sessions.list", map[string]any{"sessions": sessions}))
}

func (s *Service) handleDigest(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	sid := strings.TrimSpace(q.Get("sessionId"))
	maxMsgs := 200
	if v := strings.TrimSpace(q.Get("maxMessages")); v != "" {
		fmt.Sscanf(v, "%d", &maxMsgs)
	}
	maxChars := 0
	if v := strings.TrimSpace(q.Get("maxChars")); v != "" {
		fmt.Sscanf(v, "%d", &maxChars)
	}
	res, err := s.Digest(sid, maxMsgs, maxChars)
	if err != nil {
		code := "SESSION_UNAVAILABLE"
		status := 503
		if strings.Contains(err.Error(), "不存在") {
			code, status = "NOT_FOUND", 404
		}
		if strings.Contains(err.Error(), "格式非法") {
			code, status = "INVALID_ARGUMENT", 400
		}
		writeToolFail(w, status, code, err.Error())
		return
	}
	gateway.WriteJSON(w, 200, envelope(r, "opencode.session.digest", res))
}
