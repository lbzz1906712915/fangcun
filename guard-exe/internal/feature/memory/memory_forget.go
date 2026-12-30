package memory

import (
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
)

// 自动遗忘参数（2026-12-17 用户口径）：未命中 90 天转 archive，archive 满 180 天 retire；
// 软水位 96 篇 / 320 条主张，超水位按最久未用淘汰；每晚最多归档 10 篇、退役 5 篇；新记忆宽限 7 天。
const (
	ForgetUnusedDays        = 90
	ForgetArchiveRetireDays = 180
	ForgetGraceDays         = 7
	SoftLiveDocs            = 96
	SoftLiveClaims          = 320
	DailyArchiveCap         = 10
	DailyRetireCap          = 5
)

var usageMu sync.Mutex

type forgetState struct {
	Date       string `json:"date"`
	Archived   int    `json:"archived"`
	Retired    int    `json:"retired"`
	Restored   int    `json:"restored"`
	LastRunAt  string `json:"lastRunAt,omitempty"`
	LastResult string `json:"lastResult,omitempty"`
}

func (s *Service) stateRoot() string {
	if strings.TrimSpace(s.stateDir) != "" {
		return s.stateDir
	}
	return kernelStateRoot()
}

func (s *Service) usageJSONLPath() string {
	return filepath.Join(s.stateRoot(), "memory-usage.jsonl")
}

func (s *Service) usageJSONPath() string {
	return filepath.Join(s.stateRoot(), "memory-usage.json")
}

func (s *Service) forgetStatePath() string {
	return filepath.Join(s.stateRoot(), "memory-forget-state.json")
}

func dayCutoff(today string, days int) string {
	t, err := time.ParseInLocation("2006-01-02", today, time.Local)
	if err != nil {
		return ""
	}
	return t.AddDate(0, 0, -days).Format("2006-01-02")
}

func validDay(v string) string {
	v = strings.TrimSpace(v)
	if len(v) > 10 {
		v = v[:10]
	}
	if len(v) != 10 {
		return ""
	}
	if _, err := time.ParseInLocation("2006-01-02", v, time.Local); err != nil {
		return ""
	}
	return v
}

func (s *Service) recordUsage(file, tool string) {
	file = strings.TrimSpace(file)
	if file == "" || file == "README.md" {
		return
	}
	usageMu.Lock()
	defer usageMu.Unlock()
	path := s.usageJSONLPath()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	if err != nil {
		return
	}
	defer f.Close()
	day := time.Now().Format("2006-01-02")
	line := map[string]string{"file": file, "at": day, "tool": tool}
	raw, err := json.Marshal(line)
	if err != nil {
		return
	}
	_, _ = f.Write(append(raw, '\n'))
}

func (s *Service) loadUsageLastHit() map[string]string {
	last := map[string]string{}
	usageMu.Lock()
	defer usageMu.Unlock()
	if raw, err := os.ReadFile(s.usageJSONLPath()); err == nil {
		for _, line := range strings.Split(string(raw), "\n") {
			line = strings.TrimSpace(line)
			if line == "" {
				continue
			}
			var e struct {
				File string `json:"file"`
				At   string `json:"at"`
			}
			if json.Unmarshal([]byte(line), &e) != nil {
				continue
			}
			if e.File == "" {
				continue
			}
			at := validDay(e.At)
			if at == "" {
				continue
			}
			if at > last[e.File] {
				last[e.File] = at
			}
		}
	}
	if raw, err := os.ReadFile(s.usageJSONPath()); err == nil {
		var m map[string]string
		if json.Unmarshal(raw, &m) == nil {
			for file, at := range m {
				at = validDay(at)
				if at != "" && at > last[file] {
					last[file] = at
				}
			}
		}
	}
	return last
}

