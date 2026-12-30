package memory

import (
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

var writeMu sync.Mutex

// maxLiveDocs active+core 现行记忆篇数上限（README 与 archive 层不计）。
const maxLiveDocs = 120

var knownTypes = map[string]bool{"feedback": true, "project": true, "reference": true, "user": true, "note": true}

type memError struct {
	code    string
	status  int
	message string
	details any
}

func (e *memError) Error() string { return e.message }

func writeFail(w http.ResponseWriter, status int, code, msg string, details any) {
	errObj := map[string]any{"code": code, "message": msg, "retryable": false}
	if details != nil {
		errObj["details"] = details
	}
	gateway.WriteJSON(w, status, map[string]any{
		"schemaVersion": "1.1", "ok": false, "requestId": fmt.Sprintf("guard-%d", time.Now().UnixMilli()),
		"operation": "memory.write", "service": "guard", "fetchedAt": time.Now().UTC().Format("2006-01-02T15:04:05.000Z"),
		"data": nil, "warnings": []any{}, "error": errObj,
	})
}

func (s *Service) RegisterWrite(g *gateway.Gateway) {
	wrap := func(h http.HandlerFunc) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			if s.remoteWriteBase != nil {
				if base := strings.TrimSpace(s.remoteWriteBase()); base != "" {
					s.proxyWrite(w, r, base)
					return
				}
			}
			h(w, r)
		}
	}
	g.POST("/v1/memory/write", "记忆写入唯一入口（查重与校验内置）", wrap(s.handleWrite))
	g.GET("/api/v1/memory/forget", "自动遗忘审计（水位、候选与每日配额）", wrap(s.handleForgetAudit))
	g.POST("/api/v1/memory/forget", "立即执行一轮自动遗忘", wrap(s.handleForgetRun))
	g.GET("/v1/memory/forget", "自动遗忘审计（v1 别名）", wrap(s.handleForgetAudit))
	g.POST("/v1/memory/forget", "立即执行一轮自动遗忘（v1 别名）", wrap(s.handleForgetRun))
	g.GET("/api/v1/memory/dream", "夜间整理审计（候选合并、待互指与状态）", wrap(s.handleDreamAudit))
	g.POST("/api/v1/memory/dream", "立即执行一轮夜间记忆整理", wrap(s.handleDreamRun))
	g.GET("/v1/memory/dream", "夜间整理审计（候选合并、待互指与状态）", wrap(s.handleDreamAudit))
	g.POST("/v1/memory/dream", "立即执行一轮夜间记忆整理（v1 别名）", wrap(s.handleDreamRun))
}
func cleanAliasList(v any) []string {
	var items []string
	switch x := v.(type) {
	case []any:
		for _, it := range x {
			items = append(items, fmt.Sprint(it))
		}
	case string:
		items = regexp.MustCompile(`[,，、;；|]`).Split(x, -1)
	}
	out := []string{}
	seen := map[string]bool{}
	for _, it := range items {
		w := strings.Trim(strings.TrimSpace(it), `"'`)
		if w != "" && !seen[w] {
			seen[w] = true
			out = append(out, w)
		}
	}
	return out
}

func safeRel(name, root string) (string, string, error) {
	rel := strings.TrimSpace(name)
	if rel == "" {
		return "", "", errors.New("file 必填：记忆根相对 .md 路径")
	}
	if len(rel) > 200 {
		return "", "", errors.New("file 过长（上限 200 字符）")
	}
	if !strings.HasSuffix(rel, ".md") || strings.HasPrefix(rel, "/") || strings.HasPrefix(rel, ".") || strings.Contains(rel, "\\") {
		return "", "", fmt.Errorf("file 必须是记忆根相对路径的 .md 文件: %q", rel)
	}
	for _, seg := range strings.Split(rel, "/") {
		if seg == ".." {
			return "", "", fmt.Errorf("file 不得含 .. 路径段: %q", rel)
		}
	}
	rel = filepath.ToSlash(filepath.Clean(rel))
	if rel == "README.md" {
		return "", "", errors.New("README.md 是登记簿本体，走 section/label 由本接口维护，不接受直接写")
	}
	rootAbs, _ := filepath.Abs(root)
	path := filepath.Join(rootAbs, filepath.FromSlash(rel))
	pathAbs, _ := filepath.Abs(path)
	if !strings.HasPrefix(pathAbs, rootAbs+string(os.PathSeparator)) {
		return "", "", fmt.Errorf("file 越出记忆根: %q", rel)
	}
	return rel, pathAbs, nil
}

