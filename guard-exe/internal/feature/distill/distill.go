// Package distill ports the nightly OpenCode session distillation job.
// Mechanical actions (session DB, ledger, memory counts) are delegated through Ops.
package distill

import (
	"context"
	"fmt"
	"os"
	"sort"
	"strings"
	"time"
)

const (
	TurnTimeout      = 2400 * time.Second
	DistillAfterDays = 1
	DeleteAfterDays  = 2
	waitInterval     = 2 * time.Second
)

const promptHead = "治理性任务：把下面 {count} 条 OpenCode 历史会话提炼成长期记忆。" +
	"先调 skill 工具加载技能 opencode-session-distill 并严格照它执行；" +
	"加载不到该技能时，按本条消息里给的流程做（两者等价）。\n\n" +
	"本条消息只做提炼与落账，**不要自己删除任何会话**：删除由守护在台账核对后统一执行。\n" +
	"清单已筛掉已提炼的会话；台账里留有早于会话更新时间的旧条目不算已提炼，清单内每条都要重新提炼并重新落账刷新时间。\n\n" +
	"正文不在本条消息里：逐条取 `curl \"{base}/v1/opencode/session/digest?sessionId=<id>&maxMessages=500\"`" +
	" 自己读；" +
	"读不到正文的会话不落台账、不判 0，在收尾汇报里点名，等守护下一班重试。\n\n"

const skillMissing = "提炼口径以技能 opencode-session-distill 为准：本次没能读到技能正文，" +
	"请先 `GET /v1/skill/opencode-session-distill` 取全文照它执行；" +
	"仍取不到就只落台账并在汇报里点名缺口，不要凭印象写记忆。\n\n"

const freePrompt = "\n\n最后用一句话汇报：提炼了哪些、记 0 条的是哪些、verify 是否全过、台账是否落齐。" +
	"不需要等任何指令，一次收尾即可。"

type Session struct {
	ID           string `json:"id"`
	Title        string `json:"title"`
	Layout       string `json:"layout"`
	CreatedAt    string `json:"createdAt"`
	UpdatedAt    string `json:"updatedAt"`
	TimeCreated  int64  `json:"timeCreated"`
	TimeUpdated  int64  `json:"timeUpdated"`
	MessageCount int    `json:"messageCount"`
}

type LedgerEntry struct {
	At string `json:"at"`
}

type Ops interface {
	ListSessions() ([]Session, error)
	Ledger() (map[string]LedgerEntry, error)
	PruneLedger(liveKeys []string) (pruned int, count int, err error)
	RemoveLedger(sessionIDs []string) (removed int, err error)
	DeleteSession(sessionID, layout string) (deleted bool, err error)
	LockedSessions() (map[string]bool, error)
	BusySessions() (map[string]bool, error)
	UpdatedMemoryToday() ([]string, error)
	CurrentMemoryCount() (int, error)
	OpenDedicated(prompt, provider, model string) (sessionID string, err error)
	WaitTurn(ctx context.Context, sessionID string) (ok bool, detail string)
	AbortSession(sessionID string)
}

type Config struct {
	Port        int
	Loopback    string
	Models      []string
	SkillBody   string
	Now         func() time.Time
	Logf        func(format string, args ...any)
	TurnTimeout time.Duration
}

type Engine struct {
	ops Ops
	cfg Config
}

func New(ops Ops, cfg Config) *Engine {
	if cfg.Loopback == "" {
		cfg.Loopback = os.Getenv("GUARD_LOOPBACK")
		if cfg.Loopback == "" {
			cfg.Loopback = "127.0.0.1"
		}
	}
	if len(cfg.Models) == 0 {
		cfg.Models = DefaultModels()
	}
	if cfg.Port == 0 {
		cfg.Port = 8888
	}
	if cfg.Now == nil {
		cfg.Now = time.Now
	}
	if cfg.TurnTimeout <= 0 {
		cfg.TurnTimeout = TurnTimeout
	}
	if cfg.Logf == nil {
		cfg.Logf = func(string, ...any) {}
	}
	return &Engine{ops: ops, cfg: cfg}
}

func DefaultModels() []string {
	raw := strings.TrimSpace(os.Getenv("GUARD_OPENCODE_DISTILL_MODELS"))
	if raw == "" {
		raw = "opencode-free/deepseek-v4.1-flash-free,opencode-go/deepseek-v4.1-flash,cmd/deepseek/deepseek-v4.1-flash"
	}
	out := []string{}
	for _, spec := range strings.Split(raw, ",") {
		if s := strings.TrimSpace(spec); s != "" {
			out = append(out, s)
		}
	}
	return out
}

