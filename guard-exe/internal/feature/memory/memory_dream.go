package memory

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

// 夜间整理参数沿用旧 dream 口径：单夜最多合并 6 簇、相关互指 12 对、候选复核 4 对，
// 同篇文档最多同时出现在 2 对候选里，失败或判不合并的候选 30 天内不再重复送审。
const (
	DreamDailyMergeCap      = 6
	DreamDailyRelatedCap    = 12
	DreamCandidatePairs     = 4
	DreamRejectDays         = 30
	DreamReflectionDays     = 7
	DreamRelatedSharedMin   = 20
	DreamMergeSharedMin     = 10
	DreamMergeMaxRunes      = 6000
	DreamTurnTimeout        = 1200 * time.Second
	DreamReflectionMaxRunes = 800
)

var dreamMu sync.Mutex

type DreamAI interface {
	OpenDedicatedSession(text, provider, model string) (string, error)
	WaitTurn(ctx context.Context, sid string) (bool, string)
	AbortSession(sid string)
	DeleteSessionViaServe(sid string) bool
	AssistantText(sid string) string
}

// SetDreamAI 注入夜间整理用的只读模型会话入口。
func (s *Service) SetDreamAI(ai DreamAI, models []string) {
	s.dreamMu.Lock()
	defer s.dreamMu.Unlock()
	s.dreamAI = ai
	s.dreamModels = append([]string(nil), models...)
}

type dreamState struct {
	Day            string            `json:"day"`
	Merged         int               `json:"merged"`
	Related        int               `json:"related"`
	ReadmeFixed    int               `json:"readmeFixed"`
	Rejected       map[string]string `json:"rejected,omitempty"`
	ReflectionDate string            `json:"reflectionDate,omitempty"`
	Reflection     string            `json:"reflection,omitempty"`
	LastRunAt      string            `json:"lastRunAt,omitempty"`
	LastResult     string            `json:"lastResult,omitempty"`
}

func (s *Service) dreamStatePath() string {
	return filepath.Join(s.stateRoot(), "memory-dream-state.json")
}

func (s *Service) loadDreamState(today string) dreamState {
	st := dreamState{Day: today}
	if raw, err := os.ReadFile(s.dreamStatePath()); err == nil {
		_ = json.Unmarshal(raw, &st)
	}
	if st.Rejected == nil {
		st.Rejected = map[string]string{}
	}
	if st.Day != today {
		// 跨天只保留跨日有效的反思与拒绝缓存，日计数清零；同日重跑累计。
		st.Day = today
		st.Merged, st.Related, st.ReadmeFixed = 0, 0, 0
	}
	return st
}

func (s *Service) saveDreamState(st dreamState) {
	_ = kernel.WriteJSONAtomic(s.dreamStatePath(), st, 0o644)
}

func futureDay(today string, days int) string {
	t, err := time.ParseInLocation("2006-01-02", today, time.Local)
	if err != nil {
		return today
	}
	return t.AddDate(0, 0, days).Format("2006-01-02")
}

func daysBetween(from, to string) int {
	a, err1 := time.ParseInLocation("2006-01-02", validDay(from), time.Local)
	b, err2 := time.ParseInLocation("2006-01-02", validDay(to), time.Local)
	if err1 != nil || err2 != nil {
		return 1 << 30
	}
	return int(b.Sub(a).Hours() / 24)
}

func dreamPairKey(a, b string) string {
	if a > b {
		a, b = b, a
	}
	return a + "|" + b
}

func dreamShingles(text string) map[string]bool {
	var b strings.Builder
	for _, r := range strings.ToLower(text) {
		if (r >= 'a' && r <= 'z') || (r >= '0' && r <= '9') || (r >= 0x4e00 && r <= 0x9fff) {
			b.WriteRune(r)
		}
	}
	r := []rune(b.String())
	if len(r) == 0 {
		return map[string]bool{}
	}
	if len(r) == 1 {
		return map[string]bool{string(r): true}
	}
	out := make(map[string]bool, len(r)-1)
	for i := 0; i+1 < len(r); i++ {
		out[string(r[i:i+2])] = true
	}
	return out
}

type dreamPair struct {
	A, B   string
	Shared int
	Jacc   float64
}

