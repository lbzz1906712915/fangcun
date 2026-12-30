package downloads

import (
	"encoding/json"
	"fmt"
	"io"
	"mime"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Service struct {
	root   string
	tunnel func() (string, int)
}

func DefaultRoot() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_DL_DIR")); v != "" {
		return v
	}
	if v := strings.TrimSpace(os.Getenv("GUARD_DL_ROOT")); v != "" {
		return v
	}
	return filepath.Join(kernel.AIRoot(), "assets", "dl")
}

func New(root string, tunnel func() (string, int)) *Service {
	return &Service{root: root, tunnel: tunnel}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/dl/{file}", "安装包下载与 App 更新清单", s.handleGet)
	g.Handle(http.MethodHead, "/dl/{file}", "安装包下载与 App 更新清单", s.handleGet)
	g.GET("/dl/runtime/{rest...}", "运行时环境包清单与安装包下载", s.handleRuntime)
	g.Handle(http.MethodHead, "/dl/runtime/{rest...}", "运行时环境包清单与安装包下载", s.handleRuntime)
	g.GET("/dl/modules/{rest...}", "独立模块包清单与安装包下载", s.handleModules)
	g.Handle(http.MethodHead, "/dl/modules/{rest...}", "独立模块包清单与安装包下载", s.handleModules)
	g.GET("/dl/plugins/{rest...}", "方寸 App 热更模块清单与 DEX 包下载", s.handlePlugins)
	g.Handle(http.MethodHead, "/dl/plugins/{rest...}", "方寸 App 热更模块清单与 DEX 包下载", s.handlePlugins)
}

// handlePlugins 托管 App 底座热更模块：/dl/plugins/index.json、各模块 manifest.json 与 dex。
func (s *Service) handlePlugins(w http.ResponseWriter, r *http.Request) {
	s.serveSubtree(w, r, filepath.Join(s.root, "plugins"))
}

// handleModules 托管 /dl/modules/index.json、各包 manifest.json 与 zip 安装包。
func (s *Service) handleModules(w http.ResponseWriter, r *http.Request) {
	s.serveSubtree(w, r, filepath.Join(s.root, "modules"))
}

// handleRuntime 托管 /dl/runtime/<id>/manifest.json 及该环境的安装包文件。
func (s *Service) handleRuntime(w http.ResponseWriter, r *http.Request) {
	s.serveSubtree(w, r, filepath.Join(s.root, "runtime"))
}

func (s *Service) serveSubtree(w http.ResponseWriter, r *http.Request, base string) {
	rest := strings.Trim(gateway.Param(r, "rest"), "/")
	if rest == "" || strings.Contains(rest, "\\") || strings.Contains(rest, "\x00") {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	for _, seg := range strings.Split(rest, "/") {
		if seg == "" || seg == "." || seg == ".." {
			gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
			return
		}
	}
	target := filepath.Join(base, filepath.FromSlash(rest))
	absBase, err1 := filepath.Abs(base)
	absTarget, err2 := filepath.Abs(target)
	if err1 != nil || err2 != nil || (absTarget != absBase && !strings.HasPrefix(absTarget, absBase+string(os.PathSeparator))) {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	f, err := os.Open(absTarget)
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	defer f.Close()
	stat, err := f.Stat()
	if err != nil || stat.IsDir() {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	ctype := mime.TypeByExtension(filepath.Ext(absTarget))
	if ctype == "" {
		ctype = "application/octet-stream"
	}
	w.Header().Set("Content-Type", ctype)
	if filepath.Base(absTarget) != "manifest.json" {
		w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"`, filepath.Base(absTarget)))
	}
	w.Header().Set("Cache-Control", "no-store")
	http.ServeContent(w, r, filepath.Base(absTarget), stat.ModTime(), f)
}

func firstLANIP() string {
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return ""
	}
	out := []string{}
	for _, a := range addrs {
		ipnet, ok := a.(*net.IPNet)
		if !ok || ipnet.IP.IsLoopback() {
			continue
		}
		if ip4 := ipnet.IP.To4(); ip4 != nil && !ip4.IsLinkLocalUnicast() {
			out = append(out, ip4.String())
		}
	}
	if len(out) == 0 {
		return ""
	}
	sort.Strings(out)
	return out[0]
}

func (s *Service) handleGet(w http.ResponseWriter, r *http.Request) {
	name := gateway.Param(r, "file")
	if name == "" || name == "." || name == ".." || name != filepath.Base(name) ||
		strings.ContainsAny(name, `/\`) {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	target := filepath.Join(s.root, name)
	if name == "versions.json" {
		s.serveVersions(w, r, target)
		return
	}
	f, err := os.Open(target)
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	defer f.Close()
	stat, err := f.Stat()
	if err != nil || stat.IsDir() {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	ctype := mime.TypeByExtension(filepath.Ext(name))
	if ctype == "" {
		ctype = "application/octet-stream"
	}
	w.Header().Set("Content-Type", ctype)
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"`, name))
	http.ServeContent(w, r, name, stat.ModTime(), f)
}

func (s *Service) serveVersions(w http.ResponseWriter, r *http.Request, target string) {
	f, err := os.Open(target)
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	defer f.Close()
	raw, err := io.ReadAll(io.LimitReader(f, 4<<20))
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "manifest-unreadable", "更新清单读取失败")
		return
	}
	var doc map[string]any
	if err := json.Unmarshal(raw, &doc); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "manifest-unreadable", "更新清单解析失败")
		return
	}
	tunnelURL := ""
	if s.tunnel != nil {
		if addr, port := s.tunnel(); addr != "" && port > 0 {
			scheme := "http"
			if net.ParseIP(strings.TrimSpace(addr)) == nil {
				scheme = "https"
			}
			tunnelURL = fmt.Sprintf("%s://%s:%d/", scheme, addr, port)
		}
	}
	routes := []map[string]any{}
	if ip := firstLANIP(); ip != "" {
		routes = append(routes, map[string]any{
			"name": "lan", "baseUrl": fmt.Sprintf("http://%s:8888/", ip),
			"transport": "lan", "priority": 10,
		})
	}
	if tunnelURL != "" {
		routes = append(routes, map[string]any{
			"name": "frp", "baseUrl": tunnelURL, "transport": "frp", "priority": 20,
		})
		doc["tunnel"] = strings.TrimRight(tunnelURL, "/")
	}
	doc["routes"] = routes
	out, err := json.Marshal(doc)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "manifest-unreadable", "更新清单解析失败")
		return
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	if r.Method != http.MethodHead {
		_, _ = w.Write(out)
	}
}
