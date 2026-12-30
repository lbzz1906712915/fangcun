package tunnel

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math/rand"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const (
	patrolProbeBytes = 256 << 10
	// 低于这个速度（约 2 Mbps）按隧道断开处理：25MB 安装包要在半分钟内下完。
	patrolMinKBps       = 256.0
	patrolProbeTimeout  = 8 * time.Second
	patrolVerifyTimeout = 4 * time.Second
	// 面板切节点后 frps 要同步订阅权限（实测约 45 秒），窗口必须覆盖同步耗时。
	patrolVerifyWindow      = 90 * time.Second
	patrolVerifyInterval    = 2 * time.Second
	patrolSwitchDialTimeout = 2 * time.Second
	patrolMaxSwitchTry      = 3
)

var (
	// 探针用不可压缩随机字节：重复字节会被 frp 压缩，测出来的速度是假高。
	speedProbePayload = func() []byte {
		r := rand.New(rand.NewSource(1))
		buf := make([]byte, patrolProbeBytes)
		_, _ = r.Read(buf)
		return buf
	}()

	lastPatrolMu sync.Mutex
	lastPatrol   map[string]any
)

func (s *Service) handleSpeedProbe(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Length", strconv.Itoa(len(speedProbePayload)))
	if r.Method == http.MethodHead {
		return
	}
	_, _ = w.Write(speedProbePayload)
}

func (s *Service) handlePatrol(w http.ResponseWriter, r *http.Request) {
	// 切节点不可被客户端断开打断，否则本机与子机已指新节点但面板还没切。
	ctx, cancel := context.WithTimeout(context.Background(), 180*time.Second)
	defer cancel()
	result, err := s.Patrol(ctx)
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "patrol-failed", fmt.Sprint(result["message"]))
		return
	}
	gateway.OK(w, map[string]any{"patrol": result})
}

func (s *Service) handlePatrolStatus(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{"patrol": lastPatrolView()})
}

func setLastPatrol(result map[string]any) {
	lastPatrolMu.Lock()
	defer lastPatrolMu.Unlock()
	lastPatrol = result
}

func (s *Service) patrolStatePath() string {
	return filepath.Join(filepath.Dir(s.cfgPath), "tunnel-patrol.json")
}

func (s *Service) recordPatrol(result map[string]any) {
	result["atUnix"] = time.Now().Unix()
	setLastPatrol(result)
	_ = kernel.WriteJSONAtomic(s.patrolStatePath(), result, 0o600)
}

// PatrolIfStale 在 maxAge 内已经巡过就跳过，留给夜间链等兜底调用去重。
func (s *Service) PatrolIfStale(ctx context.Context, maxAge time.Duration) (map[string]any, error) {
	if doc := readJSONFile(s.patrolStatePath()); doc != nil {
		at := toInt64(doc["atUnix"])
		if at > 0 && time.Since(time.Unix(at, 0)) < maxAge {
			return map[string]any{
				"at":      fmt.Sprint(doc["at"]),
				"atUnix":  at,
				"action":  "skipped",
				"message": fmt.Sprintf("最近 %d 分钟内已巡检，跳过", int(maxAge.Minutes())),
			}, nil
		}
	}
	return s.Patrol(ctx)
}

func lastPatrolView() map[string]any {
	lastPatrolMu.Lock()
	defer lastPatrolMu.Unlock()
	if lastPatrol == nil {
		return nil
	}
	out := make(map[string]any, len(lastPatrol))
	for k, v := range lastPatrol {
		out[k] = v
	}
	return out
}

