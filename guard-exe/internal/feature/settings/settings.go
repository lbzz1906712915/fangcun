package settings

import (
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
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

const (
	HostProxyName     = "9QtTNAcVuTjG"
	HostRemotePort    = 16178
	WindowsProxyName  = "bRNzmoTDEW1v"
	WindowsRemotePort = 57313
)

var defaults = defaultSettings()

func defaultSettings() Settings {
	s := Settings{
		UpdateBase:    "http://47.108.81.129:16178",
		UpdateProject: "fangcun-backend-macos",
		Channel:       "stable",
		AutoCheck:     true,
		CheckInterval: 60,
		AutoRelaunch:  true,
		Tunnel: TunnelConfig{
			ServerAddr: "47.108.81.129",
			ServerPort: 1210,
			User:       "hPcCI57t4SPv",
			ProxyName:  HostProxyName,
			RemotePort: HostRemotePort,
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
	changed := false
	if s.cur.Tunnel.ServerAddr == "" || net.ParseIP(strings.TrimSpace(s.cur.Tunnel.ServerAddr)) == nil {
		s.cur.Tunnel = defaults.Tunnel
		changed = true
	}
	if base, err := directBaseURL(s.cur.UpdateBase); err != nil {
		s.cur.UpdateBase = defaults.UpdateBase
		changed = true
	} else {
		s.cur.UpdateBase = base
	}
	if changed {
		_ = kernel.WriteJSONAtomic(path, s.cur, 0o600)
	}
	return s, nil
}

// directBaseURL 只认 IP 直连入口：域名入口已被云厂商按未备案拦截，不再允许写回配置。
func directBaseURL(raw string) (string, error) {
	v := strings.TrimRight(strings.TrimSpace(raw), "/")
	if v == "" {
		return "", errors.New("updateBase 不能为空")
	}
	u, err := url.Parse(v)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return "", errors.New("updateBase 格式非法")
	}
	if net.ParseIP(u.Hostname()) == nil {
		return "", errors.New("updateBase 只支持 IP 直连，不再使用域名入口")
	}
	return v, nil
}

func normalizeTunnel(cfg TunnelConfig) (TunnelConfig, error) {
	cfg.ServerAddr = strings.TrimSpace(cfg.ServerAddr)
	cfg.User = strings.TrimSpace(cfg.User)
	cfg.ProxyName = strings.TrimSpace(cfg.ProxyName)
	if net.ParseIP(cfg.ServerAddr) == nil {
		return cfg, errors.New("serverAddr 只支持 88FRP 节点 IP 直连，不再使用域名")
	}
	if cfg.ServerPort < 1 || cfg.ServerPort > 65535 {
		return cfg, errors.New("serverPort 范围 1-65535")
	}
	if cfg.RemotePort < 1 || cfg.RemotePort > 65535 {
		return cfg, errors.New("remotePort 范围 1-65535")
	}
	if cfg.LocalPort < 0 || cfg.LocalPort > 65535 {
		return cfg, errors.New("localPort 范围 0-65535（0 表示使用控制端口）")
	}
	return cfg, nil
}

func (s *Service) UpdateTunnel(cfg TunnelConfig) error {
	cfg, err := normalizeTunnel(cfg)
	if err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	// 换隧道节点时更新地址要跟着换，否则后台热更新还去连旧节点。
	oldBase := tunnelURL(s.cur.Tunnel.ServerAddr, s.cur.Tunnel.RemotePort)
	newBase := tunnelURL(cfg.ServerAddr, cfg.RemotePort)
	if strings.TrimRight(s.cur.UpdateBase, "/") == oldBase {
		s.cur.UpdateBase = newBase
	}
	s.cur.Tunnel = cfg
	return kernel.WriteJSONAtomic(s.path, s.cur, 0o600)
}

func tunnelURL(host string, port int) string {
	return fmt.Sprintf("http://%s:%d", strings.TrimSpace(host), port)
}

// ApplyRemoteTunnel 应用远端配置：隧道节点与 updateBase 一起切换，子机始终跟着主机的公网入口。
func (s *Service) ApplyRemoteTunnel(cfg TunnelConfig, updateBase string) error {
	cfg, err := normalizeTunnel(cfg)
	if err != nil {
		return err
	}
	if updateBase, err = directBaseURL(updateBase); err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	s.cur.Tunnel = cfg
	s.cur.UpdateBase = updateBase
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
		v, err := directBaseURL(*p.UpdateBase)
		if err != nil {
			return err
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