func (s *Service) cleanupUsage(files ...string) {
	if len(files) == 0 {
		return
	}
	drop := map[string]bool{}
	for _, f := range files {
		if f != "" {
			drop[f] = true
		}
	}
	usageMu.Lock()
	defer usageMu.Unlock()
	if raw, err := os.ReadFile(s.usageJSONLPath()); err == nil {
		var kept []string
		for _, line := range strings.Split(string(raw), "\n") {
			line = strings.TrimSpace(line)
			if line == "" {
				continue
			}
			var e struct {
				File string `json:"file"`
			}
			if json.Unmarshal([]byte(line), &e) == nil && drop[e.File] {
				continue
			}
			kept = append(kept, line)
		}
		out := strings.Join(kept, "\n")
		if out != "" {
			out += "\n"
		}
		_ = os.WriteFile(s.usageJSONLPath(), []byte(out), 0o644)
	}
	if raw, err := os.ReadFile(s.usageJSONPath()); err == nil {
		var m map[string]string
		if json.Unmarshal(raw, &m) == nil {
			changed := false
			for f := range drop {
				if _, ok := m[f]; ok {
					delete(m, f)
					changed = true
				}
			}
			if changed {
				if b, err := json.MarshalIndent(m, "", "  "); err == nil {
					_ = os.WriteFile(s.usageJSONPath(), append(b, '\n'), 0o644)
				}
			}
		}
	}
}

func (s *Service) loadForgetState(today string) forgetState {
	st := forgetState{Date: today}
	if raw, err := os.ReadFile(s.forgetStatePath()); err == nil {
		_ = json.Unmarshal(raw, &st)
	}
	if st.Date != today {
		st = forgetState{Date: today}
	}
	if st.Archived < 0 {
		st.Archived = 0
	}
	if st.Retired < 0 {
		st.Retired = 0
	}
	return st
}

func (s *Service) saveForgetState(st forgetState) {
	_ = kernel.WriteJSONAtomic(s.forgetStatePath(), st, 0o644)
}

// patchDocFrontmatter 只改 frontmatter 指定字段，正文与其他字段保持原样。
func patchDocFrontmatter(raw string, updates map[string]string, removals []string) (string, error) {
	if !strings.HasPrefix(raw, "---\n") {
		return "", errors.New("missing frontmatter")
	}
	lines := strings.Split(raw, "\n")
	end := -1
	for i := 1; i < len(lines); i++ {
		if strings.TrimSpace(lines[i]) == "---" {
			end = i
			break
		}
	}
	if end < 0 {
		return "", errors.New("unterminated frontmatter")
	}
	remove := map[string]bool{}
	for _, k := range removals {
		remove[k] = true
	}
	head := make([]string, 0, len(lines[1:end]))
	seen := map[string]bool{}
	for _, line := range lines[1:end] {
		key := ""
		if m := fmKeyRe.FindStringSubmatch(line); m != nil {
			key = m[1]
		}
		if key != "" {
			if remove[key] {
				continue
			}
			if v, ok := updates[key]; ok {
				if strings.TrimSpace(v) == "" {
					continue
				}
				head = append(head, key+": "+strings.TrimSpace(v))
				seen[key] = true
				continue
			}
		}
		head = append(head, line)
	}
	order := []string{"layer", "archived", "updated"}
	added := map[string]bool{}
	for _, key := range order {
		if added[key] || seen[key] || remove[key] {
			continue
		}
		if v := strings.TrimSpace(updates[key]); v != "" {
			head = append(head, key+": "+v)
			added[key] = true
		}
	}
	var rest []string
	for key, v := range updates {
		if added[key] || seen[key] || remove[key] {
			continue
		}
		if strings.TrimSpace(v) != "" {
			rest = append(rest, key)
		}
	}
	sort.Strings(rest)
	for _, key := range rest {
		head = append(head, key+": "+strings.TrimSpace(updates[key]))
	}
	out := "---\n" + strings.Join(head, "\n") + "\n---\n" + strings.Join(lines[end+1:], "\n")
	return out, nil
}

