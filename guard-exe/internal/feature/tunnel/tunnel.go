package tunnel

import (
	"errors"
	"fmt"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	fcauth "fangcun-guard/internal/feature/auth"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

type Resolver interface {
	Resolve(id string) (binPath, version string, ok bool)
}

type Service struct {
	settings     *settings.Service
	envs         Resolver
	port         int
	cfgPath      string
	pidPath      string
	proc         *units.ProcService
	log          *kernel.Logger
	ingressPort  int
	nodeTokenFor func(id string) string
	peerNodeSync func(ip string)
}

func New(paths kernel.Paths, settingsSvc *settings.Service, envs Resolver, port int, log *kernel.Logger) *Service {
	s := &Service{
		settings: settingsSvc, envs: envs, port: port,
		cfgPath: filepath.Join(paths.StateDir, "tunnel.toml"),
		pidPath: filepath.Join(paths.StateDir, "proc", "tunnel.pid"), log: log,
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

func (s *Service) SetIngressPort(port int)                      { s.ingressPort = port }
func (s *Service) SetNodeTokenLookup(fn func(id string) string) { s.nodeTokenFor = fn }

// SetPeerNodeSync 节点切换后同步主机缓存的子机隧道 IP；子机端口保持不变，由本机维护的最新节点补上。
func (s *Service) SetPeerNodeSync(fn func(ip string)) { s.peerNodeSync = fn }

func (s *Service) ID() string   { return "tunnel" }
func (s *Service) Name() string { return "内网穿透隧道" }
func (s *Service) Port() int    { return s.proc.Port() }

// Start 启动隧道前检查旧的 frpc 是否还指着重启前的主端口：热重启会认领旧进程，
// 但鉴权上线后隧道必须走专用 ingress 端口，配置不一致就先停掉旧进程再拉起。
func (s *Service) Start() error {
	s.dropStaleIngressTunnel()
	return s.proc.Start()
}

func (s *Service) dropStaleIngressTunnel() {
	if s.ingressPort <= 0 {
		return
	}
	raw, err := os.ReadFile(s.cfgPath)
	if err == nil && strings.Contains(string(raw), fmt.Sprintf("localPort = %d", s.ingressPort)) {
		return
	}
	pidRaw, err := os.ReadFile(s.pidPath)
	if err != nil {
		return
	}
	pid, _ := strconv.Atoi(strings.TrimSpace(string(pidRaw)))
	if pid <= 0 {
		return
	}
	if proc, err := os.FindProcess(pid); err == nil {
		platform.StopProcess(proc)
		time.Sleep(500 * time.Millisecond)
	}
}
func (s *Service) Stop() error { return s.proc.Stop() }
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
	localPort := s.ingressPort
	if localPort == 0 {
		localPort = cfg.LocalPort
	}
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
	g.GET("/api/v1/tunnel/speed-probe", "隧道测速探针", s.handleSpeedProbe)
	g.GET("/api/v1/tunnel/panel-access", "已配对客户端领取 88FRP 面板账号（用于主动刷新节点 IP）", s.handlePanelAccess)
}

func (s *Service) RegisterHTTP(g *gateway.Gateway) {
	s.RegisterHTTPLite(g)
	g.POST("/api/v1/tunnel/patrol", "隧道巡检：测速，断开或过慢时切换节点", s.handlePatrol)
	g.GET("/api/v1/tunnel/patrol", "最近一次隧道巡检结果", s.handlePatrolStatus)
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
		"patrol": lastPatrolView(),
	})
}

func lanRemote(r *http.Request) bool {
	if fcauth.IsViaTunnel(r) {
		return false
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		host = r.RemoteAddr
	}
	ip := net.ParseIP(host)
	return ip != nil && (ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast())
}

func (s *Service) handlePanelAccess(w http.ResponseWriter, r *http.Request) {
	p, ok := fcauth.PrincipalFrom(r.Context())
	paired := ok && (p.Kind == fcauth.KindClient || p.Kind == fcauth.KindLocal)
	if !paired && !lanRemote(r) {
		gateway.Fail(w, http.StatusForbidden, "forbidden", "只有已配对客户端或内网设备可以领取面板账号")
		return
	}
	u, pw := panelAccount()
	if strings.TrimSpace(u) == "" || pw == "" {
		gateway.Fail(w, http.StatusNotFound, "panel-account-missing", "当前设备没有配置 88FRP 面板账号")
		return
	}
	gateway.OK(w, map[string]any{"username": u, "password": pw})
}

func (s *Service) effectiveLocalPort(cfg settings.TunnelConfig) int {
	if s.ingressPort > 0 {
		return s.ingressPort
	}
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
