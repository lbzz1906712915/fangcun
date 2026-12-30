// Package aiadmin 管理 AI 链路的数据库侧数据：运行流水、命中统计与派生索引。
// 正文、规则、技能和组件源仍是 agent 仓库文件；这里只存可重建索引与只增流水。
package aiadmin

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"fangcun-guard/internal/db"
	"fangcun-guard/internal/gateway"

	"github.com/jackc/pgx/v5/pgxpool"
)

type Service struct {
	db   *db.Service
	ai   string
	proj string
	mu   sync.Mutex
}

func envFirst(keys ...string) string {
	for _, k := range keys {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return ""
}

func New(database *db.Service) *Service {
	home, _ := os.UserHomeDir()
	proj := strings.TrimSpace(os.Getenv("FANGCUN_PROJECT_ROOT"))
	if proj == "" {
		proj = filepath.Join(home, "Project")
	}
	ai := envFirst("FANGCUN_AGENT_ROOT", "GUARD_AGENT_ROOT")
	if ai == "" {
		ai = filepath.Join(proj, "agent")
	}
	return &Service{db: database, ai: ai, proj: proj}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.POST("/v1/ai/usage/memory", "写记忆命中流水（单条或 events 批量）", s.handleMemoryUsagePost)
	g.GET("/v1/ai/usage/memory", "查记忆命中流水（按 file / since / limit）", s.handleMemoryUsageGet)
	g.POST("/v1/ai/usage/gate", "写入口闸事件（单条或 events 批量）", s.handleGateEventPost)
	g.GET("/v1/ai/usage/gate", "查入口闸事件（按 kind / tool / since / limit）", s.handleGateEventGet)
	g.POST("/v1/ai/index/refresh", "从 Agent 文件重建记忆与组件派生索引", s.handleRefresh)
	g.GET("/v1/ai/index/memory", "查记忆派生索引（不返回正文）", s.handleMemoryIndex)
	g.GET("/v1/ai/index/components", "查组件派生索引（不返回登记表全文）", s.handleComponentIndex)
	g.POST("/v1/ai/usage/rollup", "把超过保留期的原始流水并入日汇总并清理", s.handleRollup)
}

func (s *Service) pool(ctx context.Context) (*pgxpool.Pool, error) {
	if s.db == nil {
		return nil, fmt.Errorf("数据库服务未初始化")
	}
	pool, err := s.db.Pool(ctx)
	if err != nil {
		return nil, err
	}
	if err := s.importLegacyUsage(ctx, pool); err != nil {
		return nil, err
	}
	if err := s.importLegacyGateLog(ctx, pool); err != nil {
		return nil, err
	}
	return pool, nil
}

type gateLogLine struct {
	At   string `json:"at"`
	Kind string `json:"kind"`
	Data struct {
		SessionID string `json:"sessionID"`
		Tool      string `json:"tool"`
		Target    string `json:"target"`
		Reason    string `json:"reason"`
	} `json:"data"`
}

// importLegacyGateLog 把旧 .tmp/loop-fuse.log 里的 deny 行一次性导入库，原日志保留。
func (s *Service) importLegacyGateLog(ctx context.Context, pool *pgxpool.Pool) error {
	var done bool
	if err := pool.QueryRow(ctx, "select exists(select 1 from core.bootstraps where name='ai-gate-log-import')").Scan(&done); err != nil {
		return err
	}
	if done {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	path := filepath.Join(s.proj, ".tmp", "loop-fuse.log")
	raw, err := os.ReadFile(path)
	if err != nil && !os.IsNotExist(err) {
		return err
	}
	tx, err := pool.Begin(ctx)
	if err != nil {
		return err
	}
	for _, line := range strings.Split(string(raw), "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		var ev gateLogLine
		if err := json.Unmarshal([]byte(line), &ev); err != nil || ev.Kind != "deny" {
			continue
		}
		at := time.Now().UTC()
		if t, err := time.Parse(time.RFC3339Nano, ev.At); err == nil {
			at = t
		}
		if _, err := tx.Exec(ctx, `insert into ai.gate_events(session_id, tool, target, reason, kind, recorded_at)
values ($1,$2,$3,$4,$5,$6)`, clampText(ev.Data.SessionID, 120), clampText(ev.Data.Tool, 40),
			clampText(ev.Data.Target, 500), clampText(ev.Data.Reason, 2000), "deny", at); err != nil {
			_ = tx.Rollback(ctx)
			return err
		}
	}
	if _, err := tx.Exec(ctx, "insert into core.bootstraps(name) values ('ai-gate-log-import') on conflict do nothing"); err != nil {
		_ = tx.Rollback(ctx)
		return err
	}
	if err := tx.Commit(ctx); err != nil {
		return err
	}
	return nil
}

// importLegacyUsage 把旧 memory-usage.jsonl 与插件后端不可用时的兜底文件一并导入库，成功后删除文件。
func (s *Service) importLegacyUsage(ctx context.Context, pool *pgxpool.Pool) error {
	path := filepath.Join(s.proj, "assets", "state", "memory-usage.jsonl")
	if _, err := os.Stat(path); err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	raw, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	tx, err := pool.Begin(ctx)
	if err != nil {
		return err
	}
	for _, line := range strings.Split(string(raw), "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		var item memoryUsageItem
		if err := json.Unmarshal([]byte(line), &item); err != nil || strings.TrimSpace(item.File) == "" {
			continue
		}
		if _, err := tx.Exec(ctx, "insert into ai.memory_usage(file, at, tool) values ($1, $2::date, $3)",
			item.File, usageDate(item.At), item.Tool); err != nil {
			_ = tx.Rollback(ctx)
			return err
		}
	}
	if err := tx.Commit(ctx); err != nil {
		return err
	}
	_ = os.Remove(path)
	return nil
}

type memoryUsageItem struct {
	File string `json:"file"`
	At   string `json:"at"`
	Tool string `json:"tool"`
}

type memoryUsageReq struct {
	Events []memoryUsageItem `json:"events"`
	File   string            `json:"file"`
	At     string            `json:"at"`
	Tool   string            `json:"tool"`
}

func usageDate(v string) string {
	v = strings.TrimSpace(v)
	if len(v) >= 10 {
		if _, err := time.Parse("2006-01-02", v[:10]); err == nil {
			return v[:10]
		}
	}
	return time.Now().Format("2006-01-02")
}

func clampText(s string, max int) string {
	if utf8.RuneCountInString(s) <= max {
		return s
	}
	r := []rune(s)
	return string(r[:max])
}

func (s *Service) handleMemoryUsagePost(w http.ResponseWriter, r *http.Request) {
	var req memoryUsageReq
	if err := gateway.DecodeJSON(r, &req); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	items := req.Events
	if req.File != "" {
		items = append(items, memoryUsageItem{File: req.File, At: req.At, Tool: req.Tool})
	}
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	pool, err := s.pool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "db-unavailable", err.Error())
		return
	}
	n := 0
	for _, it := range items {
		file := strings.TrimSpace(it.File)
		if file == "" {
			continue
		}
		if _, err := pool.Exec(ctx, "insert into ai.memory_usage(file, at, tool) values ($1, $2::date, $3)",
			clampText(file, 300), usageDate(it.At), clampText(strings.TrimSpace(it.Tool), 80)); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "insert-failed", err.Error())
			return
		}
		n++
	}
	gateway.OK(w, map[string]any{"inserted": n})
}

