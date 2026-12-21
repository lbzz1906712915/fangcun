package apidocs

import (
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"

	"fangcun-guard/internal/feature/tunnelaccess"
	"fangcun-guard/internal/gateway"
)

type Service struct {
	docsDir string
	access  *tunnelaccess.Store
}

func DefaultDocsDir() string {
	home, _ := os.UserHomeDir()
	if v := strings.TrimSpace(os.Getenv("FANGCUN_API_DOCS_DIR")); v != "" {
		return v
	}
	if v := strings.TrimSpace(os.Getenv("GUARD_API_DOCS_DIR")); v != "" {
		return v
	}
	return filepath.Join(home, "Project", "assets", "api-docs")
}

func New(access *tunnelaccess.Store) *Service {
	return &Service{docsDir: DefaultDocsDir(), access: access}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/api-docs", "接口文档（控制台 App 中枢页数据源）", s.handleList)
	g.GET("/api/v1/api-docs/md", "接口文档的静态 Markdown 正文", s.handleMD)
}

var moduleOrder = []string{"状态", "资产", "日志", "隧道", "额度", "模型", "文件", "规则", "技能",
	"定时任务", "指尖跟踪", "早听", "Bridge 聊天", "行情", "记忆", "组件", "安卓",
	"联网搜索", "Git", "密钥", "浏览器", "系统"}

var routeOpenRe = regexp.MustCompile(`^<!-- route: ([A-Z]+) (\S+) -->$`)

type routeDoc struct {
	Module   string
	Method   string
	Path     string
	Plane    string
	Purpose  string
	Markdown string
	Updated  string
}

func (s *Service) parseFile(path string) []routeDoc {
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil
	}
	text := string(raw)
	module := strings.TrimSuffix(filepath.Base(path), ".md")
	info, _ := os.Stat(path)
	updated := ""
	if info != nil {
		updated = info.ModTime().UTC().Format(time.RFC3339)
	}
	lines := strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n")
	var out []routeDoc
	in := false
	var method, p string
	var buf []string
	flush := func() {
		body := strings.Join(buf, "\n")
		body = strings.TrimSpace(body) + "\n"
		plane := "mgmt"
		if strings.Contains(body, "所属面：工具面") {
			plane = "tools"
		}
		out = append(out, routeDoc{
			Module: module, Method: method, Path: p, Plane: plane,
			Purpose: purposeOf(body), Markdown: body, Updated: updated,
		})
	}
	for _, line := range lines {
		if in {
			if strings.TrimSpace(line) == "<!-- /route -->" {
				if method != "" && p != "" {
					flush()
				}
				in = false
				buf = nil
				method, p = "", ""
				continue
			}
			buf = append(buf, line)
			continue
		}
		if m := routeOpenRe.FindStringSubmatch(strings.TrimSpace(line)); m != nil {
			in = true
			method, p = m[1], m[2]
			buf = []string{}
		}
	}
	return out
}

func purposeOf(block string) string {
	idx := strings.Index(block, "### 说明")
	if idx < 0 {
		return ""
	}
	rest := block[idx:]
	rest = strings.TrimPrefix(rest, "### 说明")
	lines := strings.Split(rest, "\n")
	var parts []string
	for _, l := range lines {
		t := strings.TrimSpace(l)
		if t == "" {
			if len(parts) > 0 {
				break
			}
			continue
		}
		if strings.HasPrefix(t, "标签：") || strings.HasPrefix(t, "所属面：") || strings.HasPrefix(t, "<!--") {
			break
		}
		parts = append(parts, t)
		if len([]rune(strings.Join(parts, " "))) > 120 {
			break
		}
	}
	text := strings.Join(parts, " ")
	if len([]rune(text)) > 140 {
		text = string([]rune(text)[:140]) + "…"
	}
	return text
}

