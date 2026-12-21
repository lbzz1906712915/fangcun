package legacy

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
)

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/search/all", "统一检索（管理面）", s.handleSearchAll)
	g.GET("/v1/search/all", "分类检索", s.handleSearchAll)
	g.GET("/v1/search", "联网搜索", s.handleV1Search)
	g.GET("/v1/search/fetch", "抓取指定 URL 正文", s.handleV1SearchFetch)
	g.GET("/api/v1/websearch/status", "联网搜索服务自述", s.handleWebsearchStatus)
	g.POST("/api/v1/websearch/search", "多引擎网页搜索", s.handleWebsearchSearch)
	g.POST("/api/v1/websearch/fetch", "抓网页正文", s.handleWebsearchFetch)
	s.RegisterShare(g)
	g.GET("/api/v1/stocks/quotes", "A股实时报价", s.handleStocks)
	g.GET("/v1/components/{name}", "组件库·取一个组件", s.handleComponent)
	g.GET("/v1/api-doc/{module}", "内容库·读接口文档", s.handleAPIDoc)
	g.GET("/v1/catalog", "内部传输口：能力与项目目录", s.handleCatalog)
	s.registerGitSync(g)
	s.RegisterCompat(g)
}

// ---- 股票 ----

var stockSymbolRe = regexp.MustCompile(`(?i)^(sh|sz|bj)?[0-9]{6}$`)

func stockPrefix(s string) string {
	s = strings.ToLower(strings.TrimSpace(s))
	if strings.HasPrefix(s, "sh") || strings.HasPrefix(s, "sz") || strings.HasPrefix(s, "bj") {
		return s
	}
	switch {
	case strings.HasPrefix(s, "920"):
		return "bj" + s
	case strings.HasPrefix(s, "6"), strings.HasPrefix(s, "9"), strings.HasPrefix(s, "5"), strings.HasPrefix(s, "7"), strings.HasPrefix(s, "11"):
		return "sh" + s
	case strings.HasPrefix(s, "43"), strings.HasPrefix(s, "83"), strings.HasPrefix(s, "87"):
		return "bj" + s
	default:
		return "sz" + s
	}
}

func stockSession() string {
	now := time.Now().In(time.FixedZone("CST", 8*3600))
	if now.Weekday() == time.Saturday || now.Weekday() == time.Sunday {
		return "closed"
	}
	mins := now.Hour()*60 + now.Minute()
	if (mins >= 570 && mins <= 690) || (mins >= 780 && mins <= 900) {
		return "trading"
	}
	if mins < 570 {
		return "pre_open"
	}
	if mins < 930 {
		return "post_close_pending"
	}
	return "closed"
}

func fetchStock(symbol string) map[string]any {
	prefix := stockPrefix(symbol)
	code := prefix[2:]
	market := "0"
	if strings.HasPrefix(prefix, "sh") {
		market = "1"
	}
	u := fmt.Sprintf("https://push2.eastmoney.com/api/qt/stock/get?secid=%s.%s&fields=f43,f58,f60,f169,f170,f46,f44,f45", market, code)
	req, _ := http.NewRequest("GET", u, nil)
	req.Header.Set("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36")
	resp, err := (&http.Client{Timeout: 4 * time.Second}).Do(req)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return nil
	}
	var doc map[string]any
	if json.Unmarshal(raw, &doc) != nil {
		return nil
	}
	d, _ := doc["data"].(map[string]any)
	if d == nil {
		return nil
	}
	num := func(k string) any {
		v, ok := d[k].(float64)
		if !ok {
			return nil
		}
		return float64(int64(v/100*1000+0.5)) / 1000
	}
	name, _ := d["f58"].(string)
	return map[string]any{
		"symbol": strings.TrimPrefix(prefix, prefix[:2]), "name": name,
		"price": num("f43"), "preClose": num("f60"), "change": num("f169"), "pct": num("f170"),
		"open": num("f46"), "high": num("f44"), "low": num("f45"),
		"time": nil, "channel": "eastmoney",
	}
}

