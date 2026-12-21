package autostart

import (
	"net/http"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

type Service struct {
	paths kernel.Paths
	log   *kernel.Logger
}

func New(paths kernel.Paths, log *kernel.Logger) *Service {
	return &Service{paths: paths, log: log}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/autostart", "读取开机自启状态", s.handleGet)
	g.PUT("/api/v1/autostart", "设置开机自启", s.handlePut)
}

func (s *Service) handleGet(w http.ResponseWriter, _ *http.Request) {
	enabled, detail := platform.AutostartStatus(s.paths.Executable)
	gateway.OK(w, map[string]any{"enabled": enabled, "detail": detail, "executable": s.paths.Executable})
}

func (s *Service) handlePut(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Enabled bool `json:"enabled"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if err := platform.SetAutostart(body.Enabled, s.paths.Executable); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "autostart-failed", err.Error())
		return
	}
	enabled, detail := platform.AutostartStatus(s.paths.Executable)
	gateway.OK(w, map[string]any{"enabled": enabled, "detail": detail})
}
