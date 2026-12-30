// Package sessiondigest 从 OpenCode 本地会话库抽取干净摘要（用户消息 + 每轮最后一条最终回复）。
// 只依赖 sqlite 文件，主机和 Windows 精简版共用。
package sessiondigest

import (
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"

	_ "modernc.org/sqlite"
)

var sessionIDRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]{7,120}$`)

func ValidID(sessionID string) bool {
	return sessionIDRe.MatchString(strings.TrimSpace(sessionID))
}

func openDB(dbPath string) (*sql.DB, error) {
	if _, err := os.Stat(dbPath); err != nil {
		return nil, fmt.Errorf("OpenCode 会话库不存在: %s", dbPath)
	}
	dsn := "file:" + filepath.ToSlash(dbPath) + "?mode=ro&_pragma=busy_timeout(5000)"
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

func queryJSON(db *sql.DB, query string) ([]map[string]any, error) {
	rows, err := db.Query(query)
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
	return out, rows.Err()
}

func tableExists(db *sql.DB, name string) bool {
	rows, err := queryJSON(db, "select name from sqlite_master where type='table' and name="+sqlStr(name))
	return err == nil && len(rows) > 0
}

func sqlStr(s string) string { return "'" + strings.ReplaceAll(s, "'", "''") + "'" }

func strOf(m map[string]any, k string) string {
	if v, ok := m[k]; ok && v != nil {
		if s, ok := v.(string); ok {
			return s
		}
		return fmt.Sprint(v)
	}
	return ""
}

// Layout 返回会话所在的 OpenCode 会话表布局（v1/v2）；空串表示本地没有该会话。
func Layout(dbPath, sessionID string) (string, error) {
	sessionID = strings.TrimSpace(sessionID)
	if !sessionIDRe.MatchString(sessionID) {
		return "", errors.New("sessionId 格式非法")
	}
	db, err := openDB(dbPath)
	if err != nil {
		return "", err
	}
	defer db.Close()
	exists := func(table string) bool {
		if !tableExists(db, table) {
			return false
		}
		rows, err := queryJSON(db, "select 1 as ok from "+table+" where id="+sqlStr(sessionID))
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

// Digest 读取 v1/v2 会话并抽取摘要；layout 必须非空且来自 Layout。
func Digest(dbPath, sessionID, layout string, maxMessages, maxChars int) (map[string]any, error) {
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
	db, err := openDB(dbPath)
	if err != nil {
		return nil, err
	}
	defer db.Close()
	title := ""
	table := "session"
	if layout == "v2" {
		table = "session_v2"
	}
	if rows, err := queryJSON(db, "select title from "+table+" where id="+sqlStr(sessionID)); err == nil && len(rows) > 0 {
		title = strOf(rows[0], "title")
	}
	type msg struct{ role, text string }
	raw := []msg{}
	pendingUser, pendingAssistant := "", ""
	flushTurn := func() {
		if strings.TrimSpace(pendingUser) != "" {
			raw = append(raw, msg{"user", pendingUser})
		}
		if strings.TrimSpace(pendingAssistant) != "" {
			raw = append(raw, msg{"assistant", pendingAssistant})
		}
		pendingUser, pendingAssistant = "", ""
	}
	partsText := func(parts []any) (string, bool) {
		var b strings.Builder
		hasTool := false
		for _, item := range parts {
			pm, ok := item.(map[string]any)
			if !ok {
				continue
			}
			switch strOf(pm, "type") {
			case "tool":
				hasTool = true
			case "text":
				if t := strOf(pm, "text"); strings.TrimSpace(t) != "" {
					if b.Len() > 0 {
						b.WriteString("\n")
					}
					b.WriteString(t)
				}
			}
		}
		return b.String(), hasTool
	}
	if layout == "v1" {
		rows, _ := queryJSON(db, "select id, data from message where session_id="+sqlStr(sessionID)+" order by time_created, id")
		for _, r := range rows {
			var d map[string]any
			if json.Unmarshal([]byte(strOf(r, "data")), &d) != nil {
				continue
			}
			role := strOf(d, "role")
			if role != "user" && role != "assistant" {
				continue
			}
			parts, _ := queryJSON(db, "select data from part where message_id="+sqlStr(strOf(r, "id"))+" order by time_created, id")
			parsed := make([]any, 0, len(parts))
			for _, p := range parts {
				var pd any
				if json.Unmarshal([]byte(strOf(p, "data")), &pd) == nil {
					parsed = append(parsed, pd)
				}
			}
			text, hasTool := partsText(parsed)
			if role == "user" {
				if strings.TrimSpace(text) != "" {
					flushTurn()
					pendingUser = text
				}
				continue
			}
			if !hasTool && strings.TrimSpace(text) != "" {
				pendingAssistant = text
			}
		}
	} else {
		rows, _ := queryJSON(db, "select id, type, data from session_message where session_id="+sqlStr(sessionID)+" and type in ('user','assistant') order by seq, time_created")
		segs := map[string][]any{}
		if tableExists(db, "session_part") {
			if pRow, err := queryJSON(db, "select message_id, data from session_part where session_id="+sqlStr(sessionID)+" order by message_id, ordinal"); err == nil {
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
				if t := strOf(d, "text"); strings.TrimSpace(t) != "" {
					flushTurn()
					pendingUser = t
				}
				continue
			}
			content, _ := d["content"].([]any)
			if len(content) == 0 {
				content = segs[id]
			}
			text, hasTool := partsText(content)
			if !hasTool && strings.TrimSpace(text) != "" {
				pendingAssistant = text
			}
		}
	}
	flushTurn()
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