func frontmatterText(meta map[string]string) string {
	var b strings.Builder
	b.WriteString("---\n")
	for _, key := range []string{"name", "description", "aliases", "type", "scope", "related", "pinned", "layer", "archived", "created", "updated"} {
		v := strings.ReplaceAll(strings.TrimSpace(meta[key]), "\n", " ")
		if v != "" {
			b.WriteString(key + ": " + v + "\n")
		}
	}
	b.WriteString("---\n\n")
	return b.String()
}

func readmeRegister(text, rel, label, section string) (string, bool, error) {
	if strings.Contains(text, "]("+rel+")") {
		return text, false, nil
	}
	// README 里写的是裸文件名还是路径？实测登记行用文件名（basename）链接，这里与旧实现一致用 rel。
	line := fmt.Sprintf("- [%s](%s) — %s", strings.TrimSuffix(filepath.Base(rel), ".md"), rel, label)
	lines := strings.Split(strings.TrimRight(text, "\n"), "\n")
	findSection := func(head string) int {
		for i, row := range lines {
			if strings.TrimSpace(row) == head {
				return i
			}
		}
		return -1
	}
	insert := func(start int) {
		end := len(lines)
		for i := start + 1; i < len(lines); i++ {
			if strings.HasPrefix(lines[i], "## ") {
				end = i
				break
			}
		}
		last := -1
		for i := start + 1; i < end; i++ {
			if strings.TrimSpace(lines[i]) != "" {
				last = i
			}
		}
		pos := last + 1
		if last == -1 {
			pos = start + 1
			lines = append(lines[:pos], append([]string{"", line}, lines[pos:]...)...)
			return
		}
		lines = append(lines[:pos], append([]string{line}, lines[pos:]...)...)
	}
	if section != "" {
		head := "## " + section
		start := findSection(head)
		if start < 0 {
			return "", false, fmt.Errorf("README.md 没有 section: %q", section)
		}
		insert(start)
	} else {
		start := findSection("## 未分组")
		if start < 0 {
			lines = append(lines, "", "## 未分组", "", line)
		} else {
			insert(start)
		}
	}
	return strings.Join(lines, "\n") + "\n", true, nil
}

func normText(s string) string {
	s = strings.ToLower(s)
	re := regexp.MustCompile(`[\s\x{200b}\x{200c}\x{200d}\x{feff}]+`)
	return re.ReplaceAllString(s, "")
}

func dupUnits(body string) (map[string]bool, map[string]bool) {
	lines, blocks := map[string]bool{}, map[string]bool{}
	for _, line := range strings.Split(body, "\n") {
		s := strings.TrimSpace(line)
		if s == "" || strings.HasPrefix(s, "#") || strings.HasPrefix(s, "<!--") {
			continue
		}
		if n := normText(s); len([]rune(n)) >= 20 {
			lines[n] = true
		}
	}
	for _, block := range regexp.MustCompile(`\n\s*\n`).Split(body, -1) {
		if n := normText(block); len([]rune(n)) >= 40 {
			blocks[n] = true
		}
	}
	return lines, blocks
}