type dreamAudit struct {
	docs    map[string]doc
	ordered []doc
	pairs   []dreamPair
	related []dreamPair
	missing []string
	readme  string
}

func dreamMergeEligible(d doc, checkType bool) bool {
	if d.layer == "archive" || d.layer == "core" || d.pinned {
		return false
	}
	if checkType && d.typ == "user" {
		return false
	}
	return true
}

func (s *Service) buildDreamAudit() dreamAudit {
	docs, _ := s.loadDocs()
	audit := dreamAudit{docs: map[string]doc{}, readme: readFileOrEmpty(filepath.Join(s.root, "README.md"))}
	for _, d := range docs {
		if d.file == "README.md" {
			continue
		}
		audit.docs[d.file] = d
		if d.layer != "archive" {
			audit.ordered = append(audit.ordered, d)
		}
	}
	sort.SliceStable(audit.ordered, func(i, j int) bool { return audit.ordered[i].file < audit.ordered[j].file })
	for _, d := range audit.ordered {
		if !strings.Contains(audit.readme, "]("+d.file+")") {
			audit.missing = append(audit.missing, d.file)
		}
	}

	type item struct {
		file string
		all  map[string]bool
		rare map[string]bool
	}
	df := map[string]int{}
	var items []item
	shingleCache := map[string]map[string]bool{}
	for _, d := range audit.ordered {
		if !dreamMergeEligible(d, true) {
			continue
		}
		sh := dreamShingles(d.desc + " " + strings.Join(d.aliases, " ") + " " + d.body)
		shingleCache[d.file] = sh
		for t := range sh {
			df[t]++
		}
		items = append(items, item{file: d.file, all: sh})
	}
	if len(items) < 2 {
		return audit
	}
	stopLimit := len(items) / 5
	if stopLimit < 6 {
		stopLimit = 6
	}
	rareAll := map[string]bool{}
	for t, n := range df {
		if n >= 2 && n <= 4 {
			rareAll[t] = true
		}
	}
	rare := map[string]map[string]bool{}
	filtered := map[string]map[string]bool{}
	for _, it := range items {
		rr := map[string]bool{}
		ff := map[string]bool{}
		for t := range it.all {
			if rareAll[t] {
				rr[t] = true
			}
			if df[t] <= stopLimit {
				ff[t] = true
			}
		}
		rare[it.file] = rr
		filtered[it.file] = ff
	}
	for i := 0; i < len(items); i++ {
		for j := i + 1; j < len(items); j++ {
			fa, fb := items[i].file, items[j].file
			shared := 0
			ra, rb := rare[fa], rare[fb]
			if len(ra) > len(rb) {
				ra, rb = rb, ra
			}
			for t := range ra {
				if rb[t] {
					shared++
				}
			}
			if shared < DreamMergeSharedMin {
				continue
			}
			aa, bb := filtered[fa], filtered[fb]
			inter := 0
			if len(aa) > len(bb) {
				aa, bb = bb, aa
			}
			for t := range aa {
				if bb[t] {
					inter++
				}
			}
			union := len(filtered[fa]) + len(filtered[fb]) - inter
			jacc := 0.0
			if union > 0 {
				jacc = float64(inter) / float64(union)
			}
			p := dreamPair{A: fa, B: fb, Shared: shared, Jacc: jacc}
			if shared >= DreamRelatedSharedMin {
				audit.related = append(audit.related, p)
			}
			da, db := audit.docs[fa], audit.docs[fb]
			if len([]rune(da.body)) <= DreamMergeMaxRunes && len([]rune(db.body)) <= DreamMergeMaxRunes {
				audit.pairs = append(audit.pairs, p)
			}
		}
	}
	sort.SliceStable(audit.pairs, func(i, j int) bool {
		if audit.pairs[i].Shared != audit.pairs[j].Shared {
			return audit.pairs[i].Shared > audit.pairs[j].Shared
		}
		if audit.pairs[i].Jacc != audit.pairs[j].Jacc {
			return audit.pairs[i].Jacc > audit.pairs[j].Jacc
		}
		return audit.pairs[i].A+"|"+audit.pairs[i].B < audit.pairs[j].A+"|"+audit.pairs[j].B
	})
	sort.SliceStable(audit.related, func(i, j int) bool {
		if audit.related[i].Shared != audit.related[j].Shared {
			return audit.related[i].Shared > audit.related[j].Shared
		}
		return audit.related[i].A+"|"+audit.related[i].B < audit.related[j].A+"|"+audit.related[j].B
	})
	return audit
}

