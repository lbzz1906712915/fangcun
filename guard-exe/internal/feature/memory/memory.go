package memory

import (
	"encoding/json"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"github.com/fsnotify/fsnotify"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Service struct {
	root            string
	stateDir        string
	dreamMu         sync.Mutex
	dreamAI         DreamAI
	dreamModels     []string
	beforeRead      func()
	remoteWriteBase func() string
}

// SetBeforeRead 在每次记忆读取前回调，主机用它按需拉取最新 Agent 仓库。
func (s *Service) SetBeforeRead(fn func()) { s.beforeRead = fn }

// SetRemoteWriteBase 让子机把记忆写操作转发给主机，保证 Agent 仓库只有一个写入方。
func (s *Service) SetRemoteWriteBase(fn func() string) { s.remoteWriteBase = fn }

func DefaultRoot() string {
	for _, k := range []string{"FANCUN_MEMORY_DIR", "GUARD_MEMORY_DIR"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return filepath.Join(kernel.AIRoot(), "knowledge")
}

func New(root string) *Service {
	if strings.TrimSpace(root) == "" {
		root = DefaultRoot()
	}
	return &Service{root: root, stateDir: kernelStateRoot()}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/memory", "「记忆」板块只读浏览（全目录 / 取整篇 / 全文检索）", s.handleGet)
	g.GET("/api/v1/memory/events", "记忆文档变更事件流", s.handleEvents)
}

func (s *Service) resolvedRoot() string {
	root := s.root
	if resolved, err := filepath.EvalSymlinks(root); err == nil {
		root = resolved
	}
	return root
}

func (s *Service) watchRoot(w *fsnotify.Watcher) error {
	return filepath.WalkDir(s.resolvedRoot(), func(p string, d os.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if !d.IsDir() {
			return nil
		}
		if p != s.resolvedRoot() && strings.HasPrefix(d.Name(), ".") {
			return filepath.SkipDir
		}
		_ = w.Add(p)
		return nil
	})
}

func (s *Service) handleEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		gateway.Fail(w, http.StatusInternalServerError, "stream-unsupported", "streaming unsupported")
		return
	}
	watcher, err := fsnotify.NewWatcher()
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "watch-failed", err.Error())
		return
	}
	defer watcher.Close()
	root := s.resolvedRoot()
	_ = s.watchRoot(watcher)
	target := strings.TrimPrefix(filepath.ToSlash(strings.TrimSpace(r.URL.Query().Get("file"))), "/")

	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.WriteHeader(http.StatusOK)
	_, _ = fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case ev, ok := <-watcher.Events:
			if !ok {
				return
			}
			if ev.Op&(fsnotify.Write|fsnotify.Create|fsnotify.Remove|fsnotify.Rename) == 0 {
				continue
			}
			if info, err := os.Stat(ev.Name); err == nil && info.IsDir() {
				if ev.Op&fsnotify.Create != 0 {
					_ = s.watchRoot(watcher)
				}
				continue
			}
			rel, err := filepath.Rel(root, ev.Name)
			if err != nil {
				continue
			}
			rel = filepath.ToSlash(rel)
			if !strings.HasSuffix(strings.ToLower(rel), ".md") {
				continue
			}
			if target != "" && rel != target {
				continue
			}
			raw, _ := json.Marshal(map[string]any{"file": rel})
			_, _ = fmt.Fprintf(w, "data: %s\n\n", raw)
			flusher.Flush()
		case _, ok := <-watcher.Errors:
			if !ok {
				return
			}
		case <-ticker.C:
			_, _ = fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}

var fmLine = regexp.MustCompile(`^([A-Za-z][A-Za-z0-9_-]*)\s*:\s*(.*)$`)

func parseFrontmatter(text string) (map[string]string, string) {
	meta := map[string]string{}
	body := text
	if strings.HasPrefix(text, "---") {
		parts := strings.SplitN(text, "\n---", 3)
		if len(parts) >= 2 {
			head := strings.Trim(parts[0][3:], "\r\n")
			if len(parts) > 2 {
				body = strings.Join(parts[1:], "\n---")
			} else {
				body = parts[1]
			}
			for _, line := range strings.Split(head, "\n") {
				if m := fmLine.FindStringSubmatch(strings.TrimSpace(line)); m != nil && strings.TrimSpace(m[2]) != "" {
					v := strings.TrimSpace(m[2])
					v = strings.Trim(v, `"'`)
					meta[m[1]] = v
				}
			}
		}
	}
	return meta, body
}

