package rules

import (
	"crypto/sha256"
	"encoding/hex"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
	"unicode"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const maxRuleText = 4000

var (
	headRe  = regexp.MustCompile(`^(#{1,6})\s+(.*)$`)
	fenceRe = regexp.MustCompile("^\\s*(```|~~~)")
)

type Service struct {
	root     string
	hostFile string
}

type ruleFile struct {
	path  string
	name  string
	label string
}

func DefaultRoot() string { return kernel.AgentRoot() }

func New(aiRoot string, includeHost bool) *Service {
	if strings.TrimSpace(aiRoot) == "" {
		aiRoot = DefaultRoot()
	}
	s := &Service{root: aiRoot}
	if includeHost {
		s.hostFile = filepath.Join(filepath.Dir(aiRoot), "assets", "state", "host-rules.md")
	}
	return s
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/rules", "规则清单（通用规则 AGENTS.md 与主机规则 host-rules.md）", s.handleList)
	g.POST("/api/v1/rules/edit", "定点改写一条规则", s.handleEdit)
	g.POST("/api/v1/rules/delete", "删除一条规则", s.handleDelete)
}

type block struct {
	line    int
	endLine int
	section string
	text    string
	raw     string
	hash    string
}

func digest(raw string) string {
	sum := sha256.Sum256([]byte(raw))
	return hex.EncodeToString(sum[:])[:16]
}

func parse(text string) ([]string, []block) {
	lines := strings.Split(text, "\n")
	var blocks []block
	section := ""
	fence := false
	var current []string
	start := 0
	flush := func(end int) {
		if len(current) == 0 {
			return
		}
		raw := strings.Join(lines[start:end], "\n")
		parts := make([]string, len(current))
		for i, line := range current {
			parts[i] = strings.TrimRightFunc(line, unicode.IsSpace)
		}
		blocks = append(blocks, block{
			line: start + 1, endLine: end, section: section,
			text: strings.Join(parts, "\n"), raw: raw, hash: digest(raw),
		})
		current = nil
	}
	for index, line := range lines {
		if fenceRe.MatchString(line) {
			if len(current) == 0 {
				start = index
			}
			fence = !fence
			current = append(current, line)
			continue
		}
		if fence {
			current = append(current, line)
			continue
		}
		if m := headRe.FindStringSubmatch(line); len(m) > 0 {
			flush(index)
			section = strings.TrimSpace(m[2])
			continue
		}
		if strings.TrimSpace(line) == "" {
			flush(index)
			continue
		}
		if len(current) == 0 {
			start = index
		}
		current = append(current, line)
	}
	flush(len(lines))
	return lines, blocks
}

func (s *Service) rootFile() string {
	return filepath.Join(s.root, "AGENTS.md")
}

func (s *Service) ruleFiles() []ruleFile {
	out := []ruleFile{{path: s.rootFile(), name: "AGENTS.md", label: "通用规则"}}
	if s.hostFile != "" {
		if st, err := os.Stat(s.hostFile); err == nil && !st.IsDir() {
			out = append(out, ruleFile{path: s.hostFile, name: "host-rules.md", label: "主机规则"})
		}
	}
	return out
}

func (s *Service) listing() map[string]any {
	items := make([]map[string]any, 0)
	files := make([]map[string]any, 0)
	for _, f := range s.ruleFiles() {
		raw, err := os.ReadFile(f.path)
		if err != nil {
			continue
		}
		_, blocks := parse(string(raw))
		for _, b := range blocks {
			items = append(items, map[string]any{
				"id": filepath.ToSlash(f.path) + ":" + itoa(b.line), "file": f.path, "fileLabel": f.label,
				"section": b.section, "line": b.line, "endLine": b.endLine,
				"text": b.text, "hash": b.hash,
			})
		}
		files = append(files, map[string]any{"file": f.path, "fileLabel": f.label, "name": f.name, "count": len(blocks)})
	}
	return map[string]any{"ok": true, "count": len(items), "files": files, "rules": items}
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	var buf [20]byte
	i := len(buf)
	for n > 0 {
		i--
		buf[i] = byte('0' + n%10)
		n /= 10
	}
	return string(buf[i:])
}

func expandHome(raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "~" || strings.HasPrefix(raw, "~/") {
		if home, err := os.UserHomeDir(); err == nil {
			if raw == "~" {
				return home
			}
			return filepath.Join(home, raw[2:])
		}
	}
	return raw
}

func resolvePath(p string) string {
	if real, err := filepath.EvalSymlinks(p); err == nil {
		return real
	}
	if abs, err := filepath.Abs(p); err == nil {
		return abs
	}
	return filepath.Clean(p)
}

func (s *Service) target(raw string) string {
	p := expandHome(raw)
	if p == "" {
		return ""
	}
	for _, f := range s.ruleFiles() {
		if resolvePath(p) == resolvePath(f.path) {
			return p
		}
	}
	return ""
}

func locate(path string, line int, hash string) ([]string, block, map[string]any) {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil, block{}, map[string]any{"code": "not-found", "message": "这个规则文件读不到了"}
	}
	lines, blocks := parse(string(raw))
	for _, b := range blocks {
		if b.line != line {
			continue
		}
		if hash != "" && b.hash != hash {
			return nil, block{}, map[string]any{"code": "stale", "message": "这条规则已经被改过，刷新一下再编辑"}
		}
		return lines, b, nil
	}
	return nil, block{}, map[string]any{"code": "stale", "message": "这条规则已经不在了，刷新一下再看"}
}