func (s *Service) handleStocks(w http.ResponseWriter, r *http.Request) {
	raw := strings.TrimSpace(r.URL.Query().Get("symbols"))
	if raw == "" {
		raw = strings.TrimSpace(r.URL.Query().Get("symbol"))
	}
	if raw == "" {
		gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "symbols 必填：逗号分隔的 6 位 A 股代码")
		return
	}
	seen := map[string]bool{}
	var codes []string
	for _, item := range regexp.MustCompile(`[,\s]+`).Split(raw, -1) {
		item = strings.TrimSpace(item)
		if item == "" {
			continue
		}
		if !stockSymbolRe.MatchString(item) {
			gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "symbol 必须是 6 位 A 股代码，可带 sh/sz/bj 前缀："+item)
			return
		}
		c := strings.ToLower(item)
		if len(c) > 6 {
			c = c[2:]
		}
		if !seen[c] {
			seen[c] = true
			codes = append(codes, c)
		}
	}
	if len(codes) == 0 {
		gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "symbols 必填")
		return
	}
	if len(codes) > 50 {
		gateway.Fail(w, http.StatusBadRequest, "invalid_symbol", "一次最多查 50 只")
		return
	}
	items := make([]map[string]any, len(codes))
	var wg sync.WaitGroup
	sem := make(chan bool, 8)
	for i, c := range codes {
		wg.Add(1)
		go func(idx int, code string) {
			defer wg.Done()
			sem <- true
			defer func() { <-sem }()
			it := fetchStock(code)
			if it != nil {
				it["symbol"] = code
				items[idx] = it
			}
		}(i, c)
	}
	wg.Wait()
	out := make([]map[string]any, 0, len(items))
	for _, it := range items {
		if it != nil {
			out = append(out, it)
		}
	}
	now := time.Now().In(time.FixedZone("CST", 8*3600)).Format("2006-01-02 15:04:05")
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "items": out, "fetchedAt": now, "session": stockSession(),
	})
}

// ---- 组件/接口文档 ----

func (s *Service) handleComponent(w http.ResponseWriter, r *http.Request) {
	name, _ := url.PathUnescape(gateway.Param(r, "name"))
	raw, err := os.ReadFile(filepath.Join(s.aiRoot, "assets", "components.json"))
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

// 给 schedule 服务使用的小工具：解析 int
func parseIntDefault(raw string, def int) int {
	if raw == "" {
		return def
	}
	if n, err := strconv.Atoi(raw); err == nil {
		return n
	}
	return def
}

func (s *Service) registerGitSync(g *gateway.Gateway) {
	g.POST("/v1/git/sync", "Git 资产盘点 / 提交 / 推送", func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
			gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
			return
		}
		var repos []string
		switch v := body["repos"].(type) {
		case []any:
			for _, it := range v {
				if sv, ok := it.(string); ok && strings.TrimSpace(sv) != "" {
					repos = append(repos, strings.TrimSpace(sv))
				}
			}
		case string:
			for _, it := range strings.Split(v, ",") {
				if it = strings.TrimSpace(it); it != "" {
					repos = append(repos, it)
				}
			}
		}
		if len(repos) < 1 || len(repos) > 10 {
			gateway.Fail(w, http.StatusBadRequest, "INVALID_REPOS", "repos 必须是 1-10 个仓库别名或绝对路径")
			return
		}
		apply, _ := body["apply"].(bool)
		msg, _ := body["message"].(string)
		if apply && strings.TrimSpace(msg) == "" {
			gateway.Fail(w, http.StatusBadRequest, "INVALID_MESSAGE", "apply=true 时 message 必填")
			return
		}
		script := filepath.Join(s.aiRoot, "Core", "scripts", "git", "asset-sync.py")
		if _, err := os.Stat(script); err != nil {
			gateway.Fail(w, http.StatusInternalServerError, "SCRIPT_MISSING", "同步脚本缺失")
			return
		}
		py := filepath.Join(s.aiRoot, "assets", "runtime", "python", "cpython-3.14.10", "bin", "python3.14")
		if _, err := os.Stat(py); err != nil {
			py = "python3"
		}
		args := []string{script, "--repos", strings.Join(repos, ",")}
		if apply {
			args = append(args, "--apply", "--message", msg)
		}
		if force, _ := body["force"].(bool); force {
			args = append(args, "--force")
		}
		out := &strings.Builder{}
		errb := &strings.Builder{}
		cmd := exec.Command(py, args...)
		cmd.Dir = filepath.Join(s.aiRoot, "Core")
		cmd.Stdout, cmd.Stderr = out, errb
		if err := cmd.Run(); err != nil {
			gateway.Fail(w, http.StatusBadGateway, "GIT_SYNC_FAILED", strings.TrimSpace(errb.String()+" "+err.Error()))
			return
		}
		var payload map[string]any
		if err := json.Unmarshal([]byte(out.String()), &payload); err != nil {
			gateway.Fail(w, http.StatusBadGateway, "GIT_SYNC_INVALID_JSON", "Git 同步返回格式无效")
			return
		}
		if _, ok := payload["ok"]; !ok {
			payload["ok"] = true
		}
		gateway.WriteJSON(w, http.StatusOK, payload)
	})
}