func dreamPairText(p dreamPair, docs map[string]doc, bodyLimit int) string {
	block := func(file string) string {
		d := docs[file]
		body := d.body
		if bodyLimit > 0 {
			r := []rune(body)
			if len(r) > bodyLimit {
				body = string(r[:bodyLimit]) + "\n…（截断）"
			}
		}
		return fmt.Sprintf("### 文件：%s\n摘要：%s\n正文：\n%s", d.file, d.desc, strings.TrimSpace(body))
	}
	return fmt.Sprintf("- 候选对 %s ↔ %s（稀有词共现 %d）\n%s\n%s", p.A, p.B, p.Shared, block(p.A), block(p.B))
}

func buildDreamMergePrompt(pairs []dreamPair, docs map[string]doc, aiFree bool) string {
	var b strings.Builder
	b.WriteString("你是记忆库夜间合并审校器。只判断下面每一对候选文件是否在说同一件可合并的事。\n")
	b.WriteString("规则：不确定就判不合并；只有明确重复/同一知识才合并。合并时 target 必须选信息更全且文件名在候选对内，sources 是候选对中其余要删除的文件名。\n")
	b.WriteString("合并后的 description ≤80 字；body 必须是合并后的完整 Markdown 正文，保留原有的 <!-- claim: ... --> 注释行、**Why:**、**How to apply:**、列表与所有独有信息，不要丢内容，不要加解释。\n")
	b.WriteString("只输出严格 JSON，不要 Markdown 代码块、不要调任何工具、不要改任何文件：\n")
	b.WriteString(`{"actions":[{"pair":1,"merge":false},{"pair":2,"merge":true,"target":"a.md","sources":["b.md"],"description":"一句话摘要","body":"完整正文"}]}` + "\n\n")
	for i, p := range pairs {
		b.WriteString(fmt.Sprintf("## 候选 %d\n", i+1))
		b.WriteString(dreamPairText(p, docs, 0))
		b.WriteString("\n\n")
	}
	return b.String()
}

func extractJSONObject(text string) string {
	text = strings.TrimSpace(text)
	if i := strings.Index(text, "```"); i >= 0 {
		rest := text[i+3:]
		if j := strings.Index(rest, "\n"); j >= 0 {
			rest = rest[j+1:]
		}
		if k := strings.Index(rest, "```"); k >= 0 {
			rest = rest[:k]
		}
		text = strings.TrimSpace(rest)
	}
	start := strings.Index(text, "{")
	end := strings.LastIndex(text, "}")
	if start >= 0 && end > start {
		return text[start : end+1]
	}
	return text
}

type dreamAction struct {
	Pair        int      `json:"pair"`
	Merge       bool     `json:"merge"`
	Target      string   `json:"target"`
	Sources     []string `json:"sources"`
	Description string   `json:"description"`
	Body        string   `json:"body"`
}

func parseDreamActions(text string) ([]dreamAction, error) {
	raw := extractJSONObject(text)
	if raw == "" {
		return nil, errors.New("模型没有返回内容")
	}
	var doc struct {
		Actions []dreamAction `json:"actions"`
	}
	if err := json.Unmarshal([]byte(raw), &doc); err != nil {
		return nil, err
	}
	return doc.Actions, nil
}

func (s *Service) dreamAIAndModels() (DreamAI, []string) {
	s.dreamMu.Lock()
	defer s.dreamMu.Unlock()
	return s.dreamAI, append([]string(nil), s.dreamModels...)
}