func shingles(text string) map[string]bool {
	r := []rune(normText(text))
	out := map[string]bool{}
	if len(r) < 12 {
		if len(r) > 0 {
			out[string(r)] = true
		}
		return out
	}
	for i := 0; i+12 <= len(r); i++ {
		out[string(r[i:i+12])] = true
	}
	return out
}

func hardDuplicates(s *Service, body, desc, exclude string) []map[string]any {
	own := normText(body)
	if len([]rune(own)) < 20 {
		return nil
	}
	cand := normText(body + "\n" + desc)
	candSh := shingles(cand)
	lines, blocks := dupUnits(body)
	docs, _ := s.loadDocs()
	var out []map[string]any
	for _, d := range docs {
		if d.file == exclude {
			continue
		}
		other := normText(d.body)
		if len([]rune(other)) < 20 {
			continue
		}
		var evidence []string
		if len([]rune(own)) >= 40 && strings.Contains(other, own) {
			evidence = append(evidence, "整篇已在该文件里")
		} else if len([]rune(other)) >= 40 && strings.Contains(own, other) && d.file != "README.md" {
			evidence = append(evidence, "该文件整篇已在新正文里")
		}
		olines, oblocks := dupUnits(d.body)
		for l := range lines {
			if olines[l] {
				runes := []rune(l)
				if len(runes) > 28 {
					runes = runes[:28]
				}
				evidence = append(evidence, "逐字同段："+string(runes))
				break
			}
		}
		for b := range blocks {
			if oblocks[b] {
				runes := []rune(b)
				if len(runes) > 28 {
					runes = runes[:28]
				}
				evidence = append(evidence, "整段相同："+string(runes))
				break
			}
		}
		if len(evidence) == 0 && len([]rune(cand)) >= 80 && len(candSh) > 0 {
			osh := shingles(d.body)
			if len(osh) > 0 {
				inter := 0
				for k := range candSh {
					if osh[k] {
						inter++
					}
				}
				cover := float64(inter) / float64(len(candSh))
				if cover >= 0.6 {
					evidence = append(evidence, fmt.Sprintf("与新正文重合 %.0f%%", cover*100))
				}
			}
		}
		if len(evidence) > 0 {
			out = append(out, map[string]any{"file": d.file, "name": d.name, "description": d.desc, "evidence": evidence})
		}
	}
	sort.Slice(out, func(i, j int) bool { return fmt.Sprint(out[i]["file"]) < fmt.Sprint(out[j]["file"]) })
	return out
}

func verifyFile(s *Service, rel string) map[string]any {
	root := s.root
	checks := []map[string]any{}
	add := func(rule string, ok bool, detail string) {
		m := map[string]any{"rule": rule, "ok": ok}
		if !ok && detail != "" {
			m["detail"] = detail
		}
		checks = append(checks, m)
	}
	full := filepath.Join(root, filepath.FromSlash(rel))
	raw, err := os.ReadFile(full)
	if err != nil {
		return map[string]any{"ok": false, "count": 1, "items": []any{map[string]any{"file": rel, "ok": false, "checks": []any{map[string]any{"rule": "exists", "ok": false, "detail": "文件不存在"}}}}, "verdict": "ok=true 只代表机械规则全过；内容正确性仍由 AI 自查"}
	}
	text := string(raw)
	meta, body := parseFrontmatter(text)
	add("exists", true, "")
	var missing []string
	for _, k := range []string{"name", "description", "type"} {
		if strings.TrimSpace(meta[k]) == "" {
			missing = append(missing, k)
		}
	}
	add("frontmatter-required", len(missing) == 0, "缺少字段: "+strings.Join(missing, ","))
	typ := meta["type"]
	add("frontmatter-type", knownTypes[typ], fmt.Sprintf("type=%q，应在 map[feedback note project reference user]", typ))
	layer := strings.ToLower(strings.TrimSpace(meta["layer"]))
	add("frontmatter-layer", layer == "" || layer == "core" || layer == "active" || layer == "archive", fmt.Sprintf("layer=%q，应在 [core active archive]（不写按 active）", layer))
	needs := typ == "feedback" || typ == "project"
	hasRules := strings.Contains(body, "**Why:**") && strings.Contains(body, "**How to apply:**")
	add("why-how-required", !needs || hasRules, "type=feedback/project 的正文需要 **Why:** 与 **How to apply:** 两段")
	updated := meta["updated"]
	today := time.Now().Format("2006-01-02")
	add("updated-today", updated == today, fmt.Sprintf("updated=%s，应为 %s", updated, today))
	add("body-nonempty", strings.TrimSpace(body) != "", "正文为空")
	add("indexed-in-memory", strings.Contains(readFileOrEmpty(filepath.Join(root, "README.md")), "]("+rel+")"), "记忆根 README.md 没有该文件的条目")
	ok := true
	for _, c := range checks {
		if c["ok"] != true {
			ok = false
		}
	}
	item := map[string]any{"file": rel, "ok": ok, "checks": checks}
	if len(cleanAliasList(meta["aliases"])) == 0 {
		item["hints"] = []string{"没有 aliases：用户换种说法（口语别称、项目代号、股票简称）搜不到这条"}
	}
	return map[string]any{"ok": ok, "count": 1, "items": []any{item}, "verdict": "ok=true 只代表机械规则全过；内容正确性仍由 AI 自查"}
}

