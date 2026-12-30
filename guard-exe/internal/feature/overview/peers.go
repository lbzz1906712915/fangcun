package overview

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"runtime"
	"sort"
	"strings"
	"time"

	fcauth "fangcun-guard/internal/feature/auth"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type peerSession struct {
	connID uint64
	device map[string]any
	events chan string
	stop   chan struct{}
}

type knownPeer struct {
	ID       string           `json:"id"`
	Name     string           `json:"name"`
	Platform string           `json:"platform"`
	Edition  string           `json:"edition"`
	Routes   []map[string]any `json:"routes"`
	LastSeen time.Time        `json:"lastSeen"`
}

// 已知子机保留 30 天；超过没再连过就清掉，避免设备管理里堆过期条目。
const peerKnownTTL = 30 * 24 * time.Hour

type peerHello struct {
	ID       string           `json:"id"`
	Name     string           `json:"name"`
	Platform string           `json:"platform"`
	Edition  string           `json:"edition"`
	Routes   []map[string]any `json:"routes"`
}

// SelfDevice 是本机在主机设备列表里的那一条，子机登记和主机发现共用同一份口径。
func (s *Service) SelfDevice() map[string]any {
	payload := s.discoveryPayload()
	routes, _ := payload["services"].(map[string]any)["daemon-gateway"].(map[string]any)["routes"]
	return map[string]any{
		"id": payload["instanceId"], "name": payload["host"],
		"platform": payload["platform"], "edition": payload["edition"],
		"routes": routes, "online": true, "role": "host",
	}
}

func (s *Service) loadKnownPeersLocked() {
	if s.knownPeers == nil {
		s.knownPeers = map[string]knownPeer{}
	}
	raw, err := os.ReadFile(s.peerStorePath)
	if err != nil {
		return
	}
	var list []knownPeer
	if json.Unmarshal(raw, &list) != nil {
		return
	}
	cutoff := time.Now().Add(-peerKnownTTL)
	for _, p := range list {
		if strings.TrimSpace(p.ID) == "" || p.LastSeen.Before(cutoff) {
			continue
		}
		s.knownPeers[p.ID] = p
	}
}

func (s *Service) saveKnownPeersLocked() {
	if s.peerStorePath == "" {
		return
	}
	list := make([]knownPeer, 0, len(s.knownPeers))
	for _, p := range s.knownPeers {
		list = append(list, p)
	}
	sort.Slice(list, func(i, j int) bool { return list[i].ID < list[j].ID })
	_ = kernel.WriteJSONAtomic(s.peerStorePath, list, 0o644)
}

func (s *Service) notifyPeersChanged() {
	if s.bus != nil {
		s.bus.Publish("peers.changed", map[string]any{})
	}
}

// HostDevices 返回主机自己 + 已知子机；online 由与主机的长连接实时决定，
// 离线子机保留上次的路由与身份，APP 据此显示灰色离线项。
func (s *Service) HostDevices() []map[string]any {
	self := s.SelfDevice()
	out := []map[string]any{self}
	selfID, _ := self["id"].(string)
	s.peerMu.Lock()
	idsSet := map[string]bool{}
	live := map[string]map[string]any{}
	for id, sess := range s.peerConns {
		if id == selfID {
			continue
		}
		idsSet[id] = true
		live[id] = sess.device
	}
	for id := range s.knownPeers {
		if id != selfID {
			idsSet[id] = true
		}
	}
	ids := make([]string, 0, len(idsSet))
	for id := range idsSet {
		ids = append(ids, id)
	}
	known := make(map[string]knownPeer, len(ids))
	for _, id := range ids {
		if rec, ok := s.knownPeers[id]; ok {
			known[id] = rec
		}
	}
	s.peerMu.Unlock()
	sort.Strings(ids)
	for _, id := range ids {
		if dev, ok := live[id]; ok {
			out = append(out, dev)
			continue
		}
		rec, ok := known[id]
		if !ok {
			continue
		}
		out = append(out, map[string]any{
			"id": rec.ID, "name": rec.Name, "platform": rec.Platform, "edition": rec.Edition,
			"routes": rec.Routes, "online": false, "role": "peer",
			"lastSeen": rec.LastSeen.UTC().Format(time.RFC3339),
		})
	}
	return out
}

func sortStrings(list []string) {
	sort.Strings(list)
}

