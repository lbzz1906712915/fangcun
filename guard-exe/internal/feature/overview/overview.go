package overview

import (
	"fmt"
	"net"
	"net/http"
	"os"
	"runtime"
	"sort"
	"strings"
	"sync"
	"time"

	fcauth "fangcun-guard/internal/feature/auth"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type DeviceCounter interface {
	Count() int
}

type UnitsProvider interface {
	Stats() (total, running int)
	Snapshot() map[string]any
	UnitsByKind() []map[string]any
}

type Service struct {
	port          int
	devices       DeviceCounter
	units         UnitsProvider
	tunnel        func() (addr string, port int, healthy bool)
	autoRelaunch  func() bool
	metrics       func() map[string]any
	peerMu        sync.Mutex
	peerConns     map[string]peerSession
	peerSeq       uint64
	knownPeers    map[string]knownPeer
	peerStorePath string
	bus           *kernel.Bus
	auth          *fcauth.Service
}

func (s *Service) SetAuth(svc *fcauth.Service) { s.auth = svc }

func New(port int, devices DeviceCounter) *Service {
	return &Service{port: port, devices: devices}
}

func (s *Service) SetUnitsProvider(u UnitsProvider) { s.units = u }

func (s *Service) SetTunnelProvider(fn func() (string, int, bool)) { s.tunnel = fn }

func (s *Service) SetAutoRelaunchProvider(fn func() bool) { s.autoRelaunch = fn }

func (s *Service) SetMetricsProvider(fn func() map[string]any) { s.metrics = fn }

func (s *Service) SetBus(bus *kernel.Bus) { s.bus = bus }

func (s *Service) SetPeerStore(path string) {
	if strings.TrimSpace(path) == "" {
		return
	}
	s.peerMu.Lock()
	defer s.peerMu.Unlock()
	s.peerStorePath = path
	s.loadKnownPeersLocked()
}

// RegisterCore 始终由底座注册：健康、运行快照、发现与子机长连接是巡检、重启就绪判断和 App 联网的基础，不能随模块卸载。
func (s *Service) RegisterCore(g *gateway.Gateway) {
	g.GET("/health", "综合健康检查", s.handleHealth)
	g.GET("/api/v1/snapshot", "运行快照", s.handleSnapshot)
	g.GET("/status", "运行状态", s.handleSnapshot)
	g.GET("/api/v1/discovery", "设备发现：局域网、隧道路由与主机维护的设备列表", s.handleDiscovery)
	g.GET("/.well-known/guard.json", "设备发现：局域网与隧道路由", s.handleDiscovery)
	g.POST("/api/v1/peers/connect", "子机登记身份与路由并与主机保持长连接", s.handlePeerConnect)
	g.POST("/api/v1/peers/routes", "子机更新自己的可用路由", s.handlePeerRoutes)
	g.GET("/api/v1/peers/events", "设备在线状态事件流（主机下发的设备表变化时推送）", s.handlePeerEvents)
	g.DELETE("/api/v1/peers/{id}", "主机忘记一台已知子机", s.handlePeerForget)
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
	sort.Strings(out)
	if len(out) == 0 {
		return ""
	}
	return out[0]
}

func (s *Service) discoveryPayload() map[string]any {
	routes := []map[string]any{}
	if ip := firstLANIP(); ip != "" {
		routes = append(routes, map[string]any{
			"name": "lan", "baseUrl": fmt.Sprintf("http://%s:%d/", ip, s.port),
			"transport": "lan", "priority": 10, "healthy": true,
		})
	}
	if s.tunnel != nil {
		if addr, port, healthy := s.tunnel(); addr != "" && port > 0 {
			scheme := "http"
			if net.ParseIP(strings.TrimSpace(addr)) == nil {
				scheme = "https"
			}
			routes = append(routes, map[string]any{
				"name": "frp", "baseUrl": fmt.Sprintf("%s://%s:%d/", scheme, addr, port),
				"transport": "frp", "priority": 20, "healthy": healthy,
			})
		}
	}
	host, _ := os.Hostname()
	state := "unreachable"
	if len(routes) > 0 {
		state = "running"
	}
	return map[string]any{
		"schema": "guard.discovery.v1", "instanceId": instanceID(), "host": host,
		"platform": runtime.GOOS, "edition": editionName(),
		"generatedAt": time.Now().UTC().Format(time.RFC3339), "ttlSec": 30,
		"services": map[string]any{
			"daemon-gateway": map[string]any{"state": state, "routes": routes},
		},
	}
}

func (s *Service) handleDiscovery(w http.ResponseWriter, r *http.Request) {
	payload := s.discoveryPayload()
	// 设备列表由主机统一给出：主机自己 + 已经和主机建链的子机；子机不维护也不覆盖这张表。
	// 设备表属于已认证内容，未配对客户端只拿到本机身份与路由用于探活和配对引导。
	if runtime.GOOS != "windows" && editionName() == "full" {
		if _, ok := fcauth.PrincipalFrom(r.Context()); ok {
			payload["devices"] = s.HostDevices()
		}
	}
	gateway.OK(w, payload)
}

func (s *Service) handleHealth(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{
		"status": "ok", "service": kernel.ServiceName, "version": kernel.Version,
		"platform": runtime.GOOS,
	})
}

