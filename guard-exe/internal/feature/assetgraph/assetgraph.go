package assetgraph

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

	"fangcun-guard/internal/feature/apidocs"
	"fangcun-guard/internal/feature/memory"
	"fangcun-guard/internal/gateway"
)

type UnitsFunc func() []map[string]any

type Service struct {
	mem     *memory.Service
	api     *apidocs.Service
	units   UnitsFunc
	mu      sync.Mutex
	at      time.Time
	payload map[string]any
	aiRoot  string
}

func New(mem *memory.Service, api *apidocs.Service, units UnitsFunc) *Service {
	home, _ := os.UserHomeDir()
	root := strings.TrimSpace(os.Getenv("FANGCUN_AI_ROOT"))
	if root == "" {
		root = strings.TrimSpace(os.Getenv("GUARD_AI_ROOT"))
	}
	if root == "" {
		root = filepath.Join(home, "Project")
	}
	return &Service{mem: mem, api: api, units: units, aiRoot: root}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/asset-graph", "资产全景图（四域资产节点与真实关系边）", s.handleGraph)
}

var domains = []map[string]any{
	{"id": "knowledge", "name": "知识", "caption": "长期记忆", "color": "#5AD1C8"},
	{"id": "capability", "name": "能力", "caption": "技能、组件与工具", "color": "#7FB4FF"},
	{"id": "interface", "name": "接口", "caption": "功能模块与路由", "color": "#C08BFF"},
	{"id": "runtime", "name": "运行", "caption": "服务、任务与运行时", "color": "#F3C46B"},
}

var pages = map[string]string{
	"home": "仪表盘", "memory": "记忆", "files": "文件", "dev": "组件库",
	"library": "组件库", "api": "中枢", "browser": "浏览器 · 应用",
}

var hubs = []map[string]any{
	{"id": "hub:memory", "domain": "knowledge", "name": "记忆", "page": "memory", "hint": "侧边栏「记忆」", "val": 26},
	{"id": "hub:skill", "domain": "capability", "name": "技能", "page": "files", "hint": "侧边栏「文件」→ AI → assets → skill", "val": 18},
	{"id": "hub:component", "domain": "capability", "name": "组件", "page": "library", "hint": "侧边栏「组件库」", "val": 22},
	{"id": "hub:tool", "domain": "capability", "name": "工具", "page": "browser", "hint": "浏览器 App 的「应用」栏（含 H5 插件）", "val": 16},
	{"id": "hub:api", "domain": "interface", "name": "功能接口", "page": "api", "hint": "侧边栏「中枢」（按模块分组的接口清单）", "val": 30},
	{"id": "hub:service", "domain": "runtime", "name": "服务", "page": "home", "hint": "首页服务卡片与启停", "val": 16},
	{"id": "hub:task", "domain": "runtime", "name": "定时任务", "page": "home", "hint": "首页定时任务卡", "val": 12},
	{"id": "hub:runtime", "domain": "runtime", "name": "运行时", "page": "home", "hint": "首页环境卡", "val": 10},
	{"id": "hub:project", "domain": "runtime", "name": "项目", "page": "home", "hint": "首页项目卡", "val": 6},
	{"id": "hub:device", "domain": "runtime", "name": "设备", "page": "home", "hint": "首页设备卡", "val": 6},
	{"id": "hub:internal", "domain": "runtime", "name": "进程内 API", "page": "home", "hint": "首页服务卡片", "val": 6},
}

func (s *Service) handleGraph(w http.ResponseWriter, r *http.Request) {
	force := r.URL.Query().Get("force")
	forceFlag := force == "1" || force == "true" || force == "yes"
	s.mu.Lock()
	if !forceFlag && s.payload != nil && time.Since(s.at) < 60*time.Second {
		p := s.payload
		s.mu.Unlock()
		gateway.WriteJSON(w, 200, p)
		return
	}
	s.mu.Unlock()
	payload := s.build()
	s.mu.Lock()
	s.at = time.Now()
	s.payload = payload
	s.mu.Unlock()
	gateway.WriteJSON(w, 200, payload)
}