var fmKeyRe = regexp.MustCompile(`^([A-Za-z][A-Za-z0-9_-]*)\s*:`)

func archiveDate(d doc) string {
	if v := validDay(d.archived); v != "" {
		return v
	}
	if v := validDay(d.updated); v != "" {
		return v
	}
	return validDay(d.created)
}

func docLastActivity(d doc, hits map[string]string) string {
	if h := validDay(hits[d.file]); h != "" {
		return h
	}
	if c := validDay(d.created); c != "" {
		return c
	}
	return validDay(d.updated)
}

func docLastTouch(d doc) string {
	u := validDay(d.updated)
	c := validDay(d.created)
	if u > c {
		return u
	}
	return c
}

func claimsOf(d doc) int {
	return strings.Count(d.body, "<!-- claim:")
}

func liveTotals(docs []doc) (docsN, claimsN, archivedN int) {
	for _, d := range docs {
		if d.file == "README.md" {
			continue
		}
		if d.layer == "archive" {
			archivedN++
			continue
		}
		docsN++
		claimsN += claimsOf(d)
	}
	return
}

func (s *Service) restoreArchivedMemory(d doc, today string) error {
	target := "active"
	if d.pinned {
		target = "core"
	}
	raw, err := os.ReadFile(d.path)
	if err != nil {
		return err
	}
	out, err := patchDocFrontmatter(string(raw), map[string]string{"layer": target, "updated": today}, []string{"archived"})
	if err != nil {
		return err
	}
	return os.WriteFile(d.path, []byte(out), 0o644)
}

func (s *Service) archiveLiveMemory(d doc, today string) error {
	raw, err := os.ReadFile(d.path)
	if err != nil {
		return err
	}
	out, err := patchDocFrontmatter(string(raw), map[string]string{"layer": "archive", "archived": today, "updated": today}, nil)
	if err != nil {
		return err
	}
	return os.WriteFile(d.path, []byte(out), 0o644)
}

type forgetPlan struct {
	restore    []doc
	retire     []doc
	archive    []doc
	liveDocs   int
	liveClaims int

	archivedN int
	pressure  bool
}