func (s *Service) allRoutes() ([]routeDoc, []string) {
	entries, err := os.ReadDir(s.docsDir)
	if err != nil {
		return nil, nil
	}
	byMod := map[string][]routeDoc{}
	var names []string
	for _, e := range entries {
		if e.IsDir() || !strings.HasSuffix(e.Name(), ".md") {
			continue
		}
		mod := strings.TrimSuffix(e.Name(), ".md")
		docs := s.parseFile(filepath.Join(s.docsDir, e.Name()))
		byMod[mod] = docs
		names = append(names, mod)
	}
	order := []string{}
	seen := map[string]bool{}
	for _, m := range moduleOrder {
		if _, ok := byMod[m]; ok {
			order = append(order, m)
			seen[m] = true
		}
	}
	var rest []string
	for _, m := range names {
		if !seen[m] {
			rest = append(rest, m)
		}
	}
	sort.Strings(rest)
	order = append(order, rest...)
	var routes []routeDoc
	for _, m := range order {
		routes = append(routes, byMod[m]...)
	}
	return routes, order
}

func (s *Service) Modules() []map[string]any {
	routes, order := s.allRoutes()
	byMod := map[string][]map[string]any{}
	for _, rt := range routes {
		byMod[rt.Module] = append(byMod[rt.Module], map[string]any{
			"method": rt.Method, "path": rt.Path, "purpose": rt.Purpose, "plane": rt.Plane,
		})
	}
	out := make([]map[string]any, 0, len(order))
	for _, m := range order {
		out = append(out, map[string]any{"name": m, "routes": byMod[m]})
	}
	return out
}

func (s *Service) handleList(w http.ResponseWriter, r *http.Request) {
	routes, order := s.allRoutes()
	byMod := map[string][]map[string]any{}
	for _, rt := range routes {
		tunnel, locked := false, false
		if s.access != nil {
			tunnel, locked = s.access.StateOf(rt.Method, rt.Path)
		}
		item := map[string]any{
			"method": rt.Method, "path": rt.Path, "plane": rt.Plane,
			"purpose": rt.Purpose, "summary": rt.Purpose, "params": []any{},
			"heat": 0, "total": 0, "lastUsed": nil, "recent7": 0, "recent": []any{},
			"tunnel": tunnel, "tunnelLocked": locked,
		}
		byMod[rt.Module] = append(byMod[rt.Module], item)
	}
	modules := make([]map[string]any, 0, len(order))
	for _, m := range order {
		modules = append(modules, map[string]any{"name": m, "routes": byMod[m]})
	}
	gateway.OK(w, map[string]any{"modules": modules})
}

func (s *Service) handleMD(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	module := strings.TrimSpace(q.Get("module"))
	method := strings.ToUpper(strings.TrimSpace(q.Get("method")))
	path := strings.TrimSpace(q.Get("path"))
	if module != "" {
		full := filepath.Join(s.docsDir, module+".md")
		raw, err := os.ReadFile(full)
		if err != nil {
			gateway.Fail(w, 404, "not-found", "没有这个模块："+module)
			return
		}
		gateway.OK(w, map[string]any{"module": module, "markdown": string(raw)})
		return
	}
	if method != "" && path != "" {
		routes, _ := s.allRoutes()
		for _, rt := range routes {
			if rt.Method == method && rt.Path == path {
				gateway.OK(w, map[string]any{
					"method": rt.Method, "path": rt.Path, "module": rt.Module,
					"markdown": rt.Markdown, "updated": rt.Updated,
				})
				return
			}
		}
		gateway.Fail(w, 404, "not-found", "静态文档里没有这条接口")
		return
	}
	entries, _ := os.ReadDir(s.docsDir)
	names := []string{}
	for _, e := range entries {
		if !e.IsDir() && strings.HasSuffix(e.Name(), ".md") {
			names = append(names, strings.TrimSuffix(e.Name(), ".md"))
		}
	}
	sort.Strings(names)
	gateway.OK(w, map[string]any{"modules": names})
}