func (s *Service) handleMemoryUsageGet(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	pool, err := s.pool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "db-unavailable", err.Error())
		return
	}
	q := r.URL.Query()
	if q.Get("daily") == "1" {
		s.memoryUsageDaily(w, r, ctx, pool)
		return
	}
	where := []string{"1=1"}
	args := []any{}
	add := func(sql string, v any) {
		args = append(args, v)
		where = append(where, fmt.Sprintf(sql, len(args)))
	}
	if file := strings.TrimSpace(q.Get("file")); file != "" {
		add("file = $%d", file)
	}
	if since := strings.TrimSpace(q.Get("since")); since != "" {
		if _, err := time.Parse("2006-01-02", since); err == nil {
			add("at >= $%d::date", since)
		}
	}
	limit := gateway.IntQuery(r, "limit", 200)
	if limit < 1 || limit > 1000 {
		limit = 200
	}
	args = append(args, limit)
	sql := fmt.Sprintf(`select file, at::text, tool, count(*) over() from ai.memory_usage where %s
order by recorded_at desc, id desc limit $%d`, strings.Join(where, " and "), len(args))
	rows, err := pool.Query(ctx, sql, args...)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	defer rows.Close()
	items := []map[string]any{}
	total := 0
	for rows.Next() {
		var file, at, tool string
		var n int
		if err := rows.Scan(&file, &at, &tool, &n); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
			return
		}
		total = n
		items = append(items, map[string]any{"file": file, "at": at, "tool": tool})
	}
	gateway.OK(w, map[string]any{"items": items, "count": len(items), "total": total})
}