// StripFrontmatter removes the leading YAML block from a SKILL.md body.
func StripFrontmatter(text string) string {
	if strings.HasPrefix(text, "---") {
		parts := strings.SplitN(text, "---", 3)
		if len(parts) == 3 {
			text = parts[2]
		}
	}
	return strings.TrimSpace(text)
}

func LedgerKey(sessionID string) string {
	sid := strings.TrimSpace(sessionID)
	if sid == "" {
		return ""
	}
	return "opencode-" + strings.ReplaceAll(sid, "_", "-")
}

func SessionFromLedgerKey(key string) string {
	k := strings.TrimSpace(key)
	if !strings.HasPrefix(k, "opencode-") {
		return ""
	}
	tail := strings.TrimPrefix(k, "opencode-")
	if strings.HasPrefix(tail, "ses-") {
		return "ses_" + strings.TrimPrefix(tail, "ses-")
	}
	return strings.ReplaceAll(tail, "-", "_")
}

func sessionDay(s Session) string {
	val := s.UpdatedAt
	if val == "" {
		val = s.CreatedAt
	}
	if len(val) >= 10 {
		return val[:10]
	}
	return val
}

func daysOld(day string, today time.Time) int {
	d, err := time.Parse("2006-01-02", day)
	if err != nil {
		return 0
	}
	t := time.Date(today.Year(), today.Month(), today.Day(), 0, 0, 0, 0, time.UTC)
	return int(t.Sub(d).Hours() / 24)
}

func ledgerCovered(s Session, ledger map[string]LedgerEntry) bool {
	key := LedgerKey(s.ID)
	entry := LedgerEntry{}
	found := false
	for _, k := range []string{key, "opencode-" + s.ID, s.ID} {
		if e, ok := ledger[k]; ok {
			entry = e
			found = true
			break
		}
	}
	if !found {
		return false
	}
	at := strings.TrimSpace(entry.At)
	updated := strings.TrimSpace(s.UpdatedAt)
	if at == "" || updated == "" {
		return true
	}
	atTime, okAt := parseLedgerTime(at)
	upTime, okUp := parseLedgerTime(updated)
	if okAt && okUp {
		return !atTime.Before(upTime)
	}
	return at >= updated
}

func parseLedgerTime(text string) (time.Time, bool) {
	for _, layout := range []string{time.RFC3339Nano, "2006-01-02T15:04:05.999999999"} {
		var (
			t   time.Time
			err error
		)
		if layout == time.RFC3339Nano {
			t, err = time.Parse(layout, text)
		} else {
			t, err = time.ParseInLocation(layout, text, time.Local)
		}
		if err == nil {
			return t, true
		}
	}
	return time.Time{}, false
}