func (s *Service) handleSnapshot(w http.ResponseWriter, r *http.Request) {
	total := 0
	if s.devices != nil {
		total = s.devices.Count()
	}
	services := map[string]any{}
	order := []string{}
	units := []map[string]any{}
	groups := []map[string]any{}
	if s.units != nil {
		services = s.units.Snapshot()
		units = s.units.UnitsByKind()
		kinds := []string{"service", "task", "runtime", "knowledge", "device", "project", "api"}
		for _, kind := range kinds {
			var members []map[string]any
			for _, u := range units {
				if k, _ := u["kind"].(string); k == kind {
					members = append(members, u)
				}
			}
			if len(members) > 0 {
				groups = append(groups, map[string]any{"kind": kind, "units": members})
			}
		}
		for _, u := range units {
			if slot, _ := u["slot"].(bool); slot {
				if id, _ := u["id"].(string); id != "" {
					order = append(order, id)
				}
			}
		}
	}
	devices := []map[string]any{}
	if runtime.GOOS != "windows" {
		var metrics map[string]any
		if s.metrics != nil {
			metrics = s.metrics()
		}
		devices = append(devices, map[string]any{
			"key": "mac", "name": "我的 Mac", "deviceId": "mac", "serial": "",
			"busy": false, "self": false, "metrics": metrics,
		})
	}
	auto := true
	if s.autoRelaunch != nil {
		auto = s.autoRelaunch()
	}
	servicesList := make([]map[string]any, 0, len(units))
	for _, u := range units {
		if k, _ := u["kind"].(string); k == "service" {
			servicesList = append(servicesList, u)
		}
	}
	gateway.OK(w, map[string]any{
		"service":       kernel.ServiceName,
		"name":          kernel.DisplayName,
		"version":       kernel.Version,
		"platform":      runtime.GOOS,
		"edition":       editionName(),
		"control":       map[string]any{"host": "0.0.0.0", "port": s.port, "pid": os.Getpid()},
		"devices":       devices,
		"deviceCount":   map[string]any{"total": total},
		"groups":        groups,
		"units":         units,
		"services":      services,
		"servicesList":  servicesList,
		"servicesOrder": order,
		"autoRelaunch":  auto,
		"debugTarget":   map[string]any{"usable": false, "key": "", "name": "", "serial": "", "transport": "", "reason": "精简服务未接入 Android 设备探测"},
		"deviceId":      r.Header.Get("X-Device-ID"),
		"serverTime":    time.Now().UTC().Format(time.RFC3339),
		"generatedAt":   time.Now().UTC().Format(time.RFC3339),
	})
}