func normalizePeerRoutes(in []map[string]any) []map[string]any {
	out := make([]map[string]any, 0, len(in))
	for _, r := range in {
		if len(out) >= 16 {
			break
		}
		base, _ := r["baseUrl"].(string)
		base = strings.TrimRight(strings.TrimSpace(base), "/")
		if !strings.HasPrefix(base, "http://") && !strings.HasPrefix(base, "https://") {
			continue
		}
		item := map[string]any{"baseUrl": base}
		if v, ok := r["transport"].(string); ok && strings.TrimSpace(v) != "" {
			item["transport"] = strings.TrimSpace(v)
		}
		if v, ok := r["name"].(string); ok && strings.TrimSpace(v) != "" {
			item["name"] = strings.TrimSpace(v)
		}
		if v, ok := r["priority"].(float64); ok {
			item["priority"] = v
		}
		if v, ok := r["healthy"].(bool); ok {
			item["healthy"] = v
		}
		out = append(out, item)
	}
	return out
}

// HasKnownPeer 供鉴权迁移判断：peers.json 里记录过的旧子机才允许无令牌首连换机器令牌。
func (s *Service) HasKnownPeer(id string) bool {
	s.peerMu.Lock()
	defer s.peerMu.Unlock()
	_, ok := s.knownPeers[id]
	return ok
}

// UpdatePeerRoutes 子机换 frp 节点/端口或局域网 IP 后原地更新主机记录的路由，
// 设备表通过 peers.changed 推给手机，不用等子机重连主机。
func (s *Service) UpdatePeerRoutes(id string, routes []map[string]any) bool {
	routes = normalizePeerRoutes(routes)
	if len(routes) == 0 {
		return false
	}
	changed := false
	s.peerMu.Lock()
	if rec, ok := s.knownPeers[id]; ok {
		if fmt.Sprint(rec.Routes) != fmt.Sprint(routes) {
			rec.Routes = routes
			rec.LastSeen = time.Now()
			s.knownPeers[id] = rec
			changed = true
		}
	}
	if sess, ok := s.peerConns[id]; ok {
		dev := map[string]any{}
		for k, v := range sess.device {
			dev[k] = v
		}
		if fmt.Sprint(dev["routes"]) != fmt.Sprint(routes) {
			dev["routes"] = routes
			sess.device = dev
			s.peerConns[id] = sess
			changed = true
		}
	}
	if changed {
		s.saveKnownPeersLocked()
	}
	s.peerMu.Unlock()
	if changed {
		s.notifyPeersChanged()
	}
	return changed
}

func (s *Service) handlePeerRoutes(w http.ResponseWriter, r *http.Request) {
	if s.auth == nil {
		gateway.Fail(w, http.StatusUnauthorized, "unauthorized", "鉴权未启用")
		return
	}
	p, ok := fcauth.PrincipalFrom(r.Context())
	if !ok || p.Kind != fcauth.KindNode || strings.TrimSpace(p.ID) == "" {
		gateway.Fail(w, http.StatusForbidden, "forbidden", "只有已认证的子机可以更新路由")
		return
	}
	var in struct {
		Routes []map[string]any `json:"routes"`
	}
	if err := gateway.DecodeJSON(r, &in); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if len(normalizePeerRoutes(in.Routes)) == 0 {
		gateway.Fail(w, http.StatusBadRequest, "bad-routes", "缺少可用路由")
		return
	}
	s.UpdatePeerRoutes(p.ID, in.Routes)
	gateway.OK(w, map[string]any{"updated": true, "id": p.ID})
}