type gateEventItem struct {
	SessionID string `json:"sessionId"`
	Tool      string `json:"tool"`
	Target    string `json:"target"`
	Reason    string `json:"reason"`
	Kind      string `json:"kind"`
}

type gateEventReq struct {
	Events []gateEventItem `json:"events"`
	gateEventItem
}

func (s *Service) handleGateEventPost(w http.ResponseWriter, r *http.Request) {
	var req gateEventReq
	if err := gateway.DecodeJSON(r, &req); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	items := req.Events
	if req.Tool != "" || req.Reason != "" || req.Target != "" {
		items = append(items, req.gateEventItem)
	}
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	pool, err := s.pool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "db-unavailable", err.Error())
		return
	}
	n := 0
	for _, it := range items {
		kind := strings.TrimSpace(it.Kind)
		if kind == "" {
			kind = "deny"
		}
		if _, err := pool.Exec(ctx, `insert into ai.gate_events(session_id, tool, target, reason, kind)
values ($1, $2, $3, $4, $5)`,
			clampText(strings.TrimSpace(it.SessionID), 120), clampText(strings.TrimSpace(it.Tool), 40),
			clampText(strings.TrimSpace(it.Target), 500), clampText(strings.TrimSpace(it.Reason), 2000),
			clampText(kind, 40)); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "insert-failed", err.Error())
			return
		}
		n++
	}
	gateway.OK(w, map[string]any{"inserted": n})
}

func (s *Service) handleGateEventGet(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 5*time.Second)
	defer cancel()
	pool, err := s.pool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "db-unavailable", err.Error())
		return
	}
	q := r.URL.Query()
	if q.Get("daily") == "1" {
		s.gateEventsDaily(w, r, ctx, pool)
		return
	}
	where := []string{"1=1"}
	args := []any{}
	add := func(sql string, v any) {
		args = append(args, v)
		where = append(where, fmt.Sprintf(sql, len(args)))
	}
	if kind := strings.TrimSpace(q.Get("kind")); kind != "" {
		add("kind = $%d", kind)
	}
	if tool := strings.TrimSpace(q.Get("tool")); tool != "" {
		add("tool = $%d", tool)
	}
	if since := strings.TrimSpace(q.Get("since")); since != "" {
		if _, err := time.Parse("2006-01-02", since); err == nil {
			add("recorded_at >= $%d::date", since)
		}
	}
	limit := gateway.IntQuery(r, "limit", 100)
	if limit < 1 || limit > 1000 {
		limit = 100
	}
	args = append(args, limit)
	sql := fmt.Sprintf(`select id, session_id, tool, target, reason, kind, recorded_at from ai.gate_events
where %s order by id desc limit $%d`, strings.Join(where, " and "), len(args))
	rows, err := pool.Query(ctx, sql, args...)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	defer rows.Close()
	items := []map[string]any{}
	for rows.Next() {
		var id int64
		var sessionID, tool, target, reason, kind string
		var at time.Time
		if err := rows.Scan(&id, &sessionID, &tool, &target, &reason, &kind, &at); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
			return
		}
		items = append(items, map[string]any{
			"id": id, "sessionId": sessionID, "tool": tool, "target": target,
			"reason": reason, "kind": kind, "recordedAt": at.UTC().Format(time.RFC3339),
		})
	}
	gateway.OK(w, map[string]any{"items": items, "count": len(items)})
}