func readFileOrEmpty(p string) string {
	raw, _ := os.ReadFile(p)
	return string(raw)
}

func tombstoneReadme(text, rel, tombstone string) string {
	lines := strings.Split(strings.TrimRight(text, "\n"), "\n")
	if strings.TrimSpace(text) == "" {
		lines = []string{"# 记忆目录"}
	}
	pointer := regexp.MustCompile(`^\s*-\s*\[[^\]]*\]\(` + regexp.QuoteMeta(rel) + `\)`)
	out := lines[:0]
	for _, ln := range lines {
		if !pointer.MatchString(ln) {
			out = append(out, ln)
		}
	}
	lines = out
	for _, ln := range lines {
		if strings.TrimSpace(ln) == tombstone {
			return strings.Join(lines, "\n") + "\n"
		}
	}
	start := -1
	for i, ln := range lines {
		if strings.HasPrefix(strings.TrimSpace(ln), "## 已退役") {
			start = i
			break
		}
	}
	if start < 0 {
		lines = append(lines, "", "## 已退役（已删，勿重建）", "", tombstone)
		return strings.Join(lines, "\n") + "\n"
	}
	end := len(lines)
	for i := start + 1; i < len(lines); i++ {
		if strings.HasPrefix(lines[i], "## ") {
			end = i
			break
		}
	}
	last := start
	for i := start + 1; i < end; i++ {
		if strings.TrimSpace(lines[i]) != "" {
			last = i
		}
	}
	pos := last + 1
	lines = append(lines[:pos], append([]string{tombstone}, lines[pos:]...)...)
	return strings.Join(lines, "\n") + "\n"
}

func (s *Service) refreshCoreBrief() {
	docs, _ := s.loadDocs()
	var lines []string
	lines = append(lines, "# 核心记忆（每会话固定注入，layer=core）", "以下是硬口径与用户偏好，细节按文件名读；这里没有的再去检索。", "")
	for _, d := range docs {
		if d.file == "README.md" || d.layer != "core" {
			continue
		}
		desc := d.desc
		if i := strings.IndexAny(desc, "。；;：:"); i > 0 {
			desc = desc[:i]
		}
		lines = append(lines, fmt.Sprintf("- %s：%s", d.file, desc))
	}
	path := filepath.Join(kernelStateRoot(), "memory-core.md")
	_ = os.MkdirAll(filepath.Dir(path), 0o755)
	_ = os.WriteFile(path, []byte(strings.Join(lines, "\n")+"\n"), 0o644)
}

func kernelStateRoot() string {
	return filepath.Join(kernel.AIRoot(), "assets", "state")
}

