package tunnel

import (
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"time"

	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Resolver interface {
	Resolve(id string) (binPath, version string, ok bool)
}

type Service struct {
	settings *settings.Service
	envs     Resolver
	port     int
	cfgPath  string
	proc     *units.ProcService
	log      *kernel.Logger
}

func New(paths kernel.Paths, settingsSvc *settings.Service, envs Resolver, port int, log *kernel.Logger) *Service {
	s := &Service{
		settings: settingsSvc, envs: envs, port: port,
		cfgPath: filepath.Join(paths.StateDir, "tunnel.toml"), log: log,
	}
	s.proc = units.NewProcService(units.ProcSpec{
		ID:           "tunnel",
		Name:         "内网穿透隧道",
		Port:         0,
		ProcessOnly:  false,
		LogPath:      filepath.Join(paths.LogsDir, "tunnel.log"),
		PIDFile:      filepath.Join(paths.StateDir, "proc", "tunnel.pid"),
		RestartDelay: 3 * time.Second,
		Command:      s.command,
		Logger:       log,
	})
	return s
}

func (s *Service) ID() string   { return "tunnel" }
func (s *Service) Name() string { return "内网穿透隧道" }
func (s *Service) Port() int    { return s.proc.Port() }

func (s *Service) Start() error { return s.proc.Start() }
func (s *Service) Stop() error  { return s.proc.Stop() }
func (s *Service) Status() units.Status {
	st := s.proc.Status()
	if st.State == "failed" && st.LastError != "" {
		return st
	}
	return st
}

func (s *Service) command() (string, []string, []string, string, error) {
	bin, _, ok := s.envs.Resolve("frpc")
	if !ok {
		return "", nil, nil, "", errors.New("frpc 环境包尚未安装，请在环境管理中下载安装")
	}
	cfg := s.settings.Get().Tunnel
	localPort := cfg.LocalPort
	if localPort == 0 {
		localPort = s.port
	}
	text := renderConfig(cfg, localPort)
	if err := os.WriteFile(s.cfgPath, []byte(text), 0o600); err != nil {
		return "", nil, nil, "", err
	}
	env := []string{"NO_PROXY=*", "no_proxy=*"}
	return bin, []string{"-c", s.cfgPath}, env, "", nil
}

func renderConfig(cfg settings.TunnelConfig, localPort int) string {
	return fmt.Sprintf(`serverAddr = %q
serverPort = %d
user = %q
loginFailExit = false

transport.heartbeatInterval = 10
transport.heartbeatTimeout = 60

[[proxies]]
type = "tcp"
name = %q
localIP = "127.0.0.1"
localPort = %d
remotePort = %d
transport.useEncryption = true
transport.useCompression = true
`, cfg.ServerAddr, cfg.ServerPort, cfg.User, cfg.ProxyName, localPort, cfg.RemotePort)
}

// RegisterHTTPLite 只注册 Windows 精简版需要的隧道状态、配置与重启接口。
func (s *Service) RegisterHTTPLite(g *gateway.Gateway) {
	g.GET("/api/v1/tunnel", "隧道状态与配置", s.handleGet)
	g.PUT("/api/v1/tunnel/config", "修改隧道配置并重启", s.handlePut)
	g.POST("/api/v1/tunnel/restart", "重启隧道", s.handleRestart)
}

func (s *Service) RegisterHTTP(g *gateway.Gateway) {
	s.RegisterHTTPLite(g)
	g.GET("/api/v1/tunnel/overview", "88FRP 通道列表、运行状态与流量汇总", s.handleTunnelOverview)
	g.GET("/api/v1/tunnel/quota", "88FRP 隧道流量额度查询", s.handleTunnelQuota)
	g.POST("/api/v1/tunnel/checkin", "88FRP 面板手动签到", s.handleTunnelCheckin)
}

func (s *Service) handleGet(w http.ResponseWriter, _ *http.Request) {
	cfg := s.settings.Get().Tunnel
	st := s.proc.Status()
	gateway.OK(w, map[string]any{
		"config": cfg, "localPort": s.effectiveLocalPort(cfg),
		"status": st, "running": st.Running, "healthy": st.Healthy,
	})
}

func (s *Service) effectiveLocalPort(cfg settings.TunnelConfig) int {
	if cfg.LocalPort > 0 {
		return cfg.LocalPort
	}
	return s.port
}

func (s *Service) handlePut(w http.ResponseWriter, r *http.Request) {
	var cfg settings.TunnelConfig
	if err := gateway.DecodeJSON(r, &cfg); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if err := s.settings.UpdateTunnel(cfg); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-tunnel", err.Error())
		return
	}
	if s.proc.Status().Running {
		_ = s.proc.Stop()
		_ = s.proc.Start()
	}
	gateway.OK(w, map[string]any{"config": s.settings.Get().Tunnel, "status": s.proc.Status()})
}

func (s *Service) handleRestart(w http.ResponseWriter, _ *http.Request) {
	_ = s.proc.Stop()
	if err := s.proc.Start(); err != nil {
		gateway.Fail(w, http.StatusBadGateway, "restart-failed", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"status": s.proc.Status()})
}

var _ = kernel.Version