type memoryIndexRow struct {
	File, Name, Description, Type, Layer, Aliases, Updated string
}

type componentIndexRow struct {
	Name, Zh, Group, GroupZh, Purpose, Params, Source string
}

func parseFrontmatter(text string) map[string]string {
	out := map[string]string{}
	text = strings.ReplaceAll(text, "\r\n", "\n")
	if !strings.HasPrefix(text, "---") {
		return out
	}
	parts := strings.SplitN(strings.TrimPrefix(text, "---"), "\n---", 2)
	for _, line := range strings.Split(parts[0], "\n") {
		i := strings.Index(line, ":")
		if i <= 0 {
			continue
		}
		k := strings.TrimSpace(line[:i])
		v := strings.Trim(strings.TrimSpace(line[i+1:]), `"'`)
		if k != "" && v != "" {
			out[k] = v
		}
	}
	return out
}

func (s *Service) refresh(ctx context.Context, pool *pgxpool.Pool) (map[string]any, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	memRows := []memoryIndexRow{}
	knowledge := filepath.Join(s.ai, "knowledge")
	if entries, err := os.ReadDir(knowledge); err == nil {
		for _, e := range entries {
			if e.IsDir() || !strings.HasSuffix(e.Name(), ".md") || e.Name() == "README.md" || strings.HasPrefix(e.Name(), ".") {
				continue
			}
			raw, err := os.ReadFile(filepath.Join(knowledge, e.Name()))
			if err != nil {
				continue
			}
			fm := parseFrontmatter(string(raw))
			memRows = append(memRows, memoryIndexRow{
				File: e.Name(), Name: fm["name"], Description: fm["description"], Type: fm["type"],
				Layer: fm["layer"], Aliases: fm["aliases"], Updated: fm["updated"],
			})
		}
	}
	compRows := []componentIndexRow{}
	raw, err := os.ReadFile(filepath.Join(s.ai, "assets", "components.json"))
	if err != nil {
		return nil, err
	}
	var doc struct {
		Components []struct {
			Name    string `json:"name"`
			Zh      string `json:"zh"`
			Group   string `json:"group"`
			GroupZh string `json:"groupZh"`
			Purpose string `json:"purpose"`
			Params  string `json:"params"`
			Source  string `json:"source"`
		} `json:"components"`
	}
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil, fmt.Errorf("解析组件索引失败：%w", err)
	}
	for _, c := range doc.Components {
		compRows = append(compRows, componentIndexRow{
			Name: c.Name, Zh: c.Zh, Group: c.Group, GroupZh: c.GroupZh,
			Purpose: c.Purpose, Params: c.Params, Source: c.Source,
		})
	}
	tx, err := pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	if _, err := tx.Exec(ctx, "delete from ai.memory_index"); err != nil {
		_ = tx.Rollback(ctx)
		return nil, err
	}
	for _, r := range memRows {
		if _, err := tx.Exec(ctx, `insert into ai.memory_index(file, name, description, type, layer, aliases, updated)
values ($1,$2,$3,$4,$5,$6,$7)`, r.File, r.Name, r.Description, r.Type, r.Layer, r.Aliases, r.Updated); err != nil {
			_ = tx.Rollback(ctx)
			return nil, err
		}
	}
	if _, err := tx.Exec(ctx, "delete from ai.component_index"); err != nil {
		_ = tx.Rollback(ctx)
		return nil, err
	}
	for _, r := range compRows {
		if _, err := tx.Exec(ctx, `insert into ai.component_index(name, zh, grp, group_zh, purpose, params, source)
values ($1,$2,$3,$4,$5,$6,$7)`, r.Name, r.Zh, r.Group, r.GroupZh, r.Purpose, r.Params, r.Source); err != nil {
			_ = tx.Rollback(ctx)
			return nil, err
		}
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return map[string]any{"memory": len(memRows), "components": len(compRows)}, nil
}