func (s *Service) handleWrite(w http.ResponseWriter, r *http.Request) {
	var payload map[string]any
	if err := gateway.DecodeJSON(r, &payload); err != nil || payload == nil {
		writeFail(w, 400, "INVALID_ARGUMENT", "请求体必须是 JSON 对象", nil)
		return
	}
	writeMu.Lock()
	defer writeMu.Unlock()
	res, merr := s.writeMemory(payload)
	if merr != nil {
		writeFail(w, merr.status, merr.code, merr.message, merr.details)
		return
	}
	env := map[string]any{
		"schemaVersion": "1.1", "ok": true, "requestId": fmt.Sprintf("guard-%d", time.Now().UnixMilli()),
		"operation": "memory.write", "service": "guard", "fetchedAt": time.Now().UTC().Format("2006-01-02T15:04:05.000Z"),
		"data": res, "warnings": []any{}, "error": nil,
	}
	reserved := map[string]bool{"schemaVersion": true, "ok": true, "requestId": true, "operation": true, "service": true, "fetchedAt": true, "data": true, "warnings": true, "error": true}
	if m, ok := res.(map[string]any); ok {
		for k, v := range m {
			if !reserved[k] {
				env[k] = v
			}
		}
	}
	gateway.WriteJSON(w, 200, env)
}

func asStr(v any) string {
	if v == nil {
		return ""
	}
	if s, ok := v.(string); ok {
		return s
	}
	return fmt.Sprint(v)
}

func asBool(v any) bool {
	switch x := v.(type) {
	case bool:
		return x
	case string:
		return x == "true" || x == "1"
	case float64:
		return x == 1
	case int:
		return x == 1
	}
	return false
}