func (s *Service) askDreamModel(ctx context.Context, prompt string) (string, error) {
	ai, models := s.dreamAIAndModels()
	if ai == nil {
		return "", errors.New("夜间整理模型入口未配置")
	}
	if len(models) == 0 {
		return "", errors.New("夜间整理模型清单为空")
	}
	var attempts []string
	for _, spec := range models {
		provider, model, _ := strings.Cut(spec, "/")
		sid, err := ai.OpenDedicatedSession(prompt, provider, model)
		if err != nil {
			attempts = append(attempts, fmt.Sprintf("%s(%v)", spec, err))
			continue
		}
		wctx, cancel := context.WithTimeout(ctx, DreamTurnTimeout)
		ok, detail := ai.WaitTurn(wctx, sid)
		cancel()
		if ok {
			text := ai.AssistantText(sid)
			_ = ai.DeleteSessionViaServe(sid)
			if strings.TrimSpace(text) == "" {
				return "", errors.New("模型返回为空")
			}
			return text, nil
		}
		attempts = append(attempts, fmt.Sprintf("%s(%s)", spec, detail))
		ai.AbortSession(sid)
		_ = ai.DeleteSessionViaServe(sid)
	}
	return "", errors.New("模型尝试失败：" + strings.Join(attempts, "；"))
}

type dreamAuditView struct {
	OK             bool              `json:"ok"`
	Day            string            `json:"day"`
	Capacity       map[string]any    `json:"capacity"`
	Daily          map[string]any    `json:"daily"`
	CandidatePairs []map[string]any  `json:"candidatePairs"`
	PendingRelated []map[string]any  `json:"pendingRelated"`
	MissingReadme  []string          `json:"missingReadme"`
	Rejected       map[string]string `json:"rejected,omitempty"`
	ReflectionDate string            `json:"reflectionDate,omitempty"`
	Reflection     string            `json:"reflection,omitempty"`
}

func (s *Service) selectDreamCandidates(a dreamAudit, st dreamState, today string) []dreamPair {
	var out []dreamPair
	appear := map[string]int{}
	for _, p := range a.pairs {
		if p.A == p.B {
			continue
		}
		if until := st.Rejected[dreamPairKey(p.A, p.B)]; until != "" && until > today {
			continue
		}
		if appear[p.A] >= 2 || appear[p.B] >= 2 {
			continue
		}
		out = append(out, p)
		appear[p.A]++
		appear[p.B]++
		if len(out) >= DreamCandidatePairs {
			break
		}
	}
	return out
}

func (s *Service) dreamAuditReport() dreamAuditView {
	now := time.Now()
	today := now.Format("2006-01-02")
	st := s.loadDreamState(today)
	a := s.buildDreamAudit()
	live, claims, arch := liveTotals(func() []doc {
		var ds []doc
		for _, d := range a.docs {
			ds = append(ds, d)
		}
		return ds
	}())
	pairs := s.selectDreamCandidates(a, st, today)

	candidates := make([]map[string]any, 0, len(pairs))
	for _, p := range pairs {
		candidates = append(candidates, map[string]any{"a": p.A, "b": p.B, "shared": p.Shared, "jaccard": p.Jacc})
	}
	pendingRelated := make([]map[string]any, 0)
	relatedRoom := DreamDailyRelatedCap - st.Related
	for _, p := range a.related {
		if relatedRoom <= 0 {
			break
		}
		da, db := a.docs[p.A], a.docs[p.B]
		if hasRelated(da, p.B) && hasRelated(db, p.A) {
			continue
		}
		if len(da.related) >= 12 || len(db.related) >= 12 {
			continue
		}
		pendingRelated = append(pendingRelated, map[string]any{"a": p.A, "b": p.B, "shared": p.Shared})
		relatedRoom--
	}
	missing := a.missing
	if missing == nil {
		missing = []string{}
	}
	return dreamAuditView{
		OK:  true,
		Day: today,
		Capacity: map[string]any{
			"liveDocs": live, "liveClaims": claims, "archiveDocs": arch, "maxDocs": maxLiveDocs,
		},
		Daily: map[string]any{
			"merged": st.Merged, "mergeCap": DreamDailyMergeCap,
			"related": st.Related, "relatedCap": DreamDailyRelatedCap,
			"readmeFixed": st.ReadmeFixed, "lastRunAt": st.LastRunAt, "lastResult": st.LastResult,
		},
		CandidatePairs: candidates,
		PendingRelated: pendingRelated,
		MissingReadme:  missing,
		Rejected:       st.Rejected,
		ReflectionDate: st.ReflectionDate,
		Reflection:     st.Reflection,
	}
}

func hasRelated(d doc, file string) bool {
	for _, r := range d.related {
		if r == file {
			return true
		}
	}
	return false
}