func (s *Service) handleRefresh(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	pool, err := s.pool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "db-unavailable", err.Error())
		return
	}
	res, err := s.refresh(ctx, pool)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "refresh-failed", err.Error())
		return
	}
	gateway.OK(w, res)
}

// sourceMtime 返回索引源文件的最新修改时间：任一源变新就重建对应派生索引。
func (s *Service) sourceMtime(table string) time.Time {
	var latest time.Time
	if table == "ai.memory_index" {
		knowledge := filepath.Join(s.ai, "knowledge")
		if entries, err := os.ReadDir(knowledge); err == nil {
			for _, e := range entries {
				if e.IsDir() || !strings.HasSuffix(e.Name(), ".md") || e.Name() == "README.md" || strings.HasPrefix(e.Name(), ".") {
					continue
				}
				if info, err := e.Info(); err == nil && info.ModTime().After(latest) {
					latest = info.ModTime()
				}
			}
		}
		return latest
	}
	if info, err := os.Stat(filepath.Join(s.ai, "assets", "components.json")); err == nil {
		return info.ModTime()
	}
	return latest
}

func (s *Service) ensureIndex(ctx context.Context, pool *pgxpool.Pool, table string, check bool) error {
	if !check {
		return nil
	}
	var synced time.Time
	if err := pool.QueryRow(ctx, "select coalesce(max(synced_at), 'epoch'::timestamptz) from "+table).Scan(&synced); err != nil {
		return err
	}
	need := s.sourceMtime(table).After(synced)
	if !need {
		var n int
		if err := pool.QueryRow(ctx, "select count(*) from "+table).Scan(&n); err == nil && n == 0 {
			need = true
		}
	}
	if need {
		_, err := s.refresh(ctx, pool)
		return err
	}
	return nil
}

func (s *Service) handleMemoryIndex(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	pool, err := s.pool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "db-unavailable", err.Error())
		return
	}
	if err := s.ensureIndex(ctx, pool, "ai.memory_index", r.URL.Query().Get("refresh") != "0"); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "index-failed", err.Error())
		return
	}
	q := r.URL.Query()
	where := []string{"1=1"}
	args := []any{}
	add := func(sql string, v any) {
		args = append(args, v)
		where = append(where, fmt.Sprintf(sql, len(args)))
	}
	if kw := strings.TrimSpace(q.Get("q")); kw != "" {
		p := len(args) + 1
		args = append(args, "%"+kw+"%")
		where = append(where, fmt.Sprintf("(file ilike $%d or name ilike $%d or description ilike $%d or aliases ilike $%d)", p, p, p, p))
	}
	if file := strings.TrimSpace(q.Get("file")); file != "" {
		add("file = $%d", file)
	}
	if layer := strings.TrimSpace(q.Get("layer")); layer != "" {
		add("layer = $%d", layer)
	}
	limit := gateway.IntQuery(r, "limit", 20)
	if limit < 1 || limit > 50 {
		limit = 20
	}
	offset := gateway.IntQuery(r, "offset", 0)
	if offset < 0 {
		offset = 0
	}
	whereSQL := strings.Join(where, " and ")
	total := 0
	if err := pool.QueryRow(ctx, "select count(*) from ai.memory_index where "+whereSQL, args...).Scan(&total); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	args = append(args, limit, offset)
	sql := fmt.Sprintf(`select file, name, description, type, layer, aliases, updated from ai.memory_index
where %s order by file limit $%d offset $%d`, whereSQL, len(args)-1, len(args))
	rows, err := pool.Query(ctx, sql, args...)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	defer rows.Close()
	items := []map[string]any{}
	for rows.Next() {
		var file, name, desc, typ, layer, aliases, updated string
		if err := rows.Scan(&file, &name, &desc, &typ, &layer, &aliases, &updated); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
			return
		}
		items = append(items, map[string]any{
			"file": file, "name": name, "description": desc, "type": typ,
			"layer": layer, "aliases": aliases, "updated": updated,
		})
	}
	out := map[string]any{
		"items": items, "count": len(items), "total": total, "limit": limit,
		"offset": offset, "hasMore": offset+len(items) < total,
	}
	if len(items) == 0 {
		out["hint"] = "索引只查文件名/摘要/别名；换关键词或 offset 翻页；正文检索用 /api/v1/memory?kind=search&q=关键词"
	}
	gateway.OK(w, out)
}