func (s *Service) writeMemory(payload map[string]any) (any, *memError) {
	root := s.root
	rel, path, err := safeRel(asStr(payload["file"]), root)
	if err != nil {
		return nil, &memError{"INVALID_ARGUMENT", 400, err.Error(), nil}
	}
	mode := strings.ToLower(strings.TrimSpace(asStr(payload["mode"])))
	if mode == "" {
		mode = "upsert"
	}
	if mode != "upsert" && mode != "append" && mode != "meta" && mode != "retire" {
		return nil, &memError{"INVALID_ARGUMENT", 400, "mode 只能是 upsert / append / meta / retire", nil}
	}
	if mode == "retire" {
		return s.retireMemory(root, rel, asStr(payload["label"]))
	}
	beforeRaw, beforeErr := os.ReadFile(path)
	before := ""
	if beforeErr == nil {
		before = string(beforeRaw)
	}
	oldMeta := map[string]string{}
	oldBody := ""
	if before != "" {
		oldMeta, oldBody = parseFrontmatter(before)
	}
	kind := strings.TrimSpace(asStr(payload["type"]))
	if kind == "" {
		kind = strings.TrimSpace(oldMeta["type"])
	}
	if kind == "" {
		kind = "note"
	}
	if !knownTypes[kind] {
		return nil, &memError{"INVALID_ARGUMENT", 400, fmt.Sprintf("type=%q，应在 [feedback note project reference user]", kind), nil}
	}
	body := strings.TrimSpace(asStr(payload["body"]))
	if mode == "meta" {
		if before == "" || strings.TrimSpace(oldBody) == "" {
			return nil, &memError{"INVALID_ARGUMENT", 400, "mode=meta 只能用于已存在的记忆文件", nil}
		}
		body = strings.TrimSpace(oldBody)
	} else if body == "" {
		return nil, &memError{"INVALID_ARGUMENT", 400, "body 必填：记忆正文", nil}
	}
	name := strings.TrimSpace(asStr(payload["name"]))
	if name == "" {
		name = oldMeta["name"]
	}
	if name == "" {
		name = strings.TrimSuffix(filepath.Base(rel), ".md")
	}
	desc := strings.TrimSpace(asStr(payload["description"]))
	if desc == "" {
		desc = oldMeta["description"]
	}
	if desc == "" {
		return nil, &memError{"INVALID_ARGUMENT", 400, "description 必填：一句话摘要（检索与 README 都靠它）", nil}
	}
	givenDesc := strings.TrimSpace(asStr(payload["description"]))
	if givenDesc != "" && givenDesc != strings.TrimSpace(oldMeta["description"]) && len([]rune(desc)) > 80 {
		return nil, &memError{"INVALID_ARGUMENT", 400, fmt.Sprintf("description 最多 80 字（现 %d 字）：摘要只写「什么时候该看这条」，细节放正文", len([]rune(desc))), nil}
	}
	incoming := body
	if mode == "append" && strings.TrimSpace(oldBody) != "" {
		body = strings.TrimSpace(oldBody) + "\n\n" + body
	}
	if kind == "feedback" || kind == "project" {
		if !(strings.Contains(body, "**Why:**") && strings.Contains(body, "**How to apply:**")) {
			return nil, &memError{"INVALID_ARGUMENT", 400, "type=feedback/project 的正文需要 **Why:** 与 **How to apply:** 两段", nil}
		}
	}
	aliases := cleanAliasList(payload["aliases"])
	if len(aliases) == 0 {
		aliases = cleanAliasList(oldMeta["aliases"])
	}
	if len(aliases) > 12 {
		return nil, &memError{"INVALID_ARGUMENT", 400, "aliases 最多 12 条（别名是检索入口，不是同义词库）", nil}
	}
	for _, a := range aliases {
		if len([]rune(a)) > 30 {
			return nil, &memError{"INVALID_ARGUMENT", 400, "aliases 每条最多 30 字: " + a, nil}
		}
	}
	var related []string
	relSource := payload["related"]
	if relSource == nil || asStr(relSource) == "" {
		relSource = oldMeta["related"]
	}
	for _, it := range cleanAliasList(relSource) {
		if it == "" {
			continue
		}
		if !strings.HasSuffix(it, ".md") || strings.HasPrefix(it, "/") || strings.Contains(it, "\\") || strings.Contains(it, "..") {
			return nil, &memError{"INVALID_ARGUMENT", 400, fmt.Sprintf("related 必须是记忆根相对 .md 路径: %q", it), nil}
		}
		related = append(related, it)
	}
	if len(related) > 12 {
		return nil, &memError{"INVALID_ARGUMENT", 400, "related 最多 12 条", nil}
	}
	pinnedRaw := oldMeta["pinned"]
	if v, ok := payload["pinned"]; ok {
		pinnedRaw = asStr(v)
	}
	pinned := pinnedRaw == "1" || strings.ToLower(pinnedRaw) == "true" || strings.ToLower(pinnedRaw) == "yes"
	layer := strings.ToLower(strings.TrimSpace(asStr(payload["layer"])))
	if layer == "" {
		layer = strings.ToLower(strings.TrimSpace(oldMeta["layer"]))
	}
	if layer == "" {
		if pinned {
			layer = "core"
		} else {
			layer = "active"
		}
	}
	if layer != "core" && layer != "active" && layer != "archive" {
		return nil, &memError{"INVALID_ARGUMENT", 400, fmt.Sprintf("layer=%q，应在 [core active archive]", layer), nil}
	}
	if layer == "core" {
		pinned = true
	}
	if mode != "meta" && !asBool(payload["allowDuplicate"]) {
		dups := hardDuplicates(s, incoming, desc, rel)
		if len(dups) > 0 {
			parts := []string{}
			for i, d := range dups {
				if i >= 3 {
					break
				}
				ev, _ := d["evidence"].([]string)
				e := ""
				if len(ev) > 0 {
					e = ev[0]
				}
				parts = append(parts, fmt.Sprintf("%v（%s）", d["file"], e))
			}
			msg := "与现有记忆实质重复：" + strings.Join(parts, "；") + "。请改那一篇（mode=append 或 upsert），别新建第二份；确属不同主题就换写法再提交"
			return nil, &memError{"MEMORY_DUPLICATE", 409, msg, map[string]any{"duplicates": dups}}
		}
	}
	// capacity gate: active+core docs max maxLiveDocs
	docs, _ := s.loadDocs()
	live := 0
	for _, d := range docs {
		if d.file != "README.md" && d.layer != "archive" {
			live++
		}
	}
	wasLive := before != "" && strings.ToLower(oldMeta["layer"]) != "archive"
	if layer != "archive" && live+(map[bool]int{true: 0, false: 1}[wasLive]) > maxLiveDocs {
		return nil, &memError{"MEMORY_FULL", 409, fmt.Sprintf("记忆库已到上限：写完是 %d/%d 篇。先合并或退役再写", live+1, maxLiveDocs), map[string]any{"capacity": map[string]any{"docs": live, "maxDocs": maxLiveDocs}}}
	}
	today := time.Now().Format("2006-01-02")
	created := oldMeta["created"]
	if created == "" {
		created = today
	}
	archived := strings.TrimSpace(oldMeta["archived"])
	if layer == "archive" {
		if archived == "" {
			if before != "" && strings.ToLower(oldMeta["layer"]) == "archive" {
				archived = oldMeta["updated"]
			}
			if archived == "" {
				archived = today
			}
		}
	} else {
		archived = ""
	}
	meta := map[string]string{
		"name": name, "description": desc, "aliases": strings.Join(aliases, ", "), "type": kind,
		"scope": strings.TrimSpace(asStr(payload["scope"])), "related": strings.Join(related, ", "),
		"pinned": map[bool]string{true: "true", false: ""}[pinned], "layer": layer,
		"archived": archived, "created": created, "updated": today,
	}
	if meta["scope"] == "" {
		meta["scope"] = oldMeta["scope"]
		if meta["scope"] == "" {
			meta["scope"] = "global"
		}
	}
	text := frontmatterText(meta) + body + "\n"
	label := strings.TrimSpace(asStr(payload["label"]))
	if label == "" {
		r := []rune(desc)
		if len(r) > 40 {
			r = r[:40]
		}
		label = string(r)
	}
	readmePath := filepath.Join(root, "README.md")
	readmeBefore := readFileOrEmpty(readmePath)
	if _, err := os.Stat(readmePath); err != nil {
		readmeBefore = "# memory/README.md\n"
	}
	readmeAfter, registered, rerr := readmeRegister(readmeBefore, rel, label, strings.TrimSpace(asStr(payload["section"])))
	if rerr != nil {
		return nil, &memError{"INVALID_ARGUMENT", 400, rerr.Error(), nil}
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		return nil, &memError{"MEMORY_UNAVAILABLE", 503, err.Error(), nil}
	}
	if err := os.WriteFile(path, []byte(text), 0o644); err != nil {
		return nil, &memError{"MEMORY_UNAVAILABLE", 503, err.Error(), nil}
	}
	if registered {
		_ = os.WriteFile(readmePath, []byte(readmeAfter), 0o644)
	}
	verify := verifyFile(s, rel)
	if verify["ok"] != true {
		if beforeErr == nil {
			_ = os.WriteFile(path, []byte(before), 0o644)
		} else {
			_ = os.Remove(path)
		}
		if registered {
			_ = os.WriteFile(readmePath, []byte(readmeBefore), 0o644)
		}
		var failed []string
		if items, ok := verify["items"].([]any); ok {
			for _, it := range items {
				if m, ok := it.(map[string]any); ok {
					if checks, ok := m["checks"].([]map[string]any); ok {
						for _, c := range checks {
							if c["ok"] != true {
								failed = append(failed, fmt.Sprint(c["rule"])+": "+asStr(c["detail"]))
							}
						}
					}
				}
			}
		}
		return nil, &memError{"INVALID_ARGUMENT", 400, "机械校验未过，已回滚: " + strings.Join(failed, "；"), nil}
	}
	s.refreshCoreBrief()
	return map[string]any{
		"ok": true, "file": rel, "mode": mode, "created": meta["created"], "updated": meta["updated"],
		"bytes": len([]byte(text)), "readmeRegistered": registered, "verify": verify,
		"verdict": "ok=true 只代表机械规则全过（含查重：实质重复已在写入前拦下）；内容正确性仍由 AI 自查。",
	}, nil
}

