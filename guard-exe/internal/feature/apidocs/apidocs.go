package apidocs

import (
	"encoding/json"
	"math"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/feature/tunnelaccess"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const usageRecentLimit = 10

type usageEvent struct {
	At  string `json:"at"`
	Src string `json:"src"`
}

type usageStat struct {
	Total  int            `json:"total"`
	Last   string         `json:"last"`
	Days   map[string]int `json:"days"`
	Recent []usageEvent   `json:"recent"`
}

type Service struct {
	docsDir string
	access  *tunnelaccess.Store

	usagePath    string
	usageMu      sync.Mutex
	usage        map[string]*usageStat
	deviceLookup func(id string) (string, bool)
	modelLookup  func(model string) (string, bool)
}

func DefaultUsageFile() string {
	for _, key := range []string{"FANGCUN_API_USAGE_FILE", "GUARD_API_USAGE_FILE"} {
		if v := strings.TrimSpace(os.Getenv(key)); v != "" {
			return v
		}
	}
	return filepath.Join(kernel.AIRoot(), "assets", "state", "api-usage.json")
}

func (s *Service) SetDeviceLookup(fn func(id string) (string, bool)) { s.deviceLookup = fn }

func (s *Service) SetModelLookup(fn func(model string) (string, bool)) { s.modelLookup = fn }

// androidModelFromUA 从 Android 默认 HttpURLConnection 的 User-Agent 里取机型代号：
// Dalvik/2.1.0 (Linux; U; Android 15; 25060RK16C Build/...)。
func androidModelFromUA(ua string) string {
	if !strings.Contains(ua, "Android") {
		return ""
	}
	parts := strings.Split(ua, ";")
	if len(parts) < 3 {
		return ""
	}
	model := strings.TrimSpace(parts[len(parts)-1])
	if i := strings.Index(model, " Build/"); i >= 0 {
		model = model[:i]
	} else if i := strings.Index(model, ")"); i >= 0 {
		model = model[:i]
	}
	model = strings.TrimSpace(model)
	if model == "" || strings.HasPrefix(strings.ToLower(model), "android") {
		return ""
	}
	return model
}

func DefaultDocsDir() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_API_DOCS_DIR")); v != "" {
		return v
	}
	if v := strings.TrimSpace(os.Getenv("GUARD_API_DOCS_DIR")); v != "" {
		return v
	}
	return filepath.Join(kernel.AIRoot(), "assets", "api-docs")
}

func New(access *tunnelaccess.Store) *Service {
	s := &Service{docsDir: DefaultDocsDir(), access: access, usagePath: DefaultUsageFile()}
	s.loadUsage()
	return s
}

func (s *Service) Register(g *gateway.Gateway) {
	g.SetObserver(s.observe)
	g.GET("/api/v1/api-docs", "接口文档（控制台 App 中枢页数据源）", s.handleList)
	g.GET("/api/v1/api-docs/md", "接口文档的静态 Markdown 正文", s.handleMD)
}

func (s *Service) loadUsage() {
	s.usage = map[string]*usageStat{}
	raw, err := os.ReadFile(s.usagePath)
	if err != nil || len(raw) == 0 {
		return
	}
	var doc map[string]*usageStat
	if json.Unmarshal(raw, &doc) != nil {
		return
	}
	for k, st := range doc {
		if st == nil {
			continue
		}
		if st.Days == nil {
			st.Days = map[string]int{}
		}
		s.usage[k] = st
	}
}

func (s *Service) observe(method, pattern string, r *http.Request) {
	s.record(method, pattern, s.sourceOf(r))
}