func (s *Service) handleComponentIndex(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	pool, err := s.pool(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "db-unavailable", err.Error())
		return
	}
	if err := s.ensureIndex(ctx, pool, "ai.component_index", r.URL.Query().Get("refresh") != "0"); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "index-failed", err.Error())
		return
	}
	q := r.URL.Query()
	where := []string{"1=1"}
	args := []any{}
	if kw := strings.TrimSpace(q.Get("q")); kw != "" {
		p := len(args) + 1
		args = append(args, "%"+kw+"%")
		where = append(where, fmt.Sprintf("(name ilike $%d or zh ilike $%d or purpose ilike $%d or params ilike $%d)", p, p, p, p))
	}
	if grp := strings.TrimSpace(q.Get("group")); grp != "" {
		args = append(args, grp)
		where = append(where, fmt.Sprintf("(grp = $%d or group_zh = $%d)", len(args), len(args)))
	}
	limit := gateway.IntQuery(r, "limit", 20)
	if limit < 1 || limit > 50 {
		limit = 20
	}
	offset := gateway.IntQuery(r, "offset", 0)
	if offset < 0 {
		offset = 0
	}
	whereSQL := strings.Join(where, " and ")
	total := 0
	if err := pool.QueryRow(ctx, "select count(*) from ai.component_index where "+whereSQL, args...).Scan(&total); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	args = append(args, limit, offset)
	sql := fmt.Sprintf(`select name, zh, grp, group_zh, purpose, params, source from ai.component_index
where %s order by grp, name limit $%d offset $%d`, whereSQL, len(args)-1, len(args))
	rows, err := pool.Query(ctx, sql, args...)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	defer rows.Close()
	items := []map[string]any{}
	for rows.Next() {
		var name, zh, grp, groupZh, purpose, params, source string
		if err := rows.Scan(&name, &zh, &grp, &groupZh, &purpose, &params, &source); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
			return
		}
		items = append(items, map[string]any{
			"name": name, "zh": zh, "group": grp, "groupZh": groupZh,
			"purpose": purpose, "params": params, "source": source,
		})
	}
	gateway.OK(w, map[string]any{
		"items": items, "count": len(items), "total": total, "limit": limit,
		"offset": offset, "hasMore": offset+len(items) < total,
	})
}

func (s *Service) memoryUsageDaily(w http.ResponseWriter, r *http.Request, ctx context.Context, pool *pgxpool.Pool) {
	q := r.URL.Query()
	where := []string{"1=1"}
	args := []any{}
	if day := strings.TrimSpace(q.Get("day")); day != "" {
		args = append(args, day)
		where = append(where, fmt.Sprintf("day = $%d::date", len(args)))
	}
	if file := strings.TrimSpace(q.Get("file")); file != "" {
		args = append(args, file)
		where = append(where, fmt.Sprintf("file = $%d", len(args)))
	}
	limit := gateway.IntQuery(r, "limit", 500)
	if limit < 1 || limit > 2000 {
		limit = 500
	}
	args = append(args, limit)
	sql := fmt.Sprintf(`select day::text, file, tool, hits from ai.memory_usage_daily where %s
order by day desc, file limit $%d`, strings.Join(where, " and "), len(args))
	rows, err := pool.Query(ctx, sql, args...)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	defer rows.Close()
	items := []map[string]any{}
	for rows.Next() {
		var day, file, tool string
		var hits int64
		if err := rows.Scan(&day, &file, &tool, &hits); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
			return
		}
		items = append(items, map[string]any{"day": day, "file": file, "tool": tool, "hits": hits})
	}
	gateway.OK(w, map[string]any{"items": items, "count": len(items), "daily": true})
}