func (s *Service) retireMemory(root, rel, label string) (any, *memError) {
	path := filepath.Join(root, filepath.FromSlash(rel))
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, &memError{"INVALID_ARGUMENT", 400, "记忆不存在: " + rel, nil}
	}
	meta, _ := parseFrontmatter(string(raw))
	if label == "" {
		label = strings.TrimRight(strings.TrimSpace(meta["description"]), "。；;")
	}
	if label == "" {
		label = strings.TrimSuffix(filepath.Base(rel), ".md")
	}
	tombstone := fmt.Sprintf("- %s（已删，勿重建）：%s", strings.TrimSuffix(filepath.Base(rel), ".md"), label)
	readmePath := filepath.Join(root, "README.md")
	before := readFileOrEmpty(readmePath)
	after := tombstoneReadme(before, rel, tombstone)
	if after != before {
		_ = os.WriteFile(readmePath, []byte(after), 0o644)
	}
	if err := os.Remove(path); err != nil {
		if after != before {
			_ = os.WriteFile(readmePath, []byte(before), 0o644)
		}
		return nil, &memError{"MEMORY_UNAVAILABLE", 503, err.Error(), nil}
	}
	// 摘掉其他篇 related 指向
	docs, _ := s.loadDocs()
	for _, d := range docs {
		if d.file == rel || d.file == "README.md" {
			continue
		}
		txt := readFileOrEmpty(d.path)
		lines := strings.Split(txt, "\n")
		changed := false
		for i, line := range lines {
			if strings.HasPrefix(line, "related:") {
				parts := cleanAliasList(strings.TrimPrefix(line, "related:"))
				var kept []string
				for _, p := range parts {
					if p != rel {
						kept = append(kept, p)
					}
				}
				if len(kept) != len(parts) {
					if len(kept) > 0 {
						lines[i] = "related: " + strings.Join(kept, ", ")
					} else {
						lines = append(lines[:i], lines[i+1:]...)
					}
					changed = true
					break
				}
			}
		}
		if changed {
			_ = os.WriteFile(d.path, []byte(strings.Join(lines, "\n")), 0o644)
		}
	}
	s.cleanupUsage(rel)
	s.refreshCoreBrief()
	name := meta["name"]
	if name == "" {
		name = strings.TrimSuffix(filepath.Base(rel), ".md")
	}
	return map[string]any{
		"ok": true, "mode": "retire",
		"retired": []any{map[string]any{"file": rel, "name": name, "tombstone": tombstone}},
		"notice":  "正文已删；README 留了一行墓碑，台账与检索不再指向这个文件",
	}, nil
}

// UpdatedOn 返回当天更新的记忆文件列表（供提炼任务使用）。
func (s *Service) UpdatedOn(day string) []string {
	if day == "" {
		day = time.Now().Format("2006-01-02")
	}
	docs, _ := s.loadDocs()
	var out []string
	for _, d := range docs {
		if d.updated == day {
			out = append(out, d.file)
		}
	}
	sort.Strings(out)
	return out
}

// MakeRoom 给夜间提炼前腾容量：执行一轮带配额的自动遗忘。
func (s *Service) MakeRoom() map[string]any {
	return s.RunForget()
}

// 避免 unused import 在精简实现下报错。