// applyDreamRelated 给同主题文档互加 related；只改 frontmatter，不动 updated。
func (s *Service) applyDreamRelated(a dreamAudit, st *dreamState, today string) (added []map[string]string, failures []string) {
	room := DreamDailyRelatedCap - st.Related
	if room <= 0 {
		return nil, nil
	}
	related := map[string][]string{}
	for file, d := range a.docs {
		related[file] = append([]string(nil), d.related...)
	}
	contains := func(list []string, v string) bool {
		for _, x := range list {
			if x == v {
				return true
			}
		}
		return false
	}
	writeRelated := func(file string) error {
		d, ok := a.docs[file]
		if !ok {
			return errors.New("文件不存在")
		}
		raw, err := os.ReadFile(d.path)
		if err != nil {
			return err
		}
		out, err := patchDocFrontmatter(string(raw), map[string]string{"related": strings.Join(related[file], ", ")}, nil)
		if err != nil {
			return err
		}
		if err := os.WriteFile(d.path, []byte(out), 0o644); err != nil {
			return err
		}
		a.docs[file] = d
		return nil
	}
	for _, p := range a.related {
		if room <= 0 {
			break
		}
		if _, ok := a.docs[p.A]; !ok {
			continue
		}
		if _, ok := a.docs[p.B]; !ok {
			continue
		}
		if contains(related[p.A], p.B) && contains(related[p.B], p.A) {
			continue
		}
		if len(related[p.A]) >= 12 || len(related[p.B]) >= 12 {
			continue
		}
		if !contains(related[p.A], p.B) {
			related[p.A] = append(related[p.A], p.B)
		}
		if !contains(related[p.B], p.A) {
			related[p.B] = append(related[p.B], p.A)
		}
		if err := writeRelated(p.A); err != nil {
			failures = append(failures, p.A+"："+err.Error())
			continue
		}
		if err := writeRelated(p.B); err != nil {
			failures = append(failures, p.B+"："+err.Error())
			continue
		}
		added = append(added, map[string]string{"a": p.A, "b": p.B})
		st.Related++
		room--
	}
	return added, failures
}

func (s *Service) applyDreamReadmeFixes(a dreamAudit, st *dreamState) (fixed []string, failures []string) {
	if len(a.missing) == 0 {
		return nil, nil
	}
	readme := a.readme
	if strings.TrimSpace(readme) == "" {
		readme = "# memory/README.md\n"
	}
	changed := false
	for _, file := range a.missing {
		d, ok := a.docs[file]
		if !ok {
			continue
		}
		label := d.desc
		if r := []rune(label); len(r) > 40 {
			label = string(r[:40])
		}
		after, registered, err := readmeRegister(readme, file, label, "")
		if err != nil {
			failures = append(failures, file+"："+err.Error())
			continue
		}
		if registered {
			readme = after
			changed = true
			fixed = append(fixed, file)
			st.ReadmeFixed++
		}
	}
	if changed {
		if err := os.WriteFile(filepath.Join(s.root, "README.md"), []byte(readme), 0o644); err != nil {
			failures = append(failures, "README.md："+err.Error())
		}
	}
	return fixed, failures
}

func normalizeDreamActionTarget(action dreamAction, allowed []string) (string, []string, bool) {
	okFile := map[string]bool{}
	for _, f := range allowed {
		okFile[f] = true
	}
	target := strings.TrimSpace(action.Target)
	if !okFile[target] {
		return "", nil, false
	}
	var sources []string
	seen := map[string]bool{target: true}
	for _, s := range action.Sources {
		s = strings.TrimSpace(s)
		if s == "" || seen[s] || !okFile[s] {
			continue
		}
		seen[s] = true
		sources = append(sources, s)
	}
	if len(sources) == 0 {
		return "", nil, false
	}
	return target, sources, true
}

