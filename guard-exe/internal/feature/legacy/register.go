package legacy

import (
	"encoding/json"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"

	"fangcun-guard/internal/gateway"
)

func (s *Service) RegisterSearch(g *gateway.Gateway) {
	g.GET("/api/v1/search/all", "统一检索（管理面）", s.handleSearchAll)
	g.GET("/v1/search", "联网搜索", s.handleV1Search)
	g.GET("/v1/search/fetch", "抓取指定 URL 正文", s.handleV1SearchFetch)
	g.GET("/api/v1/websearch/status", "联网搜索服务自述", s.handleWebsearchStatus)
}

func (s *Service) RegisterContent(g *gateway.Gateway) {
	g.GET("/v1/components/{name}", "组件库·取一个组件", s.handleComponent)
	g.GET("/v1/api-doc/{module}", "内容库·读接口文档", s.handleAPIDoc)
	g.GET("/v1/catalog", "内部传输口：能力与项目目录", s.handleCatalog)
}

// ---- 组件/接口文档 ----

func (s *Service) handleComponent(w http.ResponseWriter, r *http.Request) {
	name, _ := url.PathUnescape(gateway.Param(r, "name"))
	raw, err := os.ReadFile(filepath.Join(s.aiRoot, "agent", "assets", "components.json"))
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "component-index-missing", "组件索引不存在")
		return
	}
	var doc struct {
		Components []map[string]any `json:"components"`
	}
	if json.Unmarshal(raw, &doc) != nil {
		gateway.Fail(w, http.StatusInternalServerError, "component-index-broken", "组件索引损坏")
		return
	}
	for _, c := range doc.Components {
		if c["name"] == name || c["zh"] == name {
			out := map[string]any{"ok": true}
			for k, v := range c {
				out[k] = v
			}
			gateway.WriteJSON(w, http.StatusOK, out)
			return
		}
	}
	gateway.Fail(w, http.StatusNotFound, "not-found", "组件不存在："+name)
}

func (s *Service) handleAPIDoc(w http.ResponseWriter, r *http.Request) {
	module, _ := url.PathUnescape(gateway.Param(r, "module"))
	if module == "" || strings.ContainsAny(module, `/\`) || strings.Contains(module, "..") {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "module 不合法")
		return
	}
	raw, err := os.ReadFile(filepath.Join(s.aiRoot, "assets", "api-docs", module+".md"))
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个模块："+module)
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "module": module, "markdown": string(raw)})
}

func (s *Service) handleCatalog(w http.ResponseWriter, r *http.Request) {
	kind := strings.TrimSpace(r.URL.Query().Get("kind"))
	if kind == "" {
		kind = "capabilities"
	}
	if kind == "projects" {
		projects := []map[string]any{
			{"id": "service-manager", "name": "守护 服务管理器", "packageName": "com.lbzz.servicemanager"},
			{"id": "component-library", "name": "控制台", "packageName": "com.lbzz.componentlibrary"},
			{"id": "browser", "name": "浏览器", "packageName": "com.lbzz.browser"},
			{"id": "music", "name": "音乐", "packageName": "com.lbzz.music"},
		}
		gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "projects": projects})
		return
	}
	if kind != "capabilities" {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "kind 必须是 capabilities 或 projects")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "capabilities": []any{}})
}