func (s *Service) handlePeerConnect(w http.ResponseWriter, r *http.Request) {
	var hello peerHello
	if err := gateway.DecodeJSON(r, &hello); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	hello.ID = strings.TrimSpace(hello.ID)
	if hello.ID == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-peer", "子机缺少设备 id")
		return
	}
	routes := normalizePeerRoutes(hello.Routes)
	if len(routes) == 0 {
		gateway.Fail(w, http.StatusBadRequest, "bad-peer", "子机缺少可用路由")
		return
	}
	pendingToken := ""
	if s.auth != nil {
		token := strings.TrimSpace(r.Header.Get("Authorization"))
		if len(token) >= 7 && strings.EqualFold(token[:7], "Bearer ") {
			token = strings.TrimSpace(token[7:])
		}
		allowed, pending := s.auth.AuthorizeNodeConnect(token, hello.ID, hello.Name)
		if !allowed {
			gateway.Fail(w, http.StatusUnauthorized, "unauthorized", "子机未配对，请在主机端登记后再连接")
			return
		}
		pendingToken = pending
	}
	flusher, ok := w.(http.Flusher)
	if !ok {
		gateway.Fail(w, http.StatusInternalServerError, "stream-unsupported", "streaming unsupported")
		return
	}
	device := map[string]any{
		"id": hello.ID, "name": strings.TrimSpace(hello.Name),
		"platform": strings.TrimSpace(hello.Platform), "edition": strings.TrimSpace(hello.Edition),
		"routes": routes, "online": true, "role": "peer",
	}
	s.peerMu.Lock()
	if s.peerConns == nil {
		s.peerConns = map[string]peerSession{}
	}
	if s.knownPeers == nil {
		s.knownPeers = map[string]knownPeer{}
	}
	s.peerSeq++
	connID := s.peerSeq
	events := make(chan string, 8)
	stop := make(chan struct{})
	if old, exists := s.peerConns[hello.ID]; exists && old.stop != nil {
		close(old.stop)
	}
	s.peerConns[hello.ID] = peerSession{connID: connID, device: device, events: events, stop: stop}
	s.knownPeers[hello.ID] = knownPeer{
		ID: hello.ID, Name: strings.TrimSpace(hello.Name),
		Platform: strings.TrimSpace(hello.Platform), Edition: strings.TrimSpace(hello.Edition),
		Routes: routes, LastSeen: time.Now(),
	}
	s.saveKnownPeersLocked()
	s.peerMu.Unlock()
	s.notifyPeersChanged()
	defer func() {
		removed := false
		s.peerMu.Lock()
		if sess, ok := s.peerConns[hello.ID]; ok && sess.connID == connID {
			delete(s.peerConns, hello.ID)
			if rec, ok := s.knownPeers[hello.ID]; ok {
				rec.LastSeen = time.Now()
				s.knownPeers[hello.ID] = rec
				s.saveKnownPeersLocked()
			}
			removed = true
		}
		s.peerMu.Unlock()
		if removed {
			s.notifyPeersChanged()
		}
	}()

	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.WriteHeader(http.StatusOK)
	_, _ = fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()
	if pendingToken != "" {
		raw, _ := json.Marshal(map[string]any{"token": pendingToken})
		_, _ = fmt.Fprintf(w, "event: auth-node\ndata: %s\n\n", raw)
		flusher.Flush()
		if s.auth != nil {
			s.auth.MarkNodeDelivered(hello.ID)
		}
		return
	}
	_, _ = fmt.Fprint(w, "event: auth-sync\ndata: 1\n\n")
	flusher.Flush()
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-stop:
			return
		case ev := <-events:
			if _, err := fmt.Fprintf(w, "event: %s\ndata: 1\n\n", ev); err != nil {
				return
			}
			flusher.Flush()
		case <-ticker.C:
			if _, err := fmt.Fprint(w, ": ping\n\n"); err != nil {
				return
			}
			flusher.Flush()
		}
	}
}

func (s *Service) handlePeerEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		gateway.Fail(w, http.StatusInternalServerError, "stream-unsupported", "streaming unsupported")
		return
	}
	emit := func() {
		raw, err := json.Marshal(map[string]any{"devices": s.HostDevices()})
		if err != nil {
			return
		}
		_, _ = fmt.Fprintf(w, "event: devices\ndata: %s\n\n", raw)
		flusher.Flush()
	}
	changes := make(chan struct{}, 1)
	if s.bus != nil {
		unsub := s.bus.Subscribe("peers.changed", func(kernel.Event) {
			select {
			case changes <- struct{}{}:
			default:
			}
		})
		defer unsub()
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.WriteHeader(http.StatusOK)
	_, _ = fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()
	emit()
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case <-changes:
			emit()
		case <-ticker.C:
			if _, err := fmt.Fprint(w, ": ping\n\n"); err != nil {
				return
			}
			flusher.Flush()
		}
	}
}

func (s *Service) handlePeerForget(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(gateway.Param(r, "id"))
	if id == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-peer", "缺少设备 id")
		return
	}
	s.peerMu.Lock()
	_, known := s.knownPeers[id]
	sess, live := s.peerConns[id]
	if !known && !live {
		s.peerMu.Unlock()
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这台已知子机")
		return
	}
	delete(s.knownPeers, id)
	if live {
		delete(s.peerConns, id)
		if sess.stop != nil {
			close(sess.stop)
		}
	}
	s.saveKnownPeersLocked()
	s.peerMu.Unlock()
	s.notifyPeersChanged()
	gateway.OK(w, map[string]any{"ok": true, "id": id})
}