func (s *Service) applyDreamMerges(actions []dreamAction, candidates []dreamPair, st *dreamState, today string) (merged []map[string]any, failures []string) {
	pairFiles := map[int][]string{}
	for i, p := range candidates {
		pairFiles[i+1] = []string{p.A, p.B}
	}
	// 重新加载文档，避免模型思考期间有其它写入。
	docs, _ := s.loadDocs()
	cur := map[string]doc{}
	for _, d := range docs {
		cur[d.file] = d
	}
	for _, act := range actions {
		if !act.Merge {
			keyFiles, ok := pairFiles[act.Pair]
			if ok {
				st.Rejected[dreamPairKey(keyFiles[0], keyFiles[1])] = futureDay(today, DreamRejectDays)
			}
			continue
		}
		if st.Merged >= DreamDailyMergeCap {
			break
		}
		allowed, ok := pairFiles[act.Pair]
		if !ok {
			failures = append(failures, fmt.Sprintf("候选 %d 不存在", act.Pair))
			continue
		}
		target, sources, ok := normalizeDreamActionTarget(act, allowed)
		if !ok {
			st.Rejected[dreamPairKey(allowed[0], allowed[1])] = futureDay(today, DreamRejectDays)
			failures = append(failures, fmt.Sprintf("候选 %d 返回的目标/来源不合法", act.Pair))
			continue
		}
		allThere := true
		for _, f := range append([]string{target}, sources...) {
			d, exists := cur[f]
			if !exists || d.layer == "archive" || !dreamMergeEligible(d, true) {
				allThere = false
				break
			}
		}
		if !allThere {
			continue
		}
		desc := strings.TrimSpace(act.Description)
		body := strings.TrimSpace(act.Body)
		if desc == "" || body == "" {
			failures = append(failures, fmt.Sprintf("候选 %d 缺少合并摘要或正文", act.Pair))
			continue
		}
		td := cur[target]
		payload := map[string]any{
			"file": target, "mode": "upsert", "description": desc, "body": body,
			"type": td.typ, "lenient": true, "allowDuplicate": true,
		}
		if _, merr := s.writeMemory(payload); merr != nil {
			failures = append(failures, fmt.Sprintf("合并写入 %s 失败：%s（来源未删）", target, merr.message))
			continue
		}
		retired := []string{}
		for _, src := range sources {
			if _, merr := s.retireMemory(s.root, src, ""); merr != nil {
				failures = append(failures, fmt.Sprintf("合并后退役 %s 失败：%s", src, merr.message))
				continue
			}
			retired = append(retired, src)
			delete(cur, src)
		}
		if len(retired) > 0 {
			st.Merged++
			merged = append(merged, map[string]any{
				"target": target, "retired": retired, "pair": act.Pair,
				"description": desc,
			})
			if nd, err := loadSingleDocForDream(s, target); err == nil {
				cur[target] = nd
			}
		}
	}
	return merged, failures
}

func loadSingleDocForDream(s *Service, file string) (doc, error) {
	docs, err := s.loadDocs()
	if err != nil {
		return doc{}, err
	}
	for _, d := range docs {
		if d.file == file {
			return d, nil
		}
	}
	return doc{}, errors.New("not found")
}

func buildDreamReflectionPrompt(a dreamAudit, today string) string {
	var recent []string
	cut := dayCutoff(today, 7)
	for _, doc := range a.ordered {
		last := doc.updated
		if last == "" {
			last = doc.created
		}
		if last != "" && last >= cut {
			recent = append(recent, fmt.Sprintf("- %s：%s", doc.file, doc.desc))
		}
	}
	sort.Strings(recent)
	if len(recent) > 40 {
		recent = recent[len(recent)-40:]
	}
	live := len(a.ordered)
	var b strings.Builder
	b.WriteString("你是记忆库夜间巡检员。只读反思，不要调用工具，不要修改任何文件。\n")
	b.WriteString(fmt.Sprintf("当前现行记忆 %d 篇。\n最近 7 天新增或更新的记忆摘要：\n%s\n\n", live, strings.Join(recent, "\n")))
	b.WriteString("请用 200 字以内写：有没有明显重复/冲突风险、值得合并或淘汰的主题、结构上该注意什么；没有就直说没有。只输出反思正文。")
	return b.String()
}