// planForget 只计算本轮会做什么，不写任何文件。
func (s *Service) planForget(now time.Time, st forgetState) (forgetPlan, []doc, map[string]string) {
	today := now.Format("2006-01-02")
	docs, _ := s.loadDocs()
	hits := s.loadUsageLastHit()
	plan := forgetPlan{}
	live, claims, archived := liveTotals(docs)
	plan.liveDocs, plan.liveClaims, plan.archivedN = live, claims, archived
	plan.pressure = live > SoftLiveDocs || claims > SoftLiveClaims

	// 1) 取回：归档后又被读到的，恢复为 active/core。
	archiveCutoff := dayCutoff(today, ForgetArchiveRetireDays)
	archivedDocs := make([]doc, 0)
	for _, d := range docs {
		if d.file == "README.md" || d.layer != "archive" {
			continue
		}
		archivedDocs = append(archivedDocs, d)
		ad := archiveDate(d)
		h := validDay(hits[d.file])
		if ad != "" && h != "" && h > ad {
			plan.restore = append(plan.restore, d)
		}
	}
	sort.SliceStable(plan.restore, func(i, j int) bool { return plan.restore[i].file < plan.restore[j].file })

	// 2) 到期退役：archive 满 180 天，单夜最多 5 篇。
	restored := map[string]bool{}
	for _, d := range plan.restore {
		restored[d.file] = true
	}
	retireCap := DailyRetireCap - st.Retired
	if retireCap < 0 {
		retireCap = 0
	}
	type retiring struct {
		d  doc
		ad string
	}
	var retireCands []retiring
	for _, d := range archivedDocs {
		if restored[d.file] {
			continue
		}
		ad := archiveDate(d)
		if ad != "" && archiveCutoff != "" && ad <= archiveCutoff {
			retireCands = append(retireCands, retiring{d, ad})
		}
	}
	sort.SliceStable(retireCands, func(i, j int) bool {
		if retireCands[i].ad != retireCands[j].ad {
			return retireCands[i].ad < retireCands[j].ad
		}
		return retireCands[i].d.file < retireCands[j].d.file
	})
	if len(retireCands) > retireCap {
		retireCands = retireCands[:retireCap]
	}
	for _, r := range retireCands {
		plan.retire = append(plan.retire, r.d)
	}

	// 3) 归档：90 天未命中必归档；超过软水位时按最久未用补足到水位内。
	archiveCap := DailyArchiveCap - st.Archived
	if archiveCap < 0 {
		archiveCap = 0
	}
	graceCutoff := dayCutoff(today, ForgetGraceDays)
	staleCutoff := dayCutoff(today, ForgetUnusedDays)
	type cand struct {
		d        doc
		activity string
		stale    bool
	}
	var cands []cand
	for _, d := range docs {
		if d.file == "README.md" || d.layer == "archive" {
			continue
		}
		if restored[d.file] {
			// 刚取回并改了 frontmatter 的篇目，按恢复后状态重新看：updated=today 落在宽限期内，不参与归档。
			continue
		}
		if d.layer == "core" || d.pinned || d.typ == "user" {
			continue
		}
		touch := docLastTouch(d)
		if graceCutoff != "" && touch != "" && touch > graceCutoff {
			continue
		}
		activity := docLastActivity(d, hits)
		unusedSince := activity
		if h := validDay(hits[d.file]); h != "" {
			unusedSince = h
		} else if c := validDay(d.created); c != "" {
			unusedSince = c
		} else if u := validDay(d.updated); u != "" {
			unusedSince = u
		}
		stale := staleCutoff != "" && unusedSince != "" && unusedSince <= staleCutoff
		cands = append(cands, cand{d: d, activity: activity, stale: stale})
	}
	sort.SliceStable(cands, func(i, j int) bool {
		if cands[i].activity != cands[j].activity {
			return cands[i].activity < cands[j].activity
		}
		if cands[i].d.created != cands[j].d.created {
			return cands[i].d.created < cands[j].d.created
		}
		return cands[i].d.file < cands[j].d.file
	})

	simLive, simClaims := live, claims
	// 取回会占用现行名额，先算进去，避免同一轮刚取回又被归档。
	for _, d := range plan.restore {
		simLive++
		simClaims += claimsOf(d)
	}
	// 退役只来自 archive，不动现行计数。
	remainingCap := archiveCap
	for _, c := range cands {
		if remainingCap <= 0 {
			break
		}
		pressureNow := simLive > SoftLiveDocs || simClaims > SoftLiveClaims
		if !c.stale && !pressureNow {
			continue
		}
		plan.archive = append(plan.archive, c.d)
		simLive--
		simClaims -= claimsOf(c.d)
		remainingCap--
	}
	return plan, docs, hits
}