// NotifyPeers 沿已建立的主机长连接给子机推事件，省掉子机纯轮询等主机同步。
func (s *Service) NotifyPeers(event string) {
	if strings.TrimSpace(event) == "" {
		return
	}
	s.peerMu.Lock()
	defer s.peerMu.Unlock()
	for _, sess := range s.peerConns {
		if sess.events == nil {
			continue
		}
		select {
		case sess.events <- event:
		default:
		}
	}
}

// RunPeerConnector 子机主动连主机并保持长连接：连上后主机才会把子机列入设备列表，
// 连接断开自动退避重连，不用轮询。每次收到主机心跳顺手比对路由，变了就原地更新主机。
func RunPeerConnector(ctx context.Context, base func() string, self func() map[string]any, token func() string,
	onEvent func(event, data string), onHeartbeat func(), log *kernel.Logger) {
	backoff := time.Second
	for {
		if ctx.Err() != nil {
			return
		}
		url := strings.TrimRight(strings.TrimSpace(base()), "/")
		if url == "" {
			if !sleepContext(ctx, time.Second) {
				return
			}
			continue
		}
		tok := ""
		if token != nil {
			tok = token()
		}
		connected, err := connectToHost(ctx, url, self(), tok, log, onEvent, onHeartbeat)
		if ctx.Err() != nil {
			return
		}
		if connected {
			backoff = time.Second
			if log != nil {
				log.Printf("与主机的连接断开: %v", err)
			}
		} else if log != nil {
			log.Printf("连接主机失败: %v", err)
		}
		if !sleepContext(ctx, backoff) {
			return
		}
		if backoff < 30*time.Second {
			backoff *= 2
			if backoff > 30*time.Second {
				backoff = 30 * time.Second
			}
		}
	}
}

func sleepContext(ctx context.Context, d time.Duration) bool {
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-t.C:
		return true
	}
}

func connectToHost(ctx context.Context, hostBase string, self map[string]any, token string,
	log *kernel.Logger, onEvent func(event, data string), onHeartbeat func()) (bool, error) {
	body, _ := json.Marshal(self)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, hostBase+"/api/v1/peers/connect", bytes.NewReader(body))
	if err != nil {
		return false, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "text/event-stream")
	if strings.TrimSpace(token) != "" {
		req.Header.Set("Authorization", "Bearer "+strings.TrimSpace(token))
	}
	dialer := &net.Dialer{Timeout: 10 * time.Second, KeepAlive: 20 * time.Second}
	client := &http.Client{Transport: &http.Transport{
		Proxy: nil, DisableKeepAlives: true, DialContext: dialer.DialContext,
		ResponseHeaderTimeout: 15 * time.Second,
	}}
	resp, err := client.Do(req)
	if err != nil {
		return false, err
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return false, fmt.Errorf("主机返回 HTTP %d %s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	if log != nil {
		log.Printf("已与主机建立连接: %s (%s/%s)", hostBase, runtime.GOOS, editionName())
	}
	// 主机 15 秒一次 ping；45 秒没有任何字节就主动断掉重连，避免半开连接一直挂着假在线。
	watchdog := time.AfterFunc(45*time.Second, func() { _ = resp.Body.Close() })
	defer watchdog.Stop()
	scanner := bufio.NewScanner(resp.Body)
	scanner.Buffer(make([]byte, 0, 4096), 64*1024)
	var ev, data string
	dispatch := func() {
		if ev != "" && onEvent != nil {
			onEvent(ev, data)
		}
		ev, data = "", ""
	}
	for scanner.Scan() {
		watchdog.Reset(45 * time.Second)
		line := scanner.Text()
		trimmed := strings.TrimSpace(line)
		switch {
		case trimmed == "":
			dispatch()
		case strings.HasPrefix(trimmed, "event:"):
			ev = strings.TrimSpace(strings.TrimPrefix(trimmed, "event:"))
		case strings.HasPrefix(trimmed, "data:"):
			data = strings.TrimSpace(strings.TrimPrefix(trimmed, "data:"))
		case strings.HasPrefix(trimmed, ": ping"):
			if onHeartbeat != nil {
				onHeartbeat()
			}
		}
	}
	dispatch()
	if err := scanner.Err(); err != nil {
		return true, err
	}
	return true, fmt.Errorf("主机连接已关闭")
}