// Patrol 测当前隧道速度；不通或过慢按隧道断开处理，切到可用节点里负载最低的一个。
func (s *Service) Patrol(ctx context.Context) (map[string]any, error) {
	if err := s.retryPendingSwitch(); err != nil {
		s.log.Printf("隧道巡检：重试待切换节点失败: %v", err)
	}
	cfg := s.settings.Get().Tunnel
	result := map[string]any{
		"at":       time.Now().Format("2006-01-02 15:04:05"),
		"node":     cfg.ServerAddr,
		"endpoint": fmt.Sprintf("%s:%d", cfg.ServerAddr, cfg.RemotePort),
	}
	kbps, err := s.measureTunnel(ctx, cfg, patrolProbeTimeout)
	slow := err == nil && kbps < patrolMinKBps
	if err == nil && !slow {
		result["action"] = "none"
		result["speedKBps"] = roundOne(kbps)
		result["message"] = fmt.Sprintf("隧道正常，测速 %.0f KB/s", kbps)
		s.recordPatrol(result)
		return result, nil
	}
	reason := ""
	if err != nil {
		reason = "隧道断开：" + err.Error()
	} else {
		reason = fmt.Sprintf("隧道过慢：%.0f KB/s（低于 %.0f KB/s）", kbps, patrolMinKBps)
		result["speedKBps"] = roundOne(kbps)
	}
	result["probe"] = reason
	excluded := map[int64]bool{}
	var node tunnelNode
	var peerNames []string
	var verifyErr, switchErr error
	for attempt := 0; attempt < patrolMaxSwitchTry; attempt++ {
		node, peerNames, switchErr = s.switchNode(ctx, cfg, excluded)
		if switchErr != nil {
			break
		}
		nextCfg := s.settings.Get().Tunnel
		delete(result, "speedKBps")
		verifyErr = s.verifyTunnel(ctx, nextCfg, result)
		if verifyErr == nil {
			break
		}
		// 新节点验证不过说明被探测骗过或上游刚坏，排除后继续试下一个，不能停在坏节点上。
		excluded[node.ID] = true
		if ctx.Err() != nil {
			break
		}
	}
	if switchErr != nil {
		msg := reason + "；切换节点失败：" + switchErr.Error()
		if verifyErr != nil {
			msg = reason + "；新节点验证失败：" + verifyErr.Error() + "；" + switchErr.Error()
		}
		result["action"] = "failed"
		result["message"] = msg
		s.recordPatrol(result)
		return result, errors.New(msg)
	}
	result["action"] = "switch"
	result["node"] = node.Address
	result["nodeName"] = node.Name
	result["fromNode"] = cfg.ServerAddr
	result["endpoint"] = fmt.Sprintf("%s:%d", cfg.ServerAddr, cfg.RemotePort)
	if len(peerNames) > 0 {
		result["peers"] = peerNames
	}
	message := fmt.Sprintf("%s；已切换节点 %s（%s）", reason, node.Name, node.Address)
	if len(peerNames) > 0 {
		message += "，子机配置已分发：" + strings.Join(peerNames, "、")
	}
	if verifyErr != nil {
		message += "；新节点待验证：" + verifyErr.Error()
	} else {
		message += fmt.Sprintf("，新速度 %.0f KB/s", result["speedKBps"].(float64))
	}
	result["message"] = message
	s.recordPatrol(result)
	s.log.Printf("隧道巡检：%s", message)
	if verifyErr != nil {
		return result, errors.New(message)
	}
	return result, nil
}

func (s *Service) verifyTunnel(ctx context.Context, cfg settings.TunnelConfig, result map[string]any) error {
	var lastErr error
	best := 0.0
	deadline := time.Now().Add(patrolVerifyWindow)
	for {
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(patrolVerifyInterval):
		}
		if time.Now().After(deadline) {
			break
		}
		kbps, err := s.measureTunnel(ctx, cfg, patrolVerifyTimeout)
		if err == nil && kbps >= patrolMinKBps {
			result["speedKBps"] = roundOne(kbps)
			return nil
		}
		if err != nil {
			lastErr = err
		} else {
			best = kbps
			lastErr = fmt.Errorf("新节点速度 %.0f KB/s", kbps)
		}
	}
	if best > 0 {
		result["speedKBps"] = roundOne(best)
	}
	if lastErr == nil {
		lastErr = errors.New("未测到速度")
	}
	return lastErr
}

func measureTunnel(ctx context.Context, cfg settings.TunnelConfig, timeout time.Duration) (float64, error) {
	return measureTunnelWithToken(ctx, cfg, timeout, "")
}

func (s *Service) measureTunnel(ctx context.Context, cfg settings.TunnelConfig, timeout time.Duration) (float64, error) {
	return measureTunnelWithToken(ctx, cfg, timeout, "")
}