func splitAliases(raw string) []string {
	raw = strings.Trim(raw, "[]")
	out := []string{}
	seen := map[string]bool{}
	for _, p := range regexp.MustCompile(`[,，、;；|]`).Split(raw, -1) {
		w := strings.Trim(strings.TrimSpace(p), `"'`)
		if w != "" && !seen[w] {
			seen[w] = true
			out = append(out, w)
		}
	}
	return out
}

type doc struct {
	file     string
	path     string
	name     string
	desc     string
	typ      string
	scope    string
	layer    string
	pinned   bool
	created  string
	updated  string
	archived string
	aliases  []string
	related  []string
	bytes    int64
	lines    int
	body     string
	bodyLow  string
}

func (s *Service) readme() string {
	raw, err := os.ReadFile(filepath.Join(s.root, "README.md"))
	if err != nil {
		return ""
	}
	return string(raw)
}

func readmeSections(readme string) (map[string]string, []string) {
	groups := map[string]string{}
	order := []string{}
	seen := map[string]bool{}
	current := ""
	linkRe := regexp.MustCompile(`\]\(([^)]+)\)`)
	for _, line := range strings.Split(readme, "\n") {
		if strings.HasPrefix(line, "## ") {
			current = strings.TrimSpace(line[3:])
			if current != "" && !seen[current] {
				seen[current] = true
				order = append(order, current)
			}
		} else if current != "" && strings.HasPrefix(line, "- [") {
			if m := linkRe.FindStringSubmatch(line); m != nil {
				groups[strings.TrimSpace(m[1])] = current
			}
		}
	}
	return groups, order
}

func (s *Service) loadDocs() ([]doc, error) {
	root := s.root
	if resolved, err := filepath.EvalSymlinks(root); err == nil {
		root = resolved
	}
	var docs []doc
	err := filepath.WalkDir(root, func(p string, d os.DirEntry, walkErr error) error {
		if walkErr != nil {
			return nil
		}
		if d.IsDir() {
			return nil
		}
		if !strings.HasSuffix(strings.ToLower(d.Name()), ".md") {
			return nil
		}
		rel, err := filepath.Rel(root, p)
		if err != nil {
			return nil
		}
		for _, part := range strings.Split(rel, string(os.PathSeparator)) {
			if strings.HasPrefix(part, ".") {
				return nil
			}
		}
		info, err := d.Info()
		if err != nil || info.Size() > 512*1024 {
			return nil
		}
		raw, err := os.ReadFile(p)
		if err != nil {
			return nil
		}
		text := string(raw)
		meta, body := parseFrontmatter(text)
		name := meta["name"]
		if name == "" {
			name = strings.TrimSuffix(d.Name(), ".md")
		}
		pinned := false
		switch strings.ToLower(meta["pinned"]) {
		case "1", "true", "yes":
			pinned = true
		}
		layer := strings.ToLower(strings.TrimSpace(meta["layer"]))
		if layer != "core" && layer != "active" && layer != "archive" {
			layer = "active"
			if pinned {
				layer = "core"
			}
		}
		typ := meta["type"]
		if typ == "" {
			typ = "note"
		}
		lines := strings.Count(text, "\n")
		if len(text) > 0 && !strings.HasSuffix(text, "\n") {
			lines++
		}
		relSlash := filepath.ToSlash(rel)
		docs = append(docs, doc{
			file: relSlash, path: p, name: name, desc: meta["description"], typ: typ,
			scope: meta["scope"], layer: layer, pinned: pinned, created: meta["created"],
			updated: meta["updated"], archived: meta["archived"], aliases: splitAliases(meta["aliases"]),
			related: splitAliases(meta["related"]), bytes: info.Size(), lines: lines,
			body: body, bodyLow: strings.ToLower(body),
		})
		return nil
	})
	sort.SliceStable(docs, func(i, j int) bool { return docs[i].file < docs[j].file })
	return docs, err
}

func (d doc) metaMap() map[string]any {
	out := map[string]any{
		"file": d.file, "name": d.name, "description": d.desc, "type": d.typ,
		"scope": d.scope, "layer": d.layer, "created": d.created, "updated": d.updated, "archived": d.archived,
		"bytes": d.bytes, "lines": d.lines,
	}
	if len(d.aliases) > 0 {
		out["aliases"] = d.aliases
	}
	if len(d.related) > 0 {
		out["related"] = d.related
	}
	return out
}

func qflag(q map[string][]string, key string) bool {
	if len(q[key]) == 0 {
		return false
	}
	v := strings.ToLower(strings.TrimSpace(q[key][0]))
	return v == "1" || v == "true" || v == "yes" || v == "on"
}

func atoiDefault(raw string, def, low, high int) int {
	if raw == "" {
		return def
	}
	var n int
	if _, err := fmt.Sscanf(raw, "%d", &n); err != nil {
		return def
	}
	if n < low {
		n = low
	}
	if high > 0 && n > high {
		n = high
	}
	return n
}