// RunDream 执行一轮夜间记忆整理：机械修 README、同主题 related 互指、模型复核重复候选并合并、每 7 天反思。
func (s *Service) RunDream(ctx context.Context) map[string]any {
	dreamMu.Lock()
	defer dreamMu.Unlock()
	if ctx == nil {
		ctx = context.Background()
	}
	now := time.Now()
	today := now.Format("2006-01-02")
	st := s.loadDreamState(today)
	failures := []string{}
	readmeFixed := []string{}
	relatedAdded := []map[string]string{}
	var merged []map[string]any
	reflectionUpdated := false

	// 阶段一：机械修正与同主题 related 互指。
	writeMu.Lock()
	a := s.buildDreamAudit()
	if fixed, fails := s.applyDreamReadmeFixes(a, &st); len(fixed) > 0 || len(fails) > 0 {
		readmeFixed = fixed
		failures = append(failures, fails...)
	}
	if adds, fails := s.applyDreamRelated(a, &st, today); len(adds) > 0 || len(fails) > 0 {
		relatedAdded = adds
		failures = append(failures, fails...)
	}
	writeMu.Unlock()

	// 阶段二：候选对送模型复核，模型思考期间不持写锁。
	candidates := []dreamPair{}
	if st.Merged < DreamDailyMergeCap {
		candidates = s.selectDreamCandidates(a, st, today)
	}
	if len(candidates) > 0 {
		if ai, _ := s.dreamAIAndModels(); ai != nil {
			prompt := buildDreamMergePrompt(candidates, a.docs, false)
			if text, err := s.askDreamModel(ctx, prompt); err != nil {
				failures = append(failures, "模型复核失败："+err.Error())
			} else if actions, err := parseDreamActions(text); err != nil {
				failures = append(failures, "模型合并计划解析失败："+err.Error())
			} else {
				writeMu.Lock()
				m, fails := s.applyDreamMerges(actions, candidates, &st, today)
				merged = m
				failures = append(failures, fails...)
				writeMu.Unlock()
			}
		} else {
			failures = append(failures, "夜间整理模型入口未配置")
		}
	}

	// 阶段三：每 7 天一次只读反思；失败不推进日期。
	if st.ReflectionDate == "" || daysBetween(st.ReflectionDate, today) >= DreamReflectionDays {
		if ai, _ := s.dreamAIAndModels(); ai != nil {
			// 用最新文档口径来生成反思输入。
			writeMu.Lock()
			fresh := s.buildDreamAudit()
			writeMu.Unlock()
			if text, err := s.askDreamModel(ctx, buildDreamReflectionPrompt(fresh, today)); err != nil {
				failures = append(failures, "反思失败："+err.Error())
			} else {
				text = strings.TrimSpace(text)
				if r := []rune(text); len(r) > DreamReflectionMaxRunes {
					text = string(r[:DreamReflectionMaxRunes])
				}
				st.ReflectionDate = today
				st.Reflection = text
				reflectionUpdated = true
			}
		}
	}

	// 清理过期拒绝缓存。
	for k, until := range st.Rejected {
		if until != "" && until <= today {
			delete(st.Rejected, k)
		}
	}
	// 汇总结果并落盘；同日重跑沿用累计计数。
	summary := fmt.Sprintf("合并 %d 簇、相关互指 %d 对、补登记 %d 篇",
		len(merged), len(relatedAdded), len(readmeFixed))
	if reflectionUpdated {
		summary += "、已写反思"
	}
	if len(failures) > 0 {
		summary += fmt.Sprintf("；失败 %d 项", len(failures))
	}
	st.Day = today
	st.LastRunAt = now.Format(time.RFC3339)
	st.LastResult = summary
	s.saveDreamState(st)

	// 返回累计计数与本次动作。
	stateNow := s.loadDreamState(today)
	capacity := s.dreamAuditReport().Capacity
	return map[string]any{
		"ok":           len(failures) == 0,
		"date":         today,
		"result":       summary,
		"merged":       merged,
		"relatedAdded": relatedAdded,
		"readmeFixed":  readmeFixed,
		"reflection":   st.Reflection,
		"failures":     failures,
		"daily": map[string]any{
			"merged": stateNow.Merged, "mergeCap": DreamDailyMergeCap,
			"related": stateNow.Related, "relatedCap": DreamDailyRelatedCap,
			"readmeFixed": stateNow.ReadmeFixed,
		},
		"capacity": capacity,
	}
}

func (s *Service) handleDreamAudit(w http.ResponseWriter, r *http.Request) {
	gateway.WriteJSON(w, http.StatusOK, s.dreamAuditReport())
}

func (s *Service) handleDreamRun(w http.ResponseWriter, r *http.Request) {
	gateway.OK(w, s.RunDream(r.Context()))
}