func measureTunnelWithToken(ctx context.Context, cfg settings.TunnelConfig, timeout time.Duration, token string) (float64, error) {
	cctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	url := tunnelBaseURL(cfg.ServerAddr, cfg.RemotePort) + "/api/v1/tunnel/speed-probe"
	req, err := http.NewRequestWithContext(cctx, http.MethodGet, url, nil)
	if err != nil {
		return 0, err
	}
	if tok := strings.TrimSpace(token); tok != "" {
		req.Header.Set("Authorization", "Bearer "+tok)
	}
	client := freshHTTPClient(timeout)
	started := time.Now()
	resp, err := client.Do(req)
	if err != nil {
		return 0, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return 0, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	n, err := io.Copy(io.Discard, io.LimitReader(resp.Body, patrolProbeBytes))
	if err != nil {
		return 0, err
	}
	if n < patrolProbeBytes {
		return 0, fmt.Errorf("只收到 %d/%d 字节", n, patrolProbeBytes)
	}
	elapsed := time.Since(started).Seconds()
	if elapsed <= 0 {
		elapsed = 0.001
	}
	return float64(n) / elapsed / 1024, nil
}

func roundOne(v float64) float64 {
	return float64(int64(v*10+0.5)) / 10
}

type tunnelNode struct {
	ID           int64
	Name         string
	Address      string
	Port         int
	ClientCounts float64
	TunnelCount  float64
	MaxBandwidth float64
	Remark       string
}

func (s *Service) panelNodes(ctx context.Context) (tunnelNode, []tunnelNode, string, error) {
	subPayload, errMsg := panelCallCtx(ctx, "/subscriptions/mine", "GET", nil)
	if errMsg != "" {
		return tunnelNode{}, nil, "", errors.New(errMsg)
	}
	sub := firstSub(subPayload)
	subID := panelID(sub["id"])
	if subID == "" {
		return tunnelNode{}, nil, "", errors.New("88FRP 订阅信息缺少编号")
	}
	availPayload, errMsg := panelCallCtx(ctx, "/tunnels/subscription/"+subID+"/available-nodes", "GET", nil)
	if errMsg != "" {
		return tunnelNode{}, nil, "", errors.New(errMsg)
	}
	data, _ := availPayload["data"].(map[string]any)
	rawNodes, _ := data["nodes"].([]any)
	var active tunnelNode
	candidates := make([]tunnelNode, 0, len(rawNodes))
	for _, raw := range rawNodes {
		m, _ := raw.(map[string]any)
		if m == nil {
			continue
		}
		n := tunnelNode{
			ID:           toInt64(m["id"]),
			Name:         strings.TrimSpace(fmt.Sprint(m["name"])),
			Address:      strings.TrimSpace(fmt.Sprint(m["address"])),
			Port:         int(toInt64(m["port"])),
			ClientCounts: toFloat(m["client_counts"]),
			TunnelCount:  toFloat(m["tunnel_count"]),
		}
		if n.ID <= 0 || n.Address == "" || n.Address == "<nil>" || n.Port <= 0 {
			continue
		}
		if isActive, _ := m["is_active_for_subscription"].(bool); isActive {
			active = n
			continue
		}
		if status := strings.ToLower(strings.TrimSpace(fmt.Sprint(m["status"]))); status != "online" {
			continue
		}
		candidates = append(candidates, n)
	}
	if planID := panelID(sub["plan_id"]); planID != "" {
		groupPayload, errMsg := panelCallCtx(ctx, "/node-groups/plan/"+planID, "GET", nil)
		if errMsg != "" {
			return tunnelNode{}, nil, "", fmt.Errorf("获取节点带宽与说明失败：%s", errMsg)
		}
		groupData, _ := groupPayload["data"].(map[string]any)
		rawGroupNodes, _ := groupData["nodes"].([]any)
		meta := make(map[int64]tunnelNode, len(rawGroupNodes))
		for _, raw := range rawGroupNodes {
			m, _ := raw.(map[string]any)
			if m == nil {
				continue
			}
			id := toInt64(m["id"])
			if id <= 0 {
				id = toInt64(m["nodeId"])
			}
			if id <= 0 {
				continue
			}
			remark, _ := m["remark"].(string)
			meta[id] = tunnelNode{MaxBandwidth: toFloat(m["max_bandwidth"]), Remark: strings.TrimSpace(remark)}
		}
		for i := range candidates {
			if m, ok := meta[candidates[i].ID]; ok {
				candidates[i].MaxBandwidth = m.MaxBandwidth
				candidates[i].Remark = m.Remark
			}
		}
	}
	// subscriptions/mine 的 node_id/node_address 是套餐默认节点（例如成都），实际生效节点看订阅里的 active 节点。
	if active.ID <= 0 {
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
	}
	if active.ID <= 0 || active.Address == "" || active.Address == "<nil>" {
		return tunnelNode{}, nil, "", errors.New("找不到 88FRP 当前生效节点")
	}
	return active, candidates, subID, nil
}

func (s *Service) switchNode(ctx context.Context, cfg settings.TunnelConfig, excluded map[int64]bool) (tunnelNode, []string, error) {
	active, candidates, subID, err := s.panelNodes(ctx)
	if err != nil {
		return tunnelNode{}, nil, err
	}
	kept := candidates[:0]
	failures := make([]string, 0, len(candidates))
	for _, n := range candidates {
		if n.ID == active.ID || excluded[n.ID] {
			continue
		}
		if ok, reason := nodeEligible(n); !ok {
			failures = append(failures, reason)
			continue
		}
		kept = append(kept, n)
	}
	candidates = kept
	if len(candidates) == 0 {
		if len(failures) > 0 {
			return tunnelNode{}, nil, errors.New("没有符合带宽/说明要求的在线节点：" + strings.Join(failures, "；"))
		}
		return tunnelNode{}, nil, errors.New("没有其他在线可用节点")
	}
	// 面板 available-nodes 已按负载从低到高排好，直接沿用面板顺序，不在本机探测。
	for _, node := range candidates {
		if ctx.Err() != nil {
			return tunnelNode{}, nil, ctx.Err()
		}
		if !tcpReachable(node.Address, node.Port, patrolSwitchDialTimeout) {
			failures = append(failures, node.Name+" 登录端口不可达")
			continue
		}
		var switchErr error
		for attempt := 0; attempt < 3; attempt++ {
			body, _ := json.Marshal(map[string]any{"oldNodeId": active.ID, "newNodeId": node.ID})
			resp, callErr := panelCall("/subscriptions/switch-node/"+subID, "POST", body)
			if callErr == "" {
				if ok, _ := resp["success"].(bool); ok {
					switchErr = nil
					break
				}
				switchErr = errors.New(strings.TrimSpace(fmt.Sprint(resp["message"])))
			} else {
				switchErr = errors.New(callErr)
			}
			select {
			case <-ctx.Done():
				return tunnelNode{}, nil, ctx.Err()
			case <-time.After(time.Second):
			}
		}
		if switchErr != nil {
			s.savePendingSwitch(pendingSwitch{
				SubscriptionID: subID, OldNodeID: active.ID, NewNodeID: node.ID,
				OldAddress: active.Address, NewAddress: node.Address,
				At: time.Now().Format("2006-01-02 15:04:05"),
			})
			return tunnelNode{}, nil, fmt.Errorf("面板切换节点到 %s 失败：%v（已记下待重试）", node.Address, switchErr)
		}
		s.clearPendingSwitch()
		// 面板生效后再重启本机 frpc，避免新节点先收到未切换订阅的连接而报“没有活跃订阅”。
		next := cfg
		next.ServerAddr = node.Address
		next.ServerPort = node.Port
		if err := s.settings.UpdateTunnel(next); err != nil {
			return tunnelNode{}, nil, fmt.Errorf("面板已切到 %s 但本机保存配置失败：%v", node.Address, err)
		}
		if s.peerNodeSync != nil {
			s.peerNodeSync(node.Address)
		}
		_ = s.Stop()
		if err := s.Start(); err != nil {
			return tunnelNode{}, nil, fmt.Errorf("面板已切到 %s 但本机隧道重启失败：%v", node.Address, err)
		}
		return node, nil, nil
	}
	return tunnelNode{}, nil, fmt.Errorf("所有候选节点都不可用：%s", strings.Join(failures, "；"))
}

func (s *Service) tokenForBase(ctx context.Context, base string) string {
	if s.nodeTokenFor == nil {
		return ""
	}
	doc, err := peerJSON(ctx, http.MethodGet, strings.TrimRight(base, "/")+"/api/v1/discovery", nil, "")
	if err != nil {
		return ""
	}
	id, _ := doc["instanceId"].(string)
	if strings.TrimSpace(id) == "" {
		return ""
	}
	return strings.TrimSpace(s.nodeTokenFor(id))
}

// PeerTokenFor 供更新推送/模块分发按子机入口取各自的机器令牌。
func (s *Service) PeerTokenFor(ctx context.Context, base string) string {
	return s.tokenForBase(ctx, base)
}

func peerJSON(ctx context.Context, method, url string, body []byte, token string) (map[string]any, error) {
	cctx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, method, url, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if strings.TrimSpace(token) != "" {
		req.Header.Set("Authorization", "Bearer "+strings.TrimSpace(token))
	}
	client := &http.Client{Transport: &http.Transport{Proxy: nil, DisableKeepAlives: true}}
	resp, err := client.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	var doc map[string]any
	_ = json.Unmarshal(raw, &doc)
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		msg := ""
		if doc != nil {
			if m, ok := doc["message"].(string); ok {
				msg = m
			}
		}
		if msg == "" {
			msg = fmt.Sprintf("HTTP %d", resp.StatusCode)
		}
		return nil, errors.New(msg)
	}
	if doc == nil {
		return nil, errors.New("回包不是 JSON")
	}
	if ok, has := doc["ok"].(bool); has && !ok {
		msg, _ := doc["message"].(string)
		if msg == "" {
			msg = "回包 ok=false"
		}
		return nil, errors.New(msg)
	}
	return doc, nil
}