func (s *Service) IndexItems() []map[string]any {
	docs, err := s.loadDocs()
	if err != nil {
		return nil
	}
	readme := s.readme()
	groups, _ := readmeSections(readme)
	out := make([]map[string]any, 0, len(docs))
	for _, d := range docs {
		if d.file == "README.md" || d.layer == "archive" {
			continue
		}
		m := d.metaMap()
		m["group"] = groups[d.file]
		out = append(out, m)
	}
	return out
}

// LiveCount 返回现行记忆篇数（不含 README 与历史归档）。
func (s *Service) LiveCount() (int, error) {
	docs, err := s.loadDocs()
	if err != nil {
		return 0, err
	}
	live := 0
	for _, d := range docs {
		if d.file == "README.md" || d.layer == "archive" {
			continue
		}
		live++
	}
	return live, nil
}

func (s *Service) ClaimLinks() [][2]string {
	docs, err := s.loadDocs()
	if err != nil {
		return nil
	}
	claimRe := regexp.MustCompile(`id=(C-[0-9a-f]+)`)
	linksRe := regexp.MustCompile(`links=([^\s>]+)`)
	type claim struct{ file, links string }
	var claims []claim
	owner := map[string]string{}
	for _, d := range docs {
		for _, line := range strings.Split(d.body, "\n") {
			if !strings.Contains(line, "<!-- claim:") {
				continue
			}
			idm := claimRe.FindStringSubmatch(line)
			if len(idm) < 2 {
				continue
			}
			lm := linksRe.FindStringSubmatch(line)
			links := ""
			if len(lm) >= 2 && lm[1] != "-" {
				links = lm[1]
			}
			claims = append(claims, claim{d.file, links})
			owner[idm[1]] = d.file
		}
	}
	pairs := map[string]bool{}
	for _, c := range claims {
		for _, tok := range strings.FieldsFunc(c.links, func(r rune) bool { return r == ',' || r == ' ' }) {
			other := owner[tok]
			if other == "" || other == c.file {
				continue
			}
			a, b := c.file, other
			if a > b {
				a, b = b, a
			}
			pairs[a+"\x00"+b] = true
		}
	}
	var out [][2]string
	for k := range pairs {
		parts := strings.Split(k, "\x00")
		if len(parts) == 2 {
			out = append(out, [2]string{parts[0], parts[1]})
		}
	}
	return out
}

func (s *Service) handleGet(w http.ResponseWriter, r *http.Request) {
	if s.beforeRead != nil {
		s.beforeRead()
	}
	q := r.URL.Query()
	kind := strings.ToLower(strings.TrimSpace(q.Get("kind")))
	queryText := strings.TrimSpace(q.Get("q"))
	if queryText == "" {
		queryText = strings.TrimSpace(q.Get("query"))
	}
	file := strings.TrimSpace(q.Get("file"))
	if kind == "" {
		if file != "" {
			kind = "doc"
		} else if queryText != "" {
			kind = "search"
		} else {
			kind = "index"
		}
	}
	docs, err := s.loadDocs()
	if err != nil {
		gateway.Fail(w, 500, "memory-unavailable", err.Error())
		return
	}
	switch kind {
	case "index":
		s.handleIndex(w, r, docs)
	case "doc":
		s.handleDoc(w, r, file)
	case "search":
		s.handleSearch(w, r, docs, queryText)
	case "core":
		s.handleCore(w, docs)
	case "claims":
		s.handleSearch(w, r, docs, queryText)
	default:
		gateway.Fail(w, 400, "bad-request", "kind 必须是: doc / index / search / claims / core")
	}
}

func (s *Service) handleIndex(w http.ResponseWriter, r *http.Request, docs []doc) {
	readme := s.readme()
	groups, order := readmeSections(readme)
	includeArchived := qflag(r.URL.Query(), "archived")
	items := make([]map[string]any, 0, len(docs))
	counts := map[string]int{}
	for _, d := range docs {
		if d.file == "README.md" {
			continue
		}
		if !includeArchived && d.layer == "archive" {
			continue
		}
		g := groups[d.file]
		counts[g]++
		m := d.metaMap()
		m["group"] = g
		items = append(items, m)
	}
	payload := map[string]any{
		"root": s.root, "count": len(items), "total": len(items), "groups": order,
		"counts": counts, "docs": items,
	}
	gateway.OK(w, withOperation(payload, "memory.index"))
}

func withOperation(p map[string]any, op string) map[string]any {
	p["operation"] = op
	return p
}