func ledgerBySession(entries map[string]LedgerEntry) map[string]LedgerEntry {
	out := map[string]LedgerEntry{}
	keys := make([]string, 0, len(entries))
	for k := range entries {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	for _, key := range keys {
		sid := SessionFromLedgerKey(key)
		if sid == "" {
			continue
		}
		if _, exists := out[sid]; !exists {
			out[sid] = entries[key]
		}
	}
	return out
}

func dueDelete(sessions []Session, ledger map[string]LedgerEntry, today time.Time) []Session {
	out := []Session{}
	for _, s := range sessions {
		if ledgerCovered(s, ledger) && daysOld(sessionDay(s), today) >= DeleteAfterDays {
			out = append(out, s)
		}
	}
	return out
}

func buildPrompt(pending []Session, base, skillBody string) string {
	var b strings.Builder
	b.WriteString(strings.ReplaceAll(strings.ReplaceAll(promptHead, "{count}", fmt.Sprint(len(pending))), "{base}", base))
	if strings.TrimSpace(skillBody) != "" {
		b.WriteString("提炼口径（技能 opencode-session-distill 正文，运行时从 SKILL.md 读，与技能工具加载的是同一份）：\n")
		b.WriteString(skillBody)
		b.WriteString("\n\n")
	} else {
		b.WriteString(skillMissing)
	}
	b.WriteString(fmt.Sprintf("待处理会话清单（%d 条，每行一个会话 id）如下，每条都要落账；落账与查台账的写法照技能正文，不要自行改写 id。\n", len(pending)))
	for _, s := range pending {
		b.WriteString("- ")
		b.WriteString(s.ID)
		b.WriteString("\n")
	}
	b.WriteString(freePrompt)
	return b.String()
}

type deleteOutcome struct {
	deleted []string
	kept    []string
	skipped []map[string]any
}

func (e *Engine) deleteDone(sessions []Session) deleteOutcome {
	out := deleteOutcome{}
	locked, _ := e.ops.LockedSessions()
	busy, _ := e.ops.BusySessions()
	for _, s := range sessions {
		sid := s.ID
		if locked[sid] {
			out.kept = append(out.kept, sid)
			continue
		}
		if busy[sid] {
			out.skipped = append(out.skipped, map[string]any{"id": sid, "reason": "正在运行"})
			continue
		}
		deleted, err := e.ops.DeleteSession(sid, s.Layout)
		if err == nil && deleted {
			out.deleted = append(out.deleted, sid)
			continue
		}
		if e.sessionGone(sid) {
			out.deleted = append(out.deleted, sid)
			continue
		}
		reason := "删除失败"
		if err != nil {
			reason = err.Error()
			if r := []rune(reason); len(r) > 120 {
				reason = string(r[:120])
			}
		}
		out.skipped = append(out.skipped, map[string]any{"id": sid, "reason": reason})
	}
	return out
}

func (e *Engine) sessionGone(sid string) bool {
	sessions, err := e.ops.ListSessions()
	if err != nil {
		return false
	}
	for _, s := range sessions {
		if s.ID == sid {
			return false
		}
	}
	return true
}

func (e *Engine) hasProgress(todo []Session) bool {
	ledger, err := e.ops.Ledger()
	if err != nil {
		return false
	}
	m := ledgerBySession(ledger)
	for _, s := range todo {
		if ledgerCovered(s, m) {
			return true
		}
	}
	return false
}

func shortError(text string) string {
	r := []rune(strings.TrimSpace(text))
	if len(r) > 40 {
		return string(r[:40])
	}
	return string(r)
}

// RunOnce runs one nightly distillation pass. It returns ok=false when the pass
// is incomplete but still produces a human-readable summary.
func (e *Engine) RunOnce(ctx context.Context) (bool, string) {
	today := e.cfg.Now()
	sessions, err := e.ops.ListSessions()
	if err != nil {
		return false, "读取 OpenCode 会话清单失败：" + err.Error()
	}
	liveKeys := make([]string, 0, len(sessions))
	for _, s := range sessions {
		liveKeys = append(liveKeys, LedgerKey(s.ID))
	}
	if pruned, count, err := e.ops.PruneLedger(liveKeys); err != nil {
		e.cfg.Logf("opencode_distill 台账淘汰失败: %v", err)
	} else if pruned > 0 {
		e.cfg.Logf("opencode_distill 台账淘汰 %d 条无效条目（剩 %d）", pruned, count)
	}
	ledgerEntries, err := e.ops.Ledger()
	if err != nil {
		return false, "读取提炼台账失败：" + err.Error()
	}
	ledger := ledgerBySession(ledgerEntries)
	stale := []string{}
	for _, s := range sessions {
		if _, ok := ledger[s.ID]; ok && !ledgerCovered(s, ledger) {
			stale = append(stale, s.ID)
		}
	}
	if len(stale) > 0 {
		removed, err := e.ops.RemoveLedger(stale)
		if err != nil {
			e.cfg.Logf("opencode_distill 清理过期台账失败: %v", err)
		} else if removed > 0 {
			e.cfg.Logf("opencode_distill 清理 %d 条过期台账（会话已更新，需重新提炼）", removed)
		}
		for _, sid := range stale {
			delete(ledger, sid)
		}
	}

	todo := make([]Session, 0, len(sessions))
	for _, s := range sessions {
		if !ledgerCovered(s, ledger) {
			todo = append(todo, s)
		}
	}
	busy, _ := e.ops.BusySessions()
	filtered := todo[:0]
	for _, s := range todo {
		if !busy[s.ID] {
			filtered = append(filtered, s)
		}
	}
	todo = filtered

	fresh := []Session{}
	ready := todo[:0]
	for _, s := range todo {
		if daysOld(sessionDay(s), today) < DistillAfterDays {
			fresh = append(fresh, s)
		} else {
			ready = append(ready, s)
		}
	}
	todo = ready

	due := dueDelete(sessions, ledger, today)
	ok := true
	parts := []string{}
	if len(due) > 0 {
		res := e.deleteDone(due)
		if len(res.deleted) > 0 || len(res.kept) > 0 || len(res.skipped) > 0 {
			parts = append(parts, fmt.Sprintf("已提炼的 %d 条会话已删除", len(res.deleted)))
			if len(res.kept) > 0 {
				parts = append(parts, fmt.Sprintf("%d 条已锁定保留", len(res.kept)))
			}
			if len(res.skipped) > 0 {
				ok = false
				parts = append(parts, fmt.Sprintf("%d 条待删会话没删掉", len(res.skipped)))
			}
		}
	}
	if len(fresh) > 0 {
		parts = append(parts, fmt.Sprintf("%d 条今天的会话留到明晚提炼", len(fresh)))
	}
	if len(todo) == 0 {
		parts = append(parts, "精炼 0 条", "落档 0 条记忆")
		if count, err := e.ops.CurrentMemoryCount(); err != nil {
			ok = false
			parts = append(parts, "当前记忆计数失败("+err.Error()+")")
		} else {
			parts = append(parts, fmt.Sprintf("当前记忆 %d 条", count))
		}
		return ok, strings.Join(parts, "；")
	}

	base := fmt.Sprintf("http://%s:%d", e.cfg.Loopback, e.cfg.Port)
	prompt := buildPrompt(todo, base, e.cfg.SkillBody)
	sid := ""
	specUsed := ""
	attempts := []string{}
	turnOK := false
	turnDetail := "没有可用模型"
	for _, spec := range e.cfg.Models {
		provider, model, _ := strings.Cut(spec, "/")
		opened, err := e.ops.OpenDedicated(prompt, provider, model)
		if err != nil {
			attempts = append(attempts, fmt.Sprintf("%s(%s)", spec, shortError(err.Error())))
			continue
		}
		e.cfg.Logf("opencode_distill 开专用会话 %s（%s）：提炼 %d 条", opened, spec, len(todo))
		wctx, cancel := context.WithTimeout(ctx, e.cfg.TurnTimeout)
		turnOK, turnDetail = e.ops.WaitTurn(wctx, opened)
		cancel()
		e.cfg.Logf("opencode_distill 专用会话收尾: ok=%v detail=%s model=%s", turnOK, turnDetail, spec)
		if turnOK {
			sid = opened
			specUsed = spec
			break
		}
		attempts = append(attempts, fmt.Sprintf("%s(%s)", spec, turnDetail))
		if e.hasProgress(todo) {
			sid = opened
			break
		}
		e.ops.AbortSession(opened)
		_, _ = e.ops.DeleteSession(opened, "")
		sid = ""
	}

	ledger2Entries, err := e.ops.Ledger()
	ledger2 := map[string]LedgerEntry{}
	if err == nil {
		ledger2 = ledgerBySession(ledger2Entries)
	}
	distilled := []string{}
	pendingKeep := []string{}
	for _, s := range todo {
		if ledgerCovered(s, ledger2) {
			distilled = append(distilled, s.ID)
		} else {
			pendingKeep = append(pendingKeep, s.ID)
		}
	}
	memoryFiles, memErr := e.ops.UpdatedMemoryToday()
	if memErr != nil {
		ok = false
	}

	procDeleted := 0
	if sid != "" {
		if !turnOK {
			e.ops.AbortSession(sid)
		}
		if deleted, err := e.ops.DeleteSession(sid, ""); err == nil && deleted {
			procDeleted = 1
		}
	}
	e.cfg.Logf("opencode_distill 本班提炼 %d 条、专用会话 %d 条", len(distilled), procDeleted)
	parts = append(parts, fmt.Sprintf("精炼 %d 条", len(distilled)))
	parts = append(parts, fmt.Sprintf("落档 %d 条记忆", len(memoryFiles)))
	if memErr != nil {
		parts = append(parts, "记忆计数失败("+memErr.Error()+")")
	}
	if count, err := e.ops.CurrentMemoryCount(); err != nil {
		ok = false
		parts = append(parts, "当前记忆计数失败("+err.Error()+")")
	} else {
		parts = append(parts, fmt.Sprintf("当前记忆 %d 条", count))
	}
	if specUsed != "" {
		parts = append(parts, "用 "+specUsed)
	}
	if len(attempts) > 0 {
		parts = append(parts, fmt.Sprintf("前 %d 档不可用（%s）", len(attempts), strings.Join(attempts, "/")))
	}
	if len(distilled) > 0 {
		parts = append(parts, fmt.Sprintf("%d 条原文明晚进归档", len(distilled)))
	}
	if len(pendingKeep) > 0 || !turnOK {
		ok = false
	}
	if !turnOK {
		parts = append(parts, fmt.Sprintf("收尾异常(%s)，%d 条原文保留", turnDetail, len(pendingKeep)))
	} else if len(pendingKeep) > 0 {
		parts = append(parts, fmt.Sprintf("%d 条还没提炼完，原文留到下一班", len(pendingKeep)))
	}
	return ok, strings.Join(parts, "；")
}
