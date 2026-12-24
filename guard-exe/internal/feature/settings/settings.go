package settings

import (
	"errors"
	"net/http"
	"strings"
	"sync"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type TunnelConfig struct {
	ServerAddr string `json:"serverAddr"`
	ServerPort int    `json:"serverPort"`
	User       string `json:"user"`
	ProxyName  string `json:"proxyName"`
	RemotePort int    `json:"remotePort"`
	LocalPort  int    `json:"localPort,omitempty"`
}

type Settings struct {
	UpdateBase    string       `json:"updateBase"`
	UpdateProject string       `json:"updateProject"`
	Channel       string       `json:"channel"`
	AutoCheck     bool         `json:"autoCheck"`
	CheckInterval int          `json:"checkIntervalMin"`
	AutoRelaunch  bool         `json:"autoRelaunch"`
	Tunnel        TunnelConfig `json:"tunnel"`
}

var defaults = defaultSettings()

func defaultSettings() Settings {
	s := Settings{
		UpdateBase:    "http://8.137.212.122:16178",
		UpdateProject: "fangcun-backend-macos",
		Channel:       "stable",
		AutoCheck:     true,
		CheckInterval: 60,
		AutoRelaunch:  true,
		Tunnel: TunnelConfig{
			ServerAddr: "8.137.212.122",
			ServerPort: 1210,
			User:       "hPcCI57t4SPv",
			ProxyName:  "9QtTNAcVuTjG",
			RemotePort: 16178,
		},
	}
	applyPlatformDefaults(&s)
	return s
}

type Service struct {
	mu   sync.RWMutex
	path string
	cur  Settings
}

func New(path string) (*Service, error) {
	s := &Service{path: path, cur: defaults}
	if err := kernel.ReadJSON(path, &s.cur); err != nil {
		if writeErr := kernel.WriteJSONAtomic(path, s.cur, 0o600); writeErr != nil {
			return nil, writeErr
		}
	}
	if s.cur.UpdateBase == "" {
		s.cur.UpdateBase = defaults.UpdateBase
	}
	if s.cur.UpdateProject == "" {
		s.cur.UpdateProject = defaults.UpdateProject
	}
	if s.cur.Channel == "" {
		s.cur.Channel = defaults.Channel
	}
	if s.cur.CheckInterval <= 0 {
		s.cur.CheckInterval = defaults.CheckInterval
	}
	if s.cur.Tunnel.ServerAddr == "" {
		s.cur.Tunnel = defaults.Tunnel
	}
	return s, nil
}

func (s *Service) UpdateTunnel(cfg TunnelConfig) error {
	cfg.ServerAddr = strings.TrimSpace(cfg.ServerAddr)
	cfg.User = strings.TrimSpace(cfg.User)
	cfg.ProxyName = strings.TrimSpace(cfg.ProxyName)
	if cfg.ServerAddr == "" {
		return errors.New("serverAddr 不能为空")
	}
	if cfg.ServerPort < 1 || cfg.ServerPort > 65535 {
		return errors.New("serverPort 范围 1-65535")
	}
	if cfg.RemotePort < 1 || cfg.RemotePort > 65535 {
		return errors.New("remotePort 范围 1-65535")
	}
	if cfg.LocalPort < 0 || cfg.LocalPort > 65535 {
		return errors.New("localPort 范围 0-65535（0 表示使用控制端口）")
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.cur.Tunnel = cfg
	return kernel.WriteJSONAtomic(s.path, s.cur, 0o600)
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/settings", "读取方寸设置", s.handleGet)
	g.PUT("/api/v1/settings", "修改方寸设置", s.handlePut)
	g.POST("/api/v1/settings", "守护级开关（自动拉起等）", s.handlePost)
}

func (s *Service) Get() Settings {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.cur
}

type patch struct {
	UpdateBase    *string `json:"updateBase"`
	UpdateProject *string `json:"updateProject"`
	Channel       *string `json:"channel"`
	AutoCheck     *bool   `json:"autoCheck"`
	CheckInterval *int    `json:"checkIntervalMin"`
	AutoRelaunch  *bool   `json:"autoRelaunch"`
}

func (s *Service) Update(p patch) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if p.UpdateBase != nil {
		v := strings.TrimRight(strings.TrimSpace(*p.UpdateBase), "/")
		if v == "" {
			return errors.New("updateBase 不能为空")
		}
		s.cur.UpdateBase = v
	}
	if p.UpdateProject != nil && strings.TrimSpace(*p.UpdateProject) != "" {
		s.cur.UpdateProject = strings.TrimSpace(*p.UpdateProject)
	}
	if p.Channel != nil {
		v := strings.TrimSpace(*p.Channel)
		if v != "stable" && v != "pinned" {
			return errors.New("channel 只支持 stable 或 pinned")
		}
		s.cur.Channel = v
	}
	if p.AutoCheck != nil {
		s.cur.AutoCheck = *p.AutoCheck
	}
	if p.CheckInterval != nil {
		if *p.CheckInterval < 5 {
			return errors.New("checkIntervalMin 不能小于 5")
		}
		s.cur.CheckInterval = *p.CheckInterval
	}
	if p.AutoRelaunch != nil {
		s.cur.AutoRelaunch = *p.AutoRelaunch
	}
	return kernel.WriteJSONAtomic(s.path, s.cur, 0o600)
}

func (s *Service) handleGet(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{"settings": s.Get()})
}

func (s *Service) handlePost(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	p := patch{}
	if v, ok := body["autoRelaunch"].(bool); ok {
		p.AutoRelaunch = &v
	} else if body["autoRelaunch"] != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体需为 {\"autoRelaunch\": true|false}")
		return
	}
	if v, ok := body["autoCheck"].(bool); ok {
		p.AutoCheck = &v
	}
	if err := s.Update(p); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-settings", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"autoRelaunch": s.Get().AutoRelaunch, "settings": s.Get()})
}

func (s *Service) handlePut(w http.ResponseWriter, r *http.Request) {
	var p patch
	if err := gateway.DecodeJSON(r, &p); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if err := s.Update(p); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-settings", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"settings": s.Get()})
}