func (s *Service) build() map[string]any {
	nodes := []map[string]any{}
	links := []map[string]any{}
	warnings := []string{}
	seen := map[string]bool{}
	hubDomain := map[string]string{}
	for _, h := range hubs {
		hubDomain[h["id"].(string)] = h["domain"].(string)
	}
	var node func(id, kind, name, hub string, val int, desc string, page any, extra map[string]any)
	node = func(id, kind, name, hub string, val int, desc string, page any, extra map[string]any) {
		if seen[id] {
			return
		}
		seen[id] = true
		domain := hub
		if d, ok := hubDomain[hub]; ok {
			domain = d
		}
		hubID := ""
		if _, ok := hubDomain[hub]; ok {
			hubID = hub
		}
		n := map[string]any{
			"id": id, "kind": kind, "name": name, "domain": domain, "hub": hubID,
			"val": val, "desc": desc, "page": page,
		}
		for k, v := range extra {
			n[k] = v
		}
		nodes = append(nodes, n)
	}
	link := func(src, dst, kind string) {
		if seen[src] && seen[dst] {
			links = append(links, map[string]any{"source": src, "target": dst, "kind": kind})
		}
	}
	for _, d := range domains {
		id := "domain:" + d["id"].(string)
		node(id, "domain", d["name"].(string), d["id"].(string), 40, d["caption"].(string), nil,
			map[string]any{"domain_id": d["id"], "hint": "骨架分组：点开它的枢纽看具体入口"})
	}
	coreID := "core:ai"
	seen[coreID] = true
	nodes = append(nodes, map[string]any{
		"id": coreID, "kind": "ai", "name": "AI", "domain": "", "hub": "", "val": 130,
		"desc": "总控入口：说清要做什么，它按记忆、文档、技能、组件、接口与运行单元的现状来答复，不必你自己一处处去翻。",
		"page": nil, "hint": "图谱中心：可以直接调取四域的资产", "center": true,
	})
	for _, d := range domains {
		link(coreID, "domain:"+d["id"].(string), "core")
	}
	for _, h := range hubs {
		page := pages[h["page"].(string)]
		node(h["id"].(string), "hub", h["name"].(string), h["domain"].(string), h["val"].(int), h["hint"].(string), page,
			map[string]any{"hint": h["hint"]})
		link(h["id"].(string), "domain:"+h["domain"].(string), "domain")
	}
	// memory
	if s.mem != nil {
		for _, doc := range s.mem.IndexItems() {
			file, _ := doc["file"].(string)
			name, _ := doc["name"].(string)
			if name == "" {
				name = file
			}
			desc, _ := doc["description"].(string)
			group, _ := doc["group"].(string)
			updated, _ := doc["updated"].(string)
			id := "mem:" + file
			node(id, "memory", name, "hub:memory", 4, desc, pages["memory"],
				map[string]any{"ref": file, "group": group, "updated": updated})
			link(id, "hub:memory", "contains")
		}
		for _, pair := range s.mem.ClaimLinks() {
			link("mem:"+pair[0], "mem:"+pair[1], "claim")
		}
	}
	// skills
	skillRoot := filepath.Join(s.aiRoot, "agent", "assets", "skill")
	if entries, err := os.ReadDir(skillRoot); err == nil {
		for _, e := range entries {
			name := e.Name()
			if !e.IsDir() || strings.HasPrefix(name, ".") || strings.HasPrefix(name, "_") {
				continue
			}
			desc := ""
			if raw, err := os.ReadFile(filepath.Join(skillRoot, name, "SKILL.md")); err == nil {
				text := string(raw)
				if idx := strings.Index(text, "\n---"); idx > 0 {
					head := text[:idx]
					re := regexp.MustCompile(`(?m)^description:\s*(.*)$`)
					if m := re.FindStringSubmatch(head); len(m) > 1 {
						desc = strings.Trim(strings.TrimSpace(m[1]), `"'`)
					}
				}
			}
			id := "skill:" + name
			node(id, "skill", name, "hub:skill", 6, desc, pages["files"],
				map[string]any{"ref": name, "hint": "assets/skill/" + name + "/SKILL.md"})
			link(id, "hub:skill", "contains")
		}
	} else {
		warnings = append(warnings, "技能不可用："+err.Error())
	}
	// components
	if raw, err := os.ReadFile(filepath.Join(s.aiRoot, "assets", "components.json")); err == nil {
		var doc struct {
			Components []map[string]any `json:"components"`
		}
		if json.Unmarshal(raw, &doc) == nil {
			for _, item := range doc.Components {
				name, _ := item["name"].(string)
				zh, _ := item["zh"].(string)
				if zh == "" {
					zh = name
				}
				purpose, _ := item["purpose"].(string)
				params, _ := item["params"].(string)
				id := "comp:" + name
				node(id, "component", zh, "hub:component", 3, purpose, pages["library"],
					map[string]any{"ref": name, "code": params})
				link(id, "hub:component", "contains")
			}
		}
	} else {
		warnings = append(warnings, "组件索引不可用："+err.Error())
	}
	// tools (from core tool manifest if available)
	if raw, err := os.ReadFile(filepath.Join(s.aiRoot, "Core", "guard", "tool_manifest.py")); err == nil && len(raw) > 0 {
		// best-effort: no python import; leave tools empty without warning
		_ = raw
	}
	// APIs
	if s.api != nil {
		for _, mod := range s.api.Modules() {
			modName := mod["name"].(string)
			routes, _ := mod["routes"].([]map[string]any)
			mid := "api:" + modName
			node(mid, "module", modName, "hub:api", 12, fmt.Sprintf("%d 条接口", len(routes)), pages["api"],
				map[string]any{"ref": modName})
			link(mid, "hub:api", "contains")
			for _, rt := range routes {
				method, _ := rt["method"].(string)
				path, _ := rt["path"].(string)
				purpose, _ := rt["purpose"].(string)
				id := "route:" + method + ":" + path
				node(id, "route", path, "hub:api", 2, method+" "+purpose, pages["api"],
					map[string]any{"ref": method + " " + path, "method": method, "module": modName})
				link(id, mid, "contains")
			}
		}
	}
	// units
	unitHub := map[string]string{
		"service": "hub:service", "task": "hub:task", "runtime": "hub:runtime",
		"project": "hub:project", "device": "hub:device", "api": "hub:internal",
	}
	if s.units != nil {
		units := s.units()
		for _, u := range units {
			kind, _ := u["kind"].(string)
			hub, ok := unitHub[kind]
			if !ok {
				continue
			}
			idv, _ := u["id"].(string)
			name, _ := u["name"].(string)
			if name == "" {
				name = idv
			}
			status, _ := u["status"].(string)
			id := "unit:" + idv
			node(id, "unit", name, hub, 5, kind+" · "+status, pages["home"],
				map[string]any{"ref": idv, "unit_kind": kind, "status": status})
			link(id, hub, "contains")
		}
		for _, u := range units {
			idv, _ := u["id"].(string)
			if deps, ok := u["dependsOn"].([]string); ok {
				for _, dep := range deps {
					link("unit:"+idv, "unit:"+dep, "depends")
				}
			}
		}
	}
	byDomain := map[string]int{}
	byKind := map[string]int{}
	byLink := map[string]int{}
	for _, n := range nodes {
		d, _ := n["domain"].(string)
		k, _ := n["kind"].(string)
		byDomain[d]++
		byKind[k]++
	}
	for _, l := range links {
		k, _ := l["kind"].(string)
		byLink[k]++
	}
	_ = sort.Strings
	return map[string]any{
		"ok": true, "domains": domains, "nodes": nodes, "links": links,
		"stats": map[string]any{
			"nodes": len(nodes), "links": len(links), "byDomain": byDomain, "byKind": byKind,
			"byLink": byLink, "generatedAt": time.Now().Format("2006-01-02T15:04:05"),
			"warnings": warnings,
		},
	}
}