func formatBlock(text string) []string {
	rawLines := strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n")
	out := make([]string, len(rawLines))
	for i, l := range rawLines {
		out[i] = strings.TrimRightFunc(l, unicode.IsSpace)
	}
	for len(out) > 0 && strings.TrimSpace(out[0]) == "" {
		out = out[1:]
	}
	for len(out) > 0 && strings.TrimSpace(out[len(out)-1]) == "" {
		out = out[:len(out)-1]
	}
	return out
}

func writeAtomic(path, text string) error {
	target := resolvePath(path)
	tmp := filepath.Join(filepath.Dir(target), "."+filepath.Base(target)+".guard-tmp-"+itoa(os.Getpid())+"-"+itoa(int(time.Now().UnixNano())))
	if err := os.WriteFile(tmp, []byte(text), 0o644); err != nil {
		return err
	}
	defer os.Remove(tmp)
	return os.Rename(tmp, target)
}

func (s *Service) HandleEdit(rawPath string, line int, hash, text string) (map[string]any, string, string) {
	path := s.target(rawPath)
	if path == "" {
		return nil, "not-allowed", "只能改通用规则 AGENTS.md 或主机规则 host-rules.md"
	}
	if _, err := os.Stat(path); err != nil {
		return nil, "not-allowed", "只能改通用规则 AGENTS.md 或主机规则 host-rules.md"
	}
	body := strings.TrimSpace(text)
	if body == "" {
		return nil, "bad-request", "规则内容不能为空；要删掉这条请用删除"
	}
	if len([]rune(body)) > maxRuleText {
		return nil, "bad-request", "这条太长了（上限 4000 字）"
	}
	lines, b, ferr := locate(path, line, hash)
	if ferr != nil {
		return nil, ferr["code"].(string), ferr["message"].(string)
	}
	replacement := formatBlock(body)
	next := make([]string, 0, len(lines)-b.endLine+b.line-1+len(replacement))
	next = append(next, lines[:b.line-1]...)
	next = append(next, replacement...)
	next = append(next, lines[b.endLine:]...)
	if err := writeAtomic(path, strings.Join(next, "\n")); err != nil {
		return nil, "write-failed", "写回失败：" + err.Error()
	}
	return map[string]any{"ok": true, "file": path, "line": b.line, "text": strings.Join(replacement, "\n")}, "", ""
}

func (s *Service) HandleDelete(rawPath string, line int, hash string) (map[string]any, string, string) {
	path := s.target(rawPath)
	if path == "" {
		return nil, "not-allowed", "只能改通用规则 AGENTS.md 或主机规则 host-rules.md"
	}
	if _, err := os.Stat(path); err != nil {
		return nil, "not-allowed", "只能改通用规则 AGENTS.md 或主机规则 host-rules.md"
	}
	lines, b, ferr := locate(path, line, hash)
	if ferr != nil {
		return nil, ferr["code"].(string), ferr["message"].(string)
	}
	start, end := b.line-1, b.endLine
	if end < len(lines) && strings.TrimSpace(lines[end]) == "" && start > 0 && strings.TrimSpace(lines[start-1]) == "" {
		end++
	}
	next := make([]string, 0, len(lines))
	next = append(next, lines[:start]...)
	next = append(next, lines[end:]...)
	if err := writeAtomic(path, strings.Join(next, "\n")); err != nil {
		return nil, "write-failed", "写回失败：" + err.Error()
	}
	return map[string]any{"ok": true, "file": path, "line": b.line, "removed": b.text}, "", ""
}

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, s.listing())
}

type ruleBody struct {
	File string `json:"file"`
	Line int    `json:"line"`
	Hash string `json:"hash"`
	Text string `json:"text"`
}

func (s *Service) handleEdit(w http.ResponseWriter, r *http.Request) {
	var body ruleBody
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON，带上 file / line / hash")
		return
	}
	if strings.TrimSpace(body.Hash) == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 hash：请刷新规则列表后再改")
		return
	}
	payload, code, msg := s.HandleEdit(body.File, body.Line, body.Hash, body.Text)
	if payload == nil {
		gateway.Fail(w, http.StatusBadRequest, code, msg)
		return
	}
	gateway.OK(w, payload)
}

func (s *Service) handleDelete(w http.ResponseWriter, r *http.Request) {
	var body ruleBody
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON，带上 file / line / hash")
		return
	}
	if strings.TrimSpace(body.Hash) == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 hash：请刷新规则列表后再改")
		return
	}
	payload, code, msg := s.HandleDelete(body.File, body.Line, body.Hash)
	if payload == nil {
		gateway.Fail(w, http.StatusBadRequest, code, msg)
		return
	}
	gateway.OK(w, payload)
}