func (s *Service) sourceOf(r *http.Request) string {
	if id := strings.TrimSpace(r.Header.Get("X-Device-ID")); id != "" {
		if s.deviceLookup != nil {
			if name, ok := s.deviceLookup(id); ok && strings.TrimSpace(name) != "" {
				return name
			}
		}
		if model := androidModelFromUA(r.UserAgent()); model != "" {
			if s.modelLookup != nil {
				if name, ok := s.modelLookup(model); ok && strings.TrimSpace(name) != "" {
					return name
				}
			}
			return model
		}
		return "未登记设备"
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	ip := net.ParseIP(host)
	if host == "localhost" || (ip != nil && ip.IsLoopback()) {
		return "本机"
	}
	if ip != nil && isLocalInterfaceIP(ip) {
		return "tunnel"
	}
	return "lan"
}

var localIPsOnce sync.Once
var localIPs map[string]bool

func isLocalInterfaceIP(ip net.IP) bool {
	localIPsOnce.Do(func() {
		localIPs = map[string]bool{}
		addrs, _ := net.InterfaceAddrs()
		for _, a := range addrs {
			if n, ok := a.(*net.IPNet); ok && !n.IP.IsLoopback() {
				localIPs[n.IP.String()] = true
			}
		}
	})
	return localIPs[ip.String()]
}

func (s *Service) record(method, pattern, src string) {
	method = strings.ToUpper(strings.TrimSpace(method))
	pattern = strings.TrimSpace(pattern)
	if method == "" || pattern == "" {
		return
	}
	key := method + " " + pattern
	now := time.Now()
	day := now.Format("2006-01-02")
	event := usageEvent{At: now.Format("2006-01-02 15:04:05"), Src: src}
	s.usageMu.Lock()
	defer s.usageMu.Unlock()
	st := s.usage[key]
	if st == nil {
		st = &usageStat{Days: map[string]int{}}
		s.usage[key] = st
	}
	if st.Days == nil {
		st.Days = map[string]int{}
	}
	st.Total++
	st.Last = day
	st.Days[day]++
	st.Recent = append([]usageEvent{event}, st.Recent...)
	if len(st.Recent) > usageRecentLimit {
		st.Recent = st.Recent[:usageRecentLimit]
	}
	s.saveUsageLocked()
}

func (s *Service) saveUsageLocked() {
	_ = kernel.WriteJSONAtomic(s.usagePath, s.usage, 0o600)
}

type usageView struct {
	total   int
	recent7 int
	last    any
	recent  []any
}

func (s *Service) usageFor(key string, now time.Time) usageView {
	s.usageMu.Lock()
	defer s.usageMu.Unlock()
	st := s.usage[key]
	if st == nil {
		return usageView{recent: []any{}}
	}
	recent := make([]any, 0, len(st.Recent))
	for _, ev := range st.Recent {
		recent = append(recent, map[string]any{"at": ev.At, "src": ev.Src})
	}
	recent7 := 0
	for i := 0; i < 7; i++ {
		recent7 += st.Days[now.AddDate(0, 0, -i).Format("2006-01-02")]
	}
	var last any
	if len(st.Recent) > 0 {
		last = st.Recent[0].At
	} else if st.Last != "" {
		last = st.Last
	}
	return usageView{total: st.Total, recent7: recent7, last: last, recent: recent}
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
	now := time.Now()
	byMod := map[string][]map[string]any{}
	maxRecent7 := 0
	for _, rt := range routes {
		tunnel, locked := false, false
		if s.access != nil {
			tunnel, locked = s.access.StateOf(rt.Method, rt.Path)
		}
		u := s.usageFor(rt.Method+" "+rt.Path, now)
		if u.recent7 > maxRecent7 {
			maxRecent7 = u.recent7
		}
		item := map[string]any{
			"method": rt.Method, "path": rt.Path, "plane": rt.Plane,
			"purpose": rt.Purpose, "summary": rt.Purpose, "params": []any{},
			"heat": 0, "total": u.total, "lastUsed": u.last, "recent7": u.recent7, "recent": u.recent,
			"tunnel": tunnel, "tunnelLocked": locked,
		}
		byMod[rt.Module] = append(byMod[rt.Module], item)
	}
	for _, items := range byMod {
		for _, item := range items {
			r7, _ := item["recent7"].(int)
			if maxRecent7 > 0 && r7 > 0 {
				item["heat"] = math.Round(float64(r7)/float64(maxRecent7)*100) / 100
			}
		}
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
