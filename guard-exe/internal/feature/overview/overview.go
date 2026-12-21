package overview

import (
	"fmt"
	"net"
	"net/http"
	"os"
	"runtime"
	"sort"
	"time"

	"fangcun-guard/internal/feature/systeminfo"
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
	port         int
	devices      DeviceCounter
	units        UnitsProvider
	tunnel       func() (addr string, port int, healthy bool)
	autoRelaunch func() bool
}

func New(port int, devices DeviceCounter) *Service {
	return &Service{port: port, devices: devices}
}

func (s *Service) SetUnitsProvider(u UnitsProvider) { s.units = u }

func (s *Service) SetTunnelProvider(fn func() (string, int, bool)) { s.tunnel = fn }

func (s *Service) SetAutoRelaunchProvider(fn func() bool) { s.autoRelaunch = fn }

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/overview", "运行总览", s.handleOverview)
	g.GET("/health", "综合健康检查", s.handleHealth)
	g.GET("/api/v1/snapshot", "运行快照", s.handleSnapshot)
	g.GET("/status", "运行状态", s.handleSnapshot)
	g.GET("/api/v1/discovery", "设备发现：局域网与隧道路由", s.handleDiscovery)
	g.GET("/.well-known/guard.json", "设备发现：局域网与隧道路由", s.handleDiscovery)
	g.GET("/.well-known/dsh.json", "设备发现：局域网与隧道路由", s.handleDiscovery)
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

func (s *Service) handleDiscovery(w http.ResponseWriter, _ *http.Request) {
	routes := []map[string]any{}
	if ip := firstLANIP(); ip != "" {
		routes = append(routes, map[string]any{
			"name": "lan", "baseUrl": fmt.Sprintf("http://%s:%d/", ip, s.port),
			"transport": "lan", "priority": 10, "healthy": true,
		})
	}
	if s.tunnel != nil {
		if addr, port, healthy := s.tunnel(); addr != "" && port > 0 {
			routes = append(routes, map[string]any{
				"name": "frp", "baseUrl": fmt.Sprintf("http://%s:%d/", addr, port),
				"transport": "frp", "priority": 20, "healthy": healthy,
			})
		}
	}
	host, _ := os.Hostname()
	state := "unreachable"
	if len(routes) > 0 {
		state = "running"
	}
	// 与旧 Python 守护的 instanceId（nodename:uid）保持一致：改了它，App 会把同一台机器当成新设备，
	// 旧记录的路由再也刷新不到。
	instanceID := fmt.Sprintf("%s:%d", host, os.Getuid())
	gateway.OK(w, map[string]any{
		"schema": "guard.discovery.v1", "instanceId": instanceID, "host": host,
		"platform": runtime.GOOS, "edition": "full",
		"generatedAt": time.Now().UTC().Format(time.RFC3339), "ttlSec": 30,
		"services": map[string]any{
			"daemon-gateway": map[string]any{"state": state, "routes": routes},
		},
	})
}

func (s *Service) handleHealth(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{
		"status": "ok", "service": kernel.ServiceName, "version": kernel.Version,
		"platform": runtime.GOOS,
	})
}

func (s *Service) handleOverview(w http.ResponseWriter, _ *http.Request) {
	total, running := 0, 0
	if s.units != nil {
		total, running = s.units.Stats()
	}
	deviceTotal := 0
	if s.devices != nil {
		deviceTotal = s.devices.Count()
	}
	gateway.OK(w, map[string]any{
		"services": map[string]any{"running": running, "total": total},
		"devices":  map[string]any{"online": 0, "total": deviceTotal},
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
	devices := []map[string]any{{
		"key": "mac", "name": "我的 Mac", "deviceId": "mac", "serial": "",
		"busy": false, "self": false, "metrics": systeminfo.Metrics(),
	}}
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
		"edition":       "full",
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