func (s *Service) gateEventsDaily(w http.ResponseWriter, r *http.Request, ctx context.Context, pool *pgxpool.Pool) {
	q := r.URL.Query()
	where := []string{"1=1"}
	args := []any{}
	if day := strings.TrimSpace(q.Get("day")); day != "" {
		args = append(args, day)
		where = append(where, fmt.Sprintf("day = $%d::date", len(args)))
	}
	if kind := strings.TrimSpace(q.Get("kind")); kind != "" {
		args = append(args, kind)
		where = append(where, fmt.Sprintf("kind = $%d", len(args)))
	}
	if tool := strings.TrimSpace(q.Get("tool")); tool != "" {
		args = append(args, tool)
		where = append(where, fmt.Sprintf("tool = $%d", len(args)))
	}
	limit := gateway.IntQuery(r, "limit", 500)
	if limit < 1 || limit > 2000 {
		limit = 500
	}
	args = append(args, limit)
	sql := fmt.Sprintf(`select day::text, kind, tool, denies from ai.gate_events_daily where %s
order by day desc, denies desc limit $%d`, strings.Join(where, " and "), len(args))
	rows, err := pool.Query(ctx, sql, args...)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
		return
	}
	defer rows.Close()
	items := []map[string]any{}
	for rows.Next() {
		var day, kind, tool string
		var denies int64
		if err := rows.Scan(&day, &kind, &tool, &denies); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "query-failed", err.Error())
			return
		}
		items = append(items, map[string]any{"day": day, "kind": kind, "tool": tool, "denies": denies})
	}
	gateway.OK(w, map[string]any{"items": items, "count": len(items), "daily": true})
}

// Rollup 把超过保留期的原始流水并入日汇总并删除原行；同一天重跑覆盖汇总，不重复累加。
func (s *Service) Rollup(ctx context.Context, retainDays int) (map[string]any, error) {
	if retainDays <= 0 {
		retainDays = 7
	}
	pool, err := s.pool(ctx)
	if err != nil {
		return nil, err
	}
	cutoffDate := time.Now().AddDate(0, 0, -retainDays).Format("2006-01-02")
	cutoffTS := time.Now().AddDate(0, 0, -retainDays)
	tx, err := pool.Begin(ctx)
	if err != nil {
		return nil, err
	}
	memTag, err := tx.Exec(ctx, `insert into ai.memory_usage_daily(day, file, tool, hits)
select at, file, tool, count(*)::bigint from ai.memory_usage where at < $1::date
group by at, file, tool
on conflict (day, file, tool) do update set hits=excluded.hits`, cutoffDate)
	if err != nil {
		_ = tx.Rollback(ctx)
		return nil, err
	}
	if _, err := tx.Exec(ctx, "delete from ai.memory_usage where at < $1::date", cutoffDate); err != nil {
		_ = tx.Rollback(ctx)
		return nil, err
	}
	gateTag, err := tx.Exec(ctx, `insert into ai.gate_events_daily(day, kind, tool, denies)
select recorded_at::date, kind, tool, count(*)::bigint from ai.gate_events where recorded_at < $1
group by 1, 2, 3
on conflict (day, kind, tool) do update set denies=excluded.denies`, cutoffTS)
	if err != nil {
		_ = tx.Rollback(ctx)
		return nil, err
	}
	if _, err := tx.Exec(ctx, "delete from ai.gate_events where recorded_at < $1", cutoffTS); err != nil {
		_ = tx.Rollback(ctx)
		return nil, err
	}
	if err := tx.Commit(ctx); err != nil {
		return nil, err
	}
	return map[string]any{
		"memoryRolled": memTag.RowsAffected(), "gateRolled": gateTag.RowsAffected(),
		"retainDays": retainDays, "cutoff": cutoffDate,
	}, nil
}

func (s *Service) handleRollup(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()
	res, err := s.Rollup(ctx, gateway.IntQuery(r, "retainDays", 7))
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "rollup-failed", err.Error())
		return
	}
	gateway.OK(w, res)
}
