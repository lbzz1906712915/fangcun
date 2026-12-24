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

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"

	_ "modernc.org/sqlite"
)

type Service struct {
	aiRoot string
	mu     sync.Mutex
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

func New() *Service { return &Service{aiRoot: aiRoot()} }

func (s *Service) ledgerPath() string {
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

var ledgerMu sync.Mutex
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

func (s *Service) ledgerRead() (map[string]any, error) {
	out := map[string]any{"version": 1, "entries": map[string]any{}}
	raw, err := os.ReadFile(s.ledgerPath())
	if errors.Is(err, os.ErrNotExist) {
		return out, nil
	}
	if err != nil {
		return nil, fmt.Errorf("提炼台账损坏: %w", err)
	}
	var doc map[string]any
	if json.Unmarshal(raw, &doc) != nil {
		return out, nil
	}
	if entries, ok := doc["entries"].(map[string]any); ok {
		out["entries"] = entries
	}
	return out, nil
}

func (s *Service) ledgerWrite(doc map[string]any) error {
	p := s.ledgerPath()
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		return err
	}
	raw, err := json.MarshalIndent(doc, "", " ")
	if err != nil {
		return err
	}
	tmp := p + fmt.Sprintf(".tmp-%d", time.Now().UnixNano())
	if err := os.WriteFile(tmp, raw, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, p)
}

func (s *Service) LedgerGet() (map[string]any, error) {
	ledgerMu.Lock()
	defer ledgerMu.Unlock()
	doc, err := s.ledgerRead()
	if err != nil {
		return nil, err
	}
	rawEntries, _ := doc["entries"].(map[string]any)
	entries := map[string]any{}
	for sid, e := range rawEntries {
		m, ok := e.(map[string]any)
		if !ok {
			continue
		}
		key := canonicalLedgerKey(sid)
		at, _ := m["at"].(string)
		if old, exists := entries[key].(map[string]any); !exists || at > fmt.Sprint(old["at"]) {
			entries[key] = map[string]any{"at": at}
		}
	}
	return map[string]any{"ledgerFile": s.ledgerPath(), "count": len(entries), "entries": entries}, nil
}

func (s *Service) LedgerAdd(id string) (map[string]any, error) {
	id = strings.TrimSpace(id)
	if !sessionIDRe.MatchString(id) {
		return nil, errors.New("sessionId 格式非法")
	}
	key := canonicalLedgerKey(id)
	ledgerMu.Lock()
	defer ledgerMu.Unlock()
	doc, err := s.ledgerRead()
	if err != nil {
		return nil, err
	}
	entries, _ := doc["entries"].(map[string]any)
	if entries == nil {
		entries = map[string]any{}
	}
	entry := map[string]any{"at": time.Now().UTC().Format("2006-01-02T15:04:05Z")}
	entries[key] = entry
	doc["version"] = 1
	doc["entries"] = entries
	if err := s.ledgerWrite(doc); err != nil {
		return nil, err
	}
	return map[string]any{"sessionId": key, "entry": entry, "count": len(entries)}, nil
}

func (s *Service) LedgerRemove(id string) (map[string]any, error) {
	key := canonicalLedgerKey(id)
	ledgerMu.Lock()
	defer ledgerMu.Unlock()
	doc, err := s.ledgerRead()
	if err != nil {
		return nil, err
	}
	entries, _ := doc["entries"].(map[string]any)
	removed, ok := entries[key]
	if !ok {
		for k := range entries {
			if canonicalLedgerKey(k) == key {
				removed = entries[k]
				delete(entries, k)
				ok = true
			}
		}
	}
	if !ok {
		return nil, errors.New("台账中没有该会话: " + id)
	}
	delete(entries, key)
	doc["entries"] = entries
	if err := s.ledgerWrite(doc); err != nil {
		return nil, err
	}
	return map[string]any{"sessionId": key, "removed": removed, "count": len(entries)}, nil
}

func (s *Service) LedgerPrune(liveKeys []string) (map[string]any, error) {
	ledgerMu.Lock()
	defer ledgerMu.Unlock()
	doc, err := s.ledgerRead()
	if err != nil {
		return nil, err
	}
	entries, _ := doc["entries"].(map[string]any)
	live := map[string]bool{}
	for _, k := range liveKeys {
		if k != "" {
			live[canonicalLedgerKey(k)] = true
		}
	}
	pruned := 0
	for sid := range entries {
		if !live[canonicalLedgerKey(sid)] {
			delete(entries, sid)
			pruned++
		}
	}
	if pruned > 0 {
		doc["entries"] = entries
		if err := s.ledgerWrite(doc); err != nil {
			return nil, err
		}
	}
	return map[string]any{"pruned": pruned, "count": len(entries)}, nil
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

var skipPrefixes = []string{
	"Current runtime context",
	"This is an automatically generated checkpoint",
	"[长期记忆召回",
	"<compacted-summary",
	"<system-reminder",
}

var normWS = regexp.MustCompile(`[\s\x{200b}\x{200c}\x{200d}\x{feff}]+`)

func normKey(text string) string { return normWS.ReplaceAllString(text, "") }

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
	layout, err := s.layoutOf(sessionID)
	if err != nil {
		return nil, err
	}
	if layout == "" {
		return nil, fmt.Errorf("会话不存在: %s", sessionID)
	}
	title := ""
	table := "session"
	if layout == "v2" {
		table = "session_v2"
	}
	if rows, err := s.sqliteJSON("select title from " + table + " where id=" + sqlStr(sessionID)); err == nil && len(rows) > 0 {
		title = strOf(rows[0], "title")
	}
	type msg struct{ role, text string }
	var raw []msg
	if layout == "v1" {
		rows, _ := s.sqliteJSON("select id, data from message where session_id=" + sqlStr(sessionID) + " order by time_created, id")
		for _, r := range rows {
			var d map[string]any
			if json.Unmarshal([]byte(strOf(r, "data")), &d) != nil {
				continue
			}
			role := strOf(d, "role")
			if role != "user" && role != "assistant" {
				continue
			}
			parts, _ := s.sqliteJSON("select data from part where message_id=" + sqlStr(strOf(r, "id")) + " order by time_created, id")
			for _, p := range parts {
				var pd map[string]any
				if json.Unmarshal([]byte(strOf(p, "data")), &pd) != nil || strOf(pd, "type") != "text" {
					continue
				}
				if t := strOf(pd, "text"); strings.TrimSpace(t) != "" {
					raw = append(raw, msg{role, t})
				}
			}
		}
	} else {
		rows, _ := s.sqliteJSON("select id, type, data from session_message where session_id=" + sqlStr(sessionID) + " and type in ('user','assistant') order by seq, time_created")
		segs := map[string][]any{}
		if s.tableExists("session_part") {
			if pRow, err := s.sqliteJSON("select message_id, data from session_part where session_id=" + sqlStr(sessionID) + " order by message_id, ordinal"); err == nil {
				for _, pr := range pRow {
					var d any
					if json.Unmarshal([]byte(strOf(pr, "data")), &d) == nil {
						segs[strOf(pr, "message_id")] = append(segs[strOf(pr, "message_id")], d)
					}
				}
			}
		}
		for _, r := range rows {
			role, id := strOf(r, "type"), strOf(r, "id")
			var d map[string]any
			if json.Unmarshal([]byte(strOf(r, "data")), &d) != nil {
				continue
			}
			if role == "user" {
				if t := strOf(d, "text"); t != "" {
					raw = append(raw, msg{role, t})
				}
				continue
			}
			content, _ := d["content"].([]any)
			if len(content) == 0 {
				content = segs[id]
			}
			for _, item := range content {
				im, ok := item.(map[string]any)
				if !ok || strOf(im, "type") != "text" {
					continue
				}
				if t := strOf(im, "text"); t != "" {
					raw = append(raw, msg{role, t})
				}
			}
		}
	}
	messages := []map[string]any{}
	seen := map[string]bool{}
	skippedInjected, skippedDup, totalChars := 0, 0, 0
	truncated := false
	for _, m := range raw {
		if len(messages) >= maxMessages || totalChars >= maxChars {
			truncated = true
			break
		}
		text := m.text
		if strings.TrimSpace(text) == "" {
			continue
		}
		skip := false
		for _, p := range skipPrefixes {
			if strings.HasPrefix(text, p) {
				skip = true
				break
			}
		}
		if skip {
			skippedInjected++
			continue
		}
		key := runeTake(normKey(text), 400)
		if seen[key] {
			skippedDup++
			continue
		}
		seen[key] = true
		shown := runeTake(text, 12000)
		take := runeLen(shown)
		if rem := maxChars - totalChars; take > rem {
			take = rem
		}
		messages = append(messages, map[string]any{
			"role": m.role, "chars": take, "truncated": runeLen(shown) < runeLen(text),
			"text": runeTake(shown, take),
		})
		totalChars += take
	}
	return map[string]any{
		"sessionId": sessionID, "layout": layout, "title": title, "messages": messages,
		"totalMessages": len(messages), "totalChars": totalChars,
		"skippedInjected": skippedInjected, "skippedDuplicate": skippedDup, "truncated": truncated,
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