// RunForget 执行一轮自动遗忘，带每日配额与状态落盘；MakeRoom 与夜间任务共用。
func (s *Service) RunForget() map[string]any {
	writeMu.Lock()
	defer writeMu.Unlock()
	now := time.Now()
	today := now.Format("2006-01-02")
	st := s.loadForgetState(today)
	plan, _, _ := s.planForget(now, st)

	restored, archived, retired := []string{}, []string{}, []string{}
	failures := []string{}

	for _, d := range plan.restore {
		if err := s.restoreArchivedMemory(d, today); err != nil {
			failures = append(failures, d.file+"："+err.Error())
			continue
		}
		restored = append(restored, d.file)
		st.Restored++
	}

	for _, d := range plan.retire {
		if _, merr := s.retireMemory(s.root, d.file, ""); merr != nil {
			failures = append(failures, d.file+"："+merr.message)
			continue
		}
		s.cleanupUsage(d.file)
		retired = append(retired, d.file)
		st.Retired++
	}

	// 归档数量要按实际成功写盘计数，失败不占当日配额。
	for _, d := range plan.archive {
		if st.Archived >= DailyArchiveCap {
			break
		}
		if err := s.archiveLiveMemory(d, today); err != nil {
			failures = append(failures, d.file+"："+err.Error())
			continue
		}
		archived = append(archived, d.file)
		st.Archived++
	}

	if len(restored) > 0 || len(retired) > 0 || len(archived) > 0 {
		s.refreshCoreBrief()
	}

	docs, _ := s.loadDocs()
	live, claims, archN := liveTotals(docs)
	msg := fmt.Sprintf("容量 %d/%d 篇（%d 条主张，归档 %d 篇）：归档 %d、取回 %d、到期退役 %d",
		live, maxLiveDocs, claims, archN, len(archived), len(restored), len(retired))
	if len(failures) > 0 {
		msg += "；失败 " + fmt.Sprint(len(failures))
	}
	st.Date = today
	st.LastRunAt = now.Format(time.RFC3339)
	st.LastResult = msg
	s.saveForgetState(st)

	return map[string]any{
		"ok":           len(failures) == 0,
		"date":         today,
		"result":       msg,
		"archived":     archived,
		"restored":     restored,
		"retired":      retired,
		"failures":     failures,
		"softPressure": live > SoftLiveDocs || claims > SoftLiveClaims,
		"capacity": map[string]any{
			"liveDocs": live, "liveClaims": claims, "archiveDocs": archN,
			"softDocs": SoftLiveDocs, "softClaims": SoftLiveClaims, "maxDocs": maxLiveDocs,
		},
		"daily": map[string]any{
			"archiveUsed": st.Archived, "archiveCap": DailyArchiveCap,
			"retireUsed": st.Retired, "retireCap": DailyRetireCap,
			"restored": st.Restored,
		},
	}
}

// ForgetAudit 只读查看当前水位、候选与每日配额使用情况。
func (s *Service) ForgetAudit() map[string]any {
	now := time.Now()
	today := now.Format("2006-01-02")
	st := s.loadForgetState(today)
	plan, _, _ := s.planForget(now, st)
	names := func(ds []doc) []string {
		out := make([]string, 0, len(ds))
		for _, d := range ds {
			out = append(out, d.file)
		}
		return out
	}
	return map[string]any{
		"ok":           true,
		"date":         today,
		"softPressure": plan.pressure,
		"capacity": map[string]any{
			"liveDocs": plan.liveDocs, "liveClaims": plan.liveClaims, "archiveDocs": plan.archivedN,
			"softDocs": SoftLiveDocs, "softClaims": SoftLiveClaims, "maxDocs": maxLiveDocs,
		},
		"thresholds": map[string]any{
			"unusedDays": ForgetUnusedDays, "archiveRetireDays": ForgetArchiveRetireDays,
			"graceDays": ForgetGraceDays, "dailyArchiveCap": DailyArchiveCap, "dailyRetireCap": DailyRetireCap,
		},
		"daily": map[string]any{
			"archiveUsed": st.Archived, "archiveCap": DailyArchiveCap,
			"retireUsed": st.Retired, "retireCap": DailyRetireCap,
			"restored": st.Restored, "lastRunAt": st.LastRunAt, "lastResult": st.LastResult,
		},
		"wouldRestore": names(plan.restore),
		"wouldRetire":  names(plan.retire),
		"wouldArchive": names(plan.archive),
	}
}

func (s *Service) handleForgetAudit(w http.ResponseWriter, r *http.Request) {
	gateway.OK(w, s.ForgetAudit())
}

func (s *Service) handleForgetRun(w http.ResponseWriter, r *http.Request) {
	gateway.OK(w, s.RunForget())
}