func (s *Service) handleDoc(w http.ResponseWriter, r *http.Request, file string) {
	if file == "" {
		gateway.Fail(w, 400, "bad-request", "file 必填：记忆根内相对路径")
		return
	}
	clean := filepath.ToSlash(filepath.Clean(file))
	if filepath.IsAbs(file) || strings.HasPrefix(clean, "../") || clean == ".." || !strings.HasSuffix(clean, ".md") {
		gateway.Fail(w, 400, "bad-request", "file 必须是记忆根内的相对 .md 路径")
		return
	}
	root := s.root
	if resolved, err := filepath.EvalSymlinks(root); err == nil {
		root = resolved
	}
	target := filepath.Join(root, filepath.FromSlash(clean))
	if resolved, err := filepath.EvalSymlinks(target); err == nil {
		target = resolved
	}
	if !strings.HasPrefix(filepath.Clean(target), filepath.Clean(root)+string(os.PathSeparator)) {
		gateway.Fail(w, 400, "bad-request", "file 越出记忆根")
		return
	}
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		gateway.Fail(w, 404, "not-found", "记忆文件不存在："+clean)
		return
	}
	raw, err := os.ReadFile(target)
	if err != nil {
		gateway.Fail(w, 500, "memory-unavailable", err.Error())
		return
	}
	s.recordUsage(clean, "api-doc")
	text := string(raw)
	meta, body := parseFrontmatter(text)
	name := meta["name"]
	if name == "" {
		name = strings.TrimSuffix(filepath.Base(target), ".md")
	}
	layer := meta["layer"]
	if layer == "" {
		layer = "active"
	}
	typ := meta["type"]
	if typ == "" {
		typ = "note"
	}
	lines := strings.Count(text, "\n")
	if len(text) > 0 && !strings.HasSuffix(text, "\n") {
		lines++
	}
	content := body
	// Python _load_doc returns body starting with leading newline; keep parity loosely by trimming first newline if any
	content = strings.TrimPrefix(content, "\n")
	_ = body
	payload := map[string]any{
		"file": clean, "name": name, "description": meta["description"], "type": typ,
		"scope": meta["scope"], "layer": layer, "created": meta["created"], "updated": meta["updated"],
		"bytes": info.Size(), "lines": lines, "path": target, "totalLines": lines,
		"content": content,
	}
	gateway.OK(w, withOperation(payload, "memory.doc"))
}

func (s *Service) handleSearch(w http.ResponseWriter, r *http.Request, docs []doc, queryText string) {
	if strings.TrimSpace(queryText) == "" {
		gateway.Fail(w, 400, "bad-request", "q 必填：检索词")
		return
	}
	limit := 5
	if v := r.URL.Query().Get("limit"); v != "" {
		limit = atoiDefault(v, 5, 1, 20)
	}
	terms := strings.Fields(strings.ToLower(queryText))
	type hit struct {
		score float64
		d     doc
	}
	var hits []hit
	for _, d := range docs {
		if d.file == "README.md" || d.layer == "archive" {
			continue
		}
		hay := strings.ToLower(d.name + " " + d.desc + " " + strings.Join(d.aliases, " ") + " " + d.bodyLow)
		score := 0.0
		for _, t := range terms {
			if strings.Contains(hay, t) {
				score += float64(strings.Count(hay, t))
			}
		}
		if score > 0 {
			hits = append(hits, hit{score, d})
		}
	}
	sort.SliceStable(hits, func(i, j int) bool {
		if hits[i].score != hits[j].score {
			return hits[i].score > hits[j].score
		}
		return hits[i].d.file < hits[j].d.file
	})
	if len(hits) > limit {
		hits = hits[:limit]
	}
	items := make([]map[string]any, 0, len(hits))
	for _, h := range hits {
		m := h.d.metaMap()
		m["score"] = h.score
		items = append(items, m)
		s.recordUsage(h.d.file, "api-search")
	}
	gateway.OK(w, withOperation(map[string]any{"query": queryText, "count": len(items), "hits": items}, "memory.search"))
}

func (s *Service) handleCore(w http.ResponseWriter, docs []doc) {
	var b strings.Builder
	for _, d := range docs {
		if d.file == "README.md" || d.layer != "core" {
			continue
		}
		b.WriteString("- " + d.file + "：" + d.name + "\n")
		for _, line := range strings.Split(d.body, "\n") {
			if strings.HasPrefix(line, "### ") {
				b.WriteString("  · " + strings.TrimSpace(strings.TrimPrefix(line, "### ")) + "\n")
			}
		}
	}
	gateway.OK(w, withOperation(map[string]any{"text": b.String(), "chars": len(b.String()), "generatedAt": time.Now().UTC().Format(time.RFC3339)}, "memory.core"))
}
