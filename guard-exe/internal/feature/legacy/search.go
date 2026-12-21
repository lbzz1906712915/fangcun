package legacy

import (
	"encoding/json"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"

	"fangcun-guard/internal/gateway"
)

type Service struct {
	aiRoot    string
	workersMu sync.Mutex
	pyWorkers map[string]*pyWorker
	wsMu      sync.Mutex
	wsCmd     *exec.Cmd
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

var searchLabels = map[string]string{
	"memory": "记忆", "component": "组件", "skill": "技能", "api": "接口文档", "tool": "工具",
}

var searchSources = []string{"memory", "component", "skill", "api", "tool"}

var sourceAliases = map[string]string{
	"memories": "memory", "mem": "memory", "mems": "memory", "记忆": "memory",
	"components": "component", "comp": "component", "组件": "component",
	"skills": "skill", "技能": "skill",
	"apis": "api", "api-doc": "api", "api_doc": "api", "apidoc": "api", "接口文档": "api",
	"tools": "tool", "tool-list": "tool", "工具": "tool",
}

func parseSources(raw string) (map[string]bool, bool) {
	out := map[string]bool{}
	raw = strings.TrimSpace(raw)
	if raw == "" {
		for _, s := range searchSources {
			out[s] = true
		}
		return out, true
	}
	for _, tok := range strings.FieldsFunc(raw, func(r rune) bool { return r == ',' || r == '，' || r == ' ' }) {
		tok = strings.TrimSpace(tok)
		if tok == "" {
			continue
		}
		key := strings.ToLower(tok)
		if _, ok := searchLabels[key]; !ok {
			key = sourceAliases[tok]
			if key == "" {
				key = sourceAliases[strings.ToLower(tok)]
			}
		}
		if key == "" {
			return nil, false
		}
		out[key] = true
	}
	return out, true
}

func snippetOf(body string, terms []string) string {
	for _, line := range strings.Split(body, "\n") {
		l := strings.ToLower(line)
		for _, t := range terms {
			if t != "" && strings.Contains(l, t) {
				s := strings.TrimSpace(line)
				r := []rune(s)
				if len(r) > 160 {
					s = string(r[:160])
				}
				return s
			}
		}
	}
	s := strings.TrimSpace(strings.ReplaceAll(body, "\n", " "))
	r := []rune(s)
	if len(r) > 160 {
		s = string(r[:160])
	}
	return s
}

func scoreHit(terms []string, title, subtitle, snippet, body string) int {
	score := 0
	t := strings.ToLower(title)
	sub := strings.ToLower(subtitle)
	sn := strings.ToLower(snippet)
	bo := strings.ToLower(body)
	for _, term := range terms {
		term = strings.ToLower(term)
		if term == "" {
			continue
		}
		if t == term {
			score += 40
		} else if strings.Contains(t, term) {
			score += 20
		}
		if strings.Contains(sub, term) {
			score += 10
		}
		if strings.Contains(sn, term) {
			score += 4
		}
		n := strings.Count(bo, term)
		if n > 3 {
			n = 3
		}
		score += n
	}
	return score
}

func hit(source, title, subtitle, snippet, body, ref string, terms []string, extra map[string]any) map[string]any {
	score := scoreHit(terms, title, subtitle, snippet, body)
	m := map[string]any{
		"source": source, "label": searchLabels[source], "title": title, "subtitle": subtitle,
		"snippet": snippet, "body": body, "ref": ref, "score": score,
	}
	for k, v := range extra {
		m[k] = v
	}
	return m
}

type searchDoc struct {
	source, title, subtitle, body, ref, file string
	extra                                    map[string]any
}

func parseSimpleFrontmatter(text string) (map[string]string, string) {
	meta := map[string]string{}
	if !strings.HasPrefix(text, "---\n") {
		return meta, text
	}
	rest := text[4:]
	idx := strings.Index(rest, "\n---")
	if idx < 0 {
		return meta, text
	}
	for _, line := range strings.Split(rest[:idx], "\n") {
		if k, v, ok := strings.Cut(line, ":"); ok {
			meta[strings.TrimSpace(k)] = strings.Trim(strings.TrimSpace(v), `"'`)
		}
	}
	return meta, strings.TrimSpace(rest[idx+4:])
}

func (s *Service) collectSearchDocs() []searchDoc {
	docs := []searchDoc{}
	agent := filepath.Join(s.aiRoot, "agent")
	// memory
	knowledge := filepath.Join(agent, "knowledge")
	if entries, err := os.ReadDir(knowledge); err == nil {
		for _, e := range entries {
			if e.IsDir() || !strings.HasSuffix(e.Name(), ".md") || e.Name() == "README.md" {
				continue
			}
			raw, err := os.ReadFile(filepath.Join(knowledge, e.Name()))
			if err != nil {
				continue
			}
			meta, body := parseSimpleFrontmatter(string(raw))
			title := meta["name"]
			if title == "" {
				title = strings.TrimSuffix(e.Name(), ".md")
			}
			sub := meta["description"]
			if sub == "" {
				sub = meta["aliases"]
			}
			docs = append(docs, searchDoc{source: "memory", title: title, subtitle: sub,
				body: body + "\n" + meta["aliases"], ref: "GET /v1/search/all?source=memory&file=" + e.Name(),
				file: e.Name(), extra: map[string]any{"file": e.Name()}})
		}
	}
	// skills
	skillRoot := filepath.Join(agent, "assets", "skill")
	if entries, err := os.ReadDir(skillRoot); err == nil {
		for _, e := range entries {
			if !e.IsDir() {
				continue
			}
			p := filepath.Join(skillRoot, e.Name(), "SKILL.md")
			raw, err := os.ReadFile(p)
			if err != nil {
				continue
			}
			meta, body := parseSimpleFrontmatter(string(raw))
			title := meta["name"]
			if title == "" {
				title = e.Name()
			}
			docs = append(docs, searchDoc{source: "skill", title: title, subtitle: meta["description"],
				body: body, ref: "GET /v1/skill/" + e.Name()})
		}
	}
	// components
	if raw, err := os.ReadFile(filepath.Join(s.aiRoot, "assets", "components.json")); err == nil {
		var doc struct {
			Components []map[string]any `json:"components"`
		}
		if json.Unmarshal(raw, &doc) == nil {
			for _, c := range doc.Components {
				name, _ := c["name"].(string)
				zh, _ := c["zh"].(string)
				purpose, _ := c["purpose"].(string)
				usage, _ := c["usage"].(string)
				params, _ := c["params"].(string)
				if name == "" {
					continue
				}
				body := strings.Join([]string{purpose, params, usage}, "\n")
				docs = append(docs, searchDoc{source: "component", title: name + " " + zh, subtitle: purpose,
					body: body, ref: "GET /v1/components/" + name,
					extra: map[string]any{"name": name, "zh": zh, "purpose": purpose, "params": params,
						"arguments": c["arguments"], "usage": usage, "notes": c["notes"], "source_path": c["source"]}})
			}
		}
	}
	// api docs
	docsDir := filepath.Join(s.aiRoot, "assets", "api-docs")
	if entries, err := os.ReadDir(docsDir); err == nil {
		for _, e := range entries {
			if e.IsDir() || !strings.HasSuffix(e.Name(), ".md") {
				continue
			}
			raw, err := os.ReadFile(filepath.Join(docsDir, e.Name()))
			if err != nil {
				continue
			}
			module := strings.TrimSuffix(e.Name(), ".md")
			body := string(raw)
			docs = append(docs, searchDoc{source: "api", title: module, subtitle: "接口文档",
				body: body, ref: "GET /v1/api-doc/" + module})
		}
	}
	return docs
}

func (s *Service) handleSearchAll(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if q == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-q", "搜索词不能为空")
		return
	}
	if r.URL.Path == "/v1/search/all" && strings.TrimSpace(r.URL.Query().Get("source")) == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-source", "source 必填")
		return
	}
	sources, ok := parseSources(r.URL.Query().Get("source"))
	if !ok {
		gateway.Fail(w, http.StatusBadRequest, "bad-source", "source 取值不合法")
		return
	}
	perSource := 3
	if v := r.URL.Query().Get("perSource"); v != "" {
		if n, err := strconv.Atoi(strings.TrimSpace(v)); err == nil && n > 0 {
			perSource = n
		}
	}
	if perSource > 10 {
		perSource = 10
	}
	terms := strings.Fields(strings.ToLower(q))
	filtered := terms[:0]
	for _, t := range terms {
		if strings.HasPrefix(t, "#") {
			continue
		}
		if len([]rune(t)) == 1 && t[0] < 128 {
			continue
		}
		filtered = append(filtered, t)
	}
	terms = filtered
	docs := s.collectSearchDocs()
	bySource := map[string][]map[string]any{}
	for _, d := range docs {
		if !sources[d.source] {
			continue
		}
		low := strings.ToLower(d.title + "\n" + d.subtitle + "\n" + d.body)
		match := true
		for _, t := range terms {
			if !strings.Contains(low, t) {
				match = false
				break
			}
		}
		if !match {
			continue
		}
		sn := snippetOf(d.body, terms)
		h := hit(d.source, d.title, d.subtitle, sn, d.body, d.ref, terms, d.extra)
		if len(terms) == 0 {
			h["score"] = 1
		}
		if sc, _ := h["score"].(int); sc <= 0 {
			continue
		}
		if d.source == "api" {
			// route-level splitting: keep module whole but title from module
			h["subtitle"] = d.subtitle
		}
		bySource[d.source] = append(bySource[d.source], h)
	}
	groups := []map[string]any{}
	total := 0
	for _, src := range searchSources {
		if !sources[src] {
			continue
		}
		hits := bySource[src]
		sort.SliceStable(hits, func(i, j int) bool {
			si, _ := hits[i]["score"].(int)
			sj, _ := hits[j]["score"].(int)
			if si != sj {
				return si > sj
			}
			ti, _ := hits[i]["title"].(string)
			tj, _ := hits[j]["title"].(string)
			return ti < tj
		})
		if len(hits) > perSource {
			hits = hits[:perSource]
		}
		if len(hits) == 0 {
			continue
		}
		total += len(hits)
		groups = append(groups, map[string]any{
			"source": src, "label": searchLabels[src], "count": len(hits), "hits": hits,
		})
	}
	searched := []string{}
	for _, src := range searchSources {
		if sources[src] {
			searched = append(searched, src)
		}
	}
	gateway.OK(w, map[string]any{
		"query": q, "count": total, "searched": searched, "groups": groups, "warnings": []any{},
	})
}
