package portal

import (
	"net/http"
	"net/http/httputil"
	"net/url"
	"strings"

	"fangcun-guard/internal/gateway"
)

// 本机独立 Web 服务在方寸网关上的挂载点：公网走现有隧道（16178 → 8888）即可访问，
// 不用为每个项目单独开 frp 端口。
var apps = []struct {
	Prefix string
	Target string
	Name   string
}{
	{Prefix: "/hetu", Target: "http://127.0.0.1:8080", Name: "河图"},
}

func Register(g *gateway.Gateway) {
	for _, app := range apps {
		target, err := url.Parse(app.Target)
		if err != nil || target.Host == "" {
			continue
		}
		prefix := strings.TrimSuffix(app.Prefix, "/")
		proxy := httputil.NewSingleHostReverseProxy(target)
		base := proxy.Director
		proxy.Director = func(r *http.Request) {
			p := strings.TrimPrefix(r.URL.Path, prefix)
			if p == "" {
				p = "/"
			}
			base(r)
			r.URL.Path = p
			r.URL.RawPath = ""
			r.Host = target.Host
		}
		root := func(w http.ResponseWriter, r *http.Request) {
			if r.URL.Path != prefix+"/" {
				http.Redirect(w, r, prefix+"/", http.StatusFound)
				return
			}
			proxy.ServeHTTP(w, r)
		}
		for _, m := range []string{http.MethodGet, http.MethodPost, http.MethodPut, http.MethodDelete} {
			g.Handle(m, prefix+"/{path...}", app.Name+"（网页与接口）", proxy.ServeHTTP)
		}
		g.GET(prefix, app.Name+"（网页入口）", root)
	}
}