type pendingSwitch struct {
	SubscriptionID string `json:"subscriptionId"`
	OldNodeID      int64  `json:"oldNodeId"`
	NewNodeID      int64  `json:"newNodeId"`
	OldAddress     string `json:"oldAddress"`
	NewAddress     string `json:"newAddress"`
	At             string `json:"at"`
}

func (s *Service) pendingSwitchPath() string {
	return filepath.Join(filepath.Dir(s.cfgPath), "tunnel-switch-pending.json")
}

func (s *Service) savePendingSwitch(p pendingSwitch) {
	_ = kernel.WriteJSONAtomic(s.pendingSwitchPath(), p, 0o600)
}

func (s *Service) clearPendingSwitch() {
	_ = os.Remove(s.pendingSwitchPath())
}

func (s *Service) retryPendingSwitch() error {
	raw, err := os.ReadFile(s.pendingSwitchPath())
	if err != nil {
		return nil
	}
	var p pendingSwitch
	if err := json.Unmarshal(raw, &p); err != nil {
		s.clearPendingSwitch()
		return nil
	}
	body, _ := json.Marshal(map[string]any{"oldNodeId": p.OldNodeID, "newNodeId": p.NewNodeID})
	resp, errMsg := panelCall("/subscriptions/switch-node/"+p.SubscriptionID, "POST", body)
	if errMsg != "" {
		return errors.New(errMsg)
	}
	if ok, _ := resp["success"].(bool); !ok {
		return errors.New(strings.TrimSpace(fmt.Sprint(resp["message"])))
	}
	s.clearPendingSwitch()
	s.log.Printf("隧道巡检：重试节点切换成功 %s -> %s", p.OldAddress, p.NewAddress)
	return nil
}

func panelID(v any) string {
	switch x := v.(type) {
	case float64:
		if x == float64(int64(x)) {
			return strconv.FormatInt(int64(x), 10)
		}
		return strconv.FormatFloat(x, 'f', -1, 64)
	case string:
		return strings.TrimSpace(x)
	}
	return ""
}

func nodeEligible(n tunnelNode) (bool, string) {
	if n.MaxBandwidth < 200 {
		return false, fmt.Sprintf("%s 带宽 %.0fM 低于 200M", n.Name, n.MaxBandwidth)
	}
	if strings.Contains(n.Remark, "临时") {
		return false, n.Name + " 说明标注临时节点"
	}
	return true, ""
}

func tcpReachable(addr string, port int, timeout time.Duration) bool {
	conn, err := net.DialTimeout("tcp", net.JoinHostPort(addr, strconv.Itoa(port)), timeout)
	if err != nil {
		return false
	}
	_ = conn.Close()
	return true
}
