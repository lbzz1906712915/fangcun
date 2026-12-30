package tunnel

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"strings"
	"time"

	"fangcun-guard/internal/feature/settings"
)

// SyncFromPanel 统一通过 88FRP 面板拿当前生效节点和代理端口，主机与子机共用同一口径。
// 返回 true 表示本地配置发生了变化并已尝试重启隧道。
func (s *Service) SyncFromPanel(ctx context.Context) (bool, error) {
	u, p := panelAccount()
	if u == "" || p == "" {
		return false, errors.New("88FRP 面板账号未配置")
	}
	subPayload, errMsg := panelCallCtx(ctx, "/subscriptions/mine", "GET", nil)
	if errMsg != "" {
		return false, errors.New(errMsg)
	}
	sub := firstSub(subPayload)
	subID := panelID(sub["id"])
	if subID == "" {
		return false, errors.New("88FRP 订阅信息缺少编号")
	}
	active, _, _, err := s.panelNodes(ctx)
	if err != nil {
		// available-nodes 偶尔缺字段时退回订阅里的 active 节点。
		active = tunnelNode{}
		if list, _ := sub["subscription_nodes"].([]any); list != nil {
			for _, raw := range list {
				m, _ := raw.(map[string]any)
				if m == nil {
					continue
				}
				if status := strings.ToLower(strings.TrimSpace(fmt.Sprint(m["status"]))); status != "active" {
					continue
				}
				active = tunnelNode{
					ID:      toInt64(m["node_id"]),
					Name:    strings.TrimSpace(fmt.Sprint(m["node_name"])),
					Address: strings.TrimSpace(fmt.Sprint(m["node_address"])),
					Port:    int(toInt64(m["node_port"])),
				}
				break
			}
		}
		if active.Address == "" || active.Address == "<nil>" || active.Port <= 0 {
			return false, err
		}
	}
	cfg := s.settings.Get().Tunnel
	next := cfg
	next.ServerAddr = active.Address
	next.ServerPort = active.Port
	hostRemotePort := settings.HostRemotePort
	if payload, e := panelCallCtx(ctx, "/tunnels/subscription/"+subID, "GET", nil); e == "" {
		if rawList, ok := payload["data"].([]any); ok {
			for _, raw := range rawList {
				m, _ := raw.(map[string]any)
				if m == nil {
					continue
				}
				proxyName := strings.TrimSpace(fmt.Sprint(m["proxies_name"]))
				remotePort := int(toInt64(m["remote_port"]))
				if remotePort <= 0 {
					continue
				}
				if proxyName == strings.TrimSpace(cfg.ProxyName) {
					next.RemotePort = remotePort
				}
				if proxyName == settings.HostProxyName || strings.TrimSpace(fmt.Sprint(m["name"])) == "守护" {
					hostRemotePort = remotePort
				}
			}
		}
	}
	updateBase := tunnelBaseURL(next.ServerAddr, hostRemotePort)
	syncPeer := s.peerNodeSync
	if syncPeer != nil {
		syncPeer(next.ServerAddr)
	}
	sameCfg := snapshotTunnel(cfg) == snapshotTunnel(next)
	if sameCfg && strings.TrimRight(strings.TrimSpace(s.settings.Get().UpdateBase), "/") == updateBase {
		return false, nil
	}
	if err := s.settings.ApplyRemoteTunnel(next, updateBase); err != nil {
		return false, err
	}
	if st := s.proc.Status(); st.Running {
		_ = s.proc.Stop()
		if err := s.proc.Start(); err != nil {
			return true, fmt.Errorf("节点配置已更新但隧道重启失败：%v", err)
		}
	}
	if s.log != nil {
		s.log.Printf("已对齐 88FRP 当前节点：%s:%d -> %s", next.ServerAddr, next.ServerPort, updateBase)
	}
	return true, nil
}

// WatchPanelConfig 供 Windows 子机使用：88FRP 面板没有换节点推送，只能靠断联探测及时对齐；
// 探活每 60 秒一次，5 分钟再无条件对齐一次兜底。正常时只做本机隧道探活，不重复登录面板。
func (s *Service) WatchPanelConfig(ctx context.Context) {
	runSync := func(reason string) bool {
		rctx, cancel := context.WithTimeout(ctx, 20*time.Second)
		defer cancel()
		changed, err := s.SyncFromPanel(rctx)
		if err != nil {
			if s.log != nil {
				s.log.Printf("88FRP 配置对齐失败[%s]: %v", reason, err)
			}
			return false
		}
		if changed && s.log != nil {
			s.log.Printf("88FRP 配置已对齐[%s]", reason)
		}
		return changed
	}
	runSync("启动")
	ticker := time.NewTicker(time.Minute)
	defer ticker.Stop()
	tick := 0
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			tick++
			cfg := s.settings.Get().Tunnel
			if !tunnelSelfHealthy(ctx, cfg) {
				changed := runSync("隧道探活失败")
				if !changed {
					_ = s.Stop()
					if err := s.Start(); err != nil && s.log != nil {
						s.log.Printf("隧道探活失败后重启失败: %v", err)
					}
				}
				continue
			}
			if tick%5 == 0 {
				runSync("定时兜底")
			}
		}
	}
}

func tunnelSelfHealthy(ctx context.Context, cfg settings.TunnelConfig) bool {
	if strings.TrimSpace(cfg.ServerAddr) == "" || cfg.RemotePort <= 0 {
		return false
	}
	cctx, cancel := context.WithTimeout(ctx, 4*time.Second)
	defer cancel()
	url := tunnelBaseURL(cfg.ServerAddr, cfg.RemotePort) + "/health"
	req, err := http.NewRequestWithContext(cctx, http.MethodGet, url, nil)
	if err != nil {
		return false
	}
	client := freshHTTPClient(4 * time.Second)
	resp, err := client.Do(req)
	if err != nil {
		return false
	}
	defer resp.Body.Close()
	return resp.StatusCode == http.StatusOK
}

func snapshotTunnel(c settings.TunnelConfig) string {
	c.User = strings.TrimSpace(c.User)
	c.ProxyName = strings.TrimSpace(c.ProxyName)
	raw, _ := json.Marshal(c)
	return string(raw)
}