// PushRoutes 子机在心跳里发现自身路由变化后，用机器令牌原地通知主机更新设备表。
func PushRoutes(ctx context.Context, hostBase, token string, self map[string]any) error {
	hostBase = strings.TrimRight(strings.TrimSpace(hostBase), "/")
	if hostBase == "" || strings.TrimSpace(token) == "" {
		return fmt.Errorf("缺少主机地址或机器令牌")
	}
	routes, _ := self["routes"]
	body, _ := json.Marshal(map[string]any{"routes": routes})
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, hostBase+"/api/v1/peers/routes", bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", "Bearer "+strings.TrimSpace(token))
	client := &http.Client{Timeout: 8 * time.Second, Transport: &http.Transport{Proxy: nil, DisableKeepAlives: true}}
	resp, err := client.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 2048))
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("HTTP %d %s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	return nil
}

// PeerBases 返回当前在线子机的公网入口（主机从子机登记和路由更新里已经拿到域名路由），
// 更新通知/模块分发直接用这张表，不再登录 88FRP 面板按节点 IP 和 remote_port 现拼。
func (s *Service) PeerBases() []string {
	s.peerMu.Lock()
	defer s.peerMu.Unlock()
	seen := map[string]bool{}
	out := make([]string, 0, len(s.peerConns))
	for _, sess := range s.peerConns {
		routes, _ := sess.device["routes"].([]map[string]any)
		var fallback string
		for _, r := range routes {
			base, _ := r["baseUrl"].(string)
			base = strings.TrimRight(strings.TrimSpace(base), "/")
			if !strings.HasPrefix(base, "http://") && !strings.HasPrefix(base, "https://") {
				continue
			}
			transport, _ := r["transport"].(string)
			if transport == "frp" {
				if !seen[base] {
					seen[base] = true
					out = append(out, base)
				}
				fallback = ""
				break
			}
			if fallback == "" {
				fallback = base
			}
		}
		if fallback != "" && !seen[fallback] {
			seen[fallback] = true
			out = append(out, fallback)
		}
	}
	sort.Strings(out)
	return out
}

// RewritePeerTunnelIP 主机切换 88FRP 节点后把已知/在线子机的 frp 路由改到新节点 IP，
// 端口沿用各子机自己的映射；局域网路由不动，设备表变化通过 peers.changed 推给手机。
// 子机离线时也得改，否则主机下发的设备表里会一直留着旧节点 IP。
func (s *Service) RewritePeerTunnelIP(ip string) bool {
	ip = strings.TrimSpace(ip)
	if ip == "" {
		return false
	}
	rewriteRoutes := func(routes []map[string]any) ([]map[string]any, bool) {
		changed := false
		out := make([]map[string]any, 0, len(routes))
		for _, r := range routes {
			item := map[string]any{}
			for k, v := range r {
				item[k] = v
			}
			base, _ := item["baseUrl"].(string)
			transport, _ := item["transport"].(string)
			if strings.TrimSpace(base) != "" && !strings.EqualFold(strings.TrimSpace(transport), "lan") {
				if next, ok := replaceURLHost(base, ip); ok {
					item["baseUrl"] = next
					changed = true
				}
			}
			out = append(out, item)
		}
		return out, changed
	}
	changed := false
	s.peerMu.Lock()
	for id, rec := range s.knownPeers {
		routes, c := rewriteRoutes(rec.Routes)
		if c {
			rec.Routes = routes
			s.knownPeers[id] = rec
			changed = true
		}
	}
	for id, sess := range s.peerConns {
		routes, _ := sess.device["routes"].([]map[string]any)
		if routes == nil {
			if raw, ok := sess.device["routes"].([]any); ok {
				for _, item := range raw {
					if m, ok := item.(map[string]any); ok {
						routes = append(routes, m)
					}
				}
			}
		}
		if next, c := rewriteRoutes(routes); c {
			dev := map[string]any{}
			for k, v := range sess.device {
				dev[k] = v
			}
			dev["routes"] = next
			sess.device = dev
			s.peerConns[id] = sess
			changed = true
		}
	}
	if changed {
		s.saveKnownPeersLocked()
	}
	s.peerMu.Unlock()
	if changed {
		s.notifyPeersChanged()
	}
	return changed
}

func replaceURLHost(raw, ip string) (string, bool) {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil || u.Host == "" || u.Hostname() == ip {
		return raw, false
	}
	port := u.Port()
	host := ip
	if strings.Contains(ip, ":") {
		host = "[" + ip + "]"
	}
	if port != "" {
		u.Host = host + ":" + port
	} else {
		u.Host = host
	}
	return u.String(), true
}
