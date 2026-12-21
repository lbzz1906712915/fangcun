package gateway

import "net/http"

func (g *Gateway) handleHelp(w http.ResponseWriter, _ *http.Request) {
	OK(w, map[string]any{
		"service": g.name,
		"name":    "方寸",
		"version": g.version,
		"edition": g.edition,
		"routes":  g.Routes(),
	})
}

// AttachMeta registers the self-description endpoints after all features have
// registered their own routes so /help sees the complete list.
func (g *Gateway) AttachMeta() {
	g.Handle(http.MethodGet, "/", "服务自述与接口清单", g.handleHelp)
	g.Handle(http.MethodGet, "/help", "服务自述与接口清单", g.handleHelp)
	g.Handle(http.MethodGet, "/api/v1/help", "服务自述与接口清单", g.handleHelp)
}
