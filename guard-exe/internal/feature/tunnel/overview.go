package tunnel

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const panelBase = "https://api.88frp.com/api"

type panelState struct {
	mu       sync.Mutex
	token    string
	account  string
	checkin  string
	usedFile string
}

var panel = &panelState{}

func initPanel() {
	state := filepath.Join(kernel.AIRoot(), "assets", "state")
	panel.mu.Lock()
	defer panel.mu.Unlock()
	if v := strings.TrimSpace(os.Getenv("GUARD_PANEL_ACCOUNT_FILE")); v != "" {
		panel.account = v
	} else if panel.account == "" {
		panel.account = filepath.Join(state, "88frp-account.json")
	}
	if v := strings.TrimSpace(os.Getenv("GUARD_CHECKIN_STATE_FILE")); v != "" {
		panel.checkin = v
	} else if panel.checkin == "" {
		panel.checkin = filepath.Join(state, "88frp-checkin-state.json")
	}
	if panel.usedFile == "" {
		panel.usedFile = filepath.Join(state, "88frp-used-anchor.json")
	}
}

func panelAccount() (string, string) {
	initPanel()
	raw, err := os.ReadFile(panel.account)
	if err != nil {
		return "", ""
	}
	var doc map[string]any
	if json.Unmarshal(raw, &doc) != nil {
		return "", ""
	}
	u, _ := doc["username"].(string)
	p, _ := doc["password"].(string)
	return u, p
}

func readJSONFile(path string) map[string]any {
	var doc map[string]any
	if kernel.ReadJSON(path, &doc) != nil {
		return nil
	}
	return doc
}

func writeJSONFile(path string, doc any) {
	_ = kernel.WriteJSONAtomic(path, doc, 0o600)
}

func panelLogin() (string, error) {
	u, p := panelAccount()
	if u == "" || p == "" {
		return "", errors.New("88FRP 面板账号未配置")
	}
	body, _ := json.Marshal(map[string]string{"username": u, "password": p})
	req, _ := http.NewRequest("POST", panelBase+"/auth/login", bytes.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json")
	resp, err := (&http.Client{Timeout: 10 * time.Second}).Do(req)
	if err != nil {
		return "", fmt.Errorf("面板登录失败：%v", err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	var doc map[string]any
	_ = json.Unmarshal(raw, &doc)
	data, _ := doc["data"].(map[string]any)
	token, _ := data["token"].(string)
	if token == "" {
		return "", errors.New("面板登录响应缺少 token")
	}
	panel.mu.Lock()
	panel.token = token
	panel.mu.Unlock()
	return token, nil
}

func panelCall(path, method string, body []byte) (map[string]any, string) {
	return panelCallCtx(context.Background(), path, method, body)
}

func panelCallCtx(ctx context.Context, path, method string, body []byte) (map[string]any, string) {
	u, p := panelAccount()
	if u == "" || p == "" {
		return nil, "88FRP 面板账号未配置"
	}
	panel.mu.Lock()
	token := panel.token
	panel.mu.Unlock()
	for attempt := 0; attempt < 2; attempt++ {
		if token == "" {
			t, err := panelLogin()
			if err != nil {
				return nil, err.Error()
			}
			token = t
		}
		var rd io.Reader
		if body != nil {
			rd = bytes.NewReader(body)
		}
		req, _ := http.NewRequestWithContext(ctx, method, panelBase+path, rd)
		req.Header.Set("Authorization", "Bearer "+token)
		req.Header.Set("Accept", "application/json")
		if body != nil {
			req.Header.Set("Content-Type", "application/json")
		}
		client := &http.Client{Timeout: 10 * time.Second}
		resp, err := client.Do(req)
		if err != nil {
			return nil, "面板请求失败：" + err.Error()
		}
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
		resp.Body.Close()
		var doc map[string]any
		jsonErr := json.Unmarshal(raw, &doc)
		if resp.StatusCode == 401 && attempt == 0 {
			panel.mu.Lock()
			panel.token = ""
			panel.mu.Unlock()
			token = ""
			continue
		}
		if resp.StatusCode >= 400 && jsonErr != nil {
			return nil, fmt.Sprintf("面板请求失败：HTTP %d", resp.StatusCode)
		}
		if jsonErr != nil {
			return nil, fmt.Sprintf("面板响应解析失败：HTTP %d", resp.StatusCode)
		}
		return doc, ""
	}
	return nil, "面板请求失败"
}

func todayLocal() string { return time.Now().Format("2006-01-02") }

func signedToday(right map[string]any) bool {
	last, _ := right["lastSignInTime"].(string)
	if strings.HasPrefix(last, todayLocal()) {
		return true
	}
	state := readJSONFile(panel.checkin)
	return state != nil && fmt.Sprint(state["date"]) == todayLocal()
}

func todayGiftGB() float64 {
	state := readJSONFile(panel.checkin)
	if state == nil || fmt.Sprint(state["date"]) != todayLocal() {
		return 0
	}
	switch v := state["addedGb"].(type) {
	case float64:
		return v
	case string:
		f, _ := strconv.ParseFloat(v, 64)
		return f
	}
	return 0
}

func firstSub(payload map[string]any) map[string]any {
	data := payload["data"]
	switch v := data.(type) {
	case map[string]any:
		return v
	case []any:
		if len(v) > 0 {
			if m, ok := v[0].(map[string]any); ok {
				return m
			}
		}
	}
	return map[string]any{}
}

func panelGetMulti(paths map[string]string) map[string]struct {
	payload map[string]any
	err     string
} {
	out := map[string]struct {
		payload map[string]any
		err     string
	}{}
	var mu sync.Mutex
	var wg sync.WaitGroup
	for key, p := range paths {
		wg.Add(1)
		go func(k, path string) {
			defer wg.Done()
			pl, err := panelCall(path, "GET", nil)
			mu.Lock()
			out[k] = struct {
				payload map[string]any
				err     string
			}{pl, err}
			mu.Unlock()
		}(key, p)
	}
	wg.Wait()
	return out
}

func proxyPorts(cfgPath string) map[string]int {
	raw, err := os.ReadFile(cfgPath)
	if err != nil {
		return map[string]int{}
	}
	out := map[string]int{}
	blocks := regexp.MustCompile(`(?m)^\[\[proxies\]\]`).Split(string(raw), -1)
	nameRe := regexp.MustCompile(`(?m)^name\s*=\s*"([^"]+)"`)
	portRe := regexp.MustCompile(`(?m)^remotePort\s*=\s*(\d+)`)
	for _, b := range blocks {
		nm := nameRe.FindStringSubmatch(b)
		pm := portRe.FindStringSubmatch(b)
		if len(nm) > 1 && len(pm) > 1 {
			if n, err := strconv.Atoi(pm[1]); err == nil {
				out[nm[1]] = n
			}
		}
	}
	return out
}

func probeTunnels(serverAddr string, ports map[string]int) map[string]bool {
	out := map[string]bool{}
	var mu sync.Mutex
	var wg sync.WaitGroup
	for name, port := range ports {
		wg.Add(1)
		go func(k string, remote int) {
			defer wg.Done()
			ok := false
			addr := net.JoinHostPort(serverAddr, strconv.Itoa(remote))
			conn, err := net.DialTimeout("tcp", addr, 4*time.Second)
			if err == nil {
				_ = conn.SetDeadline(time.Now().Add(4 * time.Second))
				_, _ = conn.Write([]byte("GET /api/v1/discovery HTTP/1.0\r\nHost: " + serverAddr + "\r\n\r\n"))
				buf := make([]byte, 256)
				n, _ := conn.Read(buf)
				if n > 12 && strings.HasPrefix(string(buf[:n]), "HTTP/") {
					ok = true
				}
				conn.Close()
			}
			mu.Lock()
			out[k] = ok
			mu.Unlock()
		}(name, port)
	}
	wg.Wait()
	return out
}

func frpcProxyStates(logPath string) map[string]string {
	raw, err := os.ReadFile(logPath)
	if err != nil {
		return map[string]string{}
	}
	text := regexp.MustCompile(`\x1b\[[0-9;]*m`).ReplaceAllString(string(raw), "")
	states := map[string]string{}
	nameRe := regexp.MustCompile(`\[([A-Za-z0-9]{8,32})\]`)
	for _, line := range strings.Split(text, "\n") {
		for _, m := range nameRe.FindAllStringSubmatch(line, -1) {
			low := strings.ToLower(line)
			if strings.Contains(low, "start proxy success") {
				states[m[1]] = "运行中"
			} else if (strings.Contains(low, "error") || strings.Contains(low, "fatal")) && strings.Contains(low, "proxy") {
				part := line
				if i := strings.Index(line, "] "); i >= 0 {
					part = line[i+2:]
				}
				if len(part) > 80 {
					part = part[:80]
				}
				states[m[1]] = part
			}
		}
	}
	return states
}

func refineUsed(official float64, todayBytes int64) float64 {
	state := readJSONFile(panel.usedFile)
	if state == nil {
		state = map[string]any{}
	}
	toF := func(k string) float64 {
		switch v := state[k].(type) {
		case float64:
			return v
		}
		return 0
	}
	prevOfficial := toF("officialGb")
	prevDisplay := toF("displayGb")
	prevBytes := int64(toF("todayBytes"))
	anchor := func(display float64) float64 {
		rounded := float64(int(display*10000+0.5)) / 10000
		writeJSONFile(panel.usedFile, map[string]any{
			"officialGb": official, "displayGb": rounded, "todayBytes": todayBytes, "at": time.Now().Unix(),
		})
		return rounded
	}
	if prevBytes <= 0 || official < prevOfficial-1e-9 {
		return anchor(official)
	}
	estimate := prevDisplay + float64(todayBytes-prevBytes)/1e9
	if diff := estimate - official; diff > 0.02 || diff < -0.02 {
		return anchor(official)
	}
	return anchor(max(estimate, official-0.005))
}

func toFloat(v any) float64 {
	switch x := v.(type) {
	case float64:
		return x
	case int:
		return float64(x)
	case string:
		f, _ := strconv.ParseFloat(x, 64)
		return f
	}
	return 0
}

func toInt64(v any) int64 {
	switch x := v.(type) {
	case float64:
		return int64(x)
	case string:
		n, _ := strconv.ParseInt(x, 10, 64)
		return n
	}
	return 0
}

func (s *Service) fetchOverview() map[string]any {
	u, p := panelAccount()
	if u == "" || p == "" {
		return map[string]any{"ok": false, "configured": false, "error": "88FRP 面板账号未配置"}
	}
	subPayload, err := panelCall("/subscriptions/mine", "GET", nil)
	if err != "" {
		return map[string]any{"ok": false, "configured": true, "error": err}
	}
	sub := firstSub(subPayload)
	subID := sub["id"]
	if subID == nil {
		return map[string]any{"ok": false, "configured": true, "error": "未找到套餐订阅"}
	}
	idStr := fmt.Sprintf("%.0f", toFloat(subID))
	if f, ok := subID.(float64); ok && f == float64(int64(f)) {
		idStr = strconv.FormatInt(int64(f), 10)
	} else {
		idStr = fmt.Sprint(subID)
	}
	res := panelGetMulti(map[string]string{
		"tunnels": "/tunnels/subscription/" + idStr,
		"user":    "/users/mine",
		"traffic": "/traffic-logs/subscription/" + idStr,
	})
	tunRes := res["tunnels"]
	if tunRes.err != "" {
		return map[string]any{"ok": false, "configured": true, "error": tunRes.err}
	}
	trafficRes := res["traffic"]
	if trafficRes.err != "" {
		return map[string]any{"ok": false, "configured": true, "error": trafficRes.err}
	}
	cfg := s.settings.Get().Tunnel
	ports := proxyPorts(s.cfgPath)
	var tunnels []any
	if arr, ok := tunRes.payload["data"].([]any); ok {
		tunnels = arr
	} else if m, ok := tunRes.payload["data"].(map[string]any); ok {
		tunnels = []any{m}
	}
	// 子机隧道不在本机 tunnel.toml 里，按订阅列表里的 proxies_name + remote_port 一起探测在线状态。
	for _, raw := range tunnels {
		t, _ := raw.(map[string]any)
		if t == nil {
			continue
		}
		name := strings.TrimSpace(fmt.Sprint(t["proxies_name"]))
		if name == "" || name == "<nil>" {
			continue
		}
		if _, exists := ports[name]; !exists {
			if rp := int(toInt64(t["remote_port"])); rp > 0 {
				ports[name] = rp
			}
		}
	}
	live := probeTunnels(cfg.ServerAddr, ports)
	states := frpcProxyStates(filepath.Join(filepath.Dir(s.cfgPath), "..", "logs", "tunnel.log"))
	items := make([]map[string]any, 0, len(tunnels))
	for _, raw := range tunnels {
		t, _ := raw.(map[string]any)
		if t == nil {
			continue
		}
		name := fmt.Sprint(t["proxies_name"])
		if name == "<nil>" {
			name = ""
		}
		status := "状态未知"
		if ok, has := live[name]; has {
			if ok {
				status = "运行中"
			} else {
				st := states[name]
				if st == "" || st == "运行中" {
					st = "已断开"
				}
				status = st
			}
		}
		items = append(items, map[string]any{
			"name": t["name"], "protocol": orDefault(t["protocol"], "tcp"),
			"remotePort": t["remote_port"], "localPort": t["local_port"],
			"active": t["is_active"], "status": status,
		})
	}
	userData, _ := res["user"].payload["data"].(map[string]any)
	right, _ := userData["valueAddedRight"].(map[string]any)
	if right == nil {
		right = map[string]any{}
	}
	gift := toFloat(right["giftTraffic"])
	var rows []map[string]any
	if arr, ok := trafficRes.payload["data"].([]any); ok {
		for _, x := range arr {
			m, _ := x.(map[string]any)
			if m == nil {
				continue
			}
			date := fmt.Sprint(m["date"])
			if date == "" || date == "<nil>" {
				continue
			}
			rows = append(rows, map[string]any{"date": date, "bytes": toInt64(m["inboundTraffic"]) + toInt64(m["outboundTraffic"])})
		}
	}
	sort.SliceStable(rows, func(i, j int) bool { return rows[i]["date"].(string) > rows[j]["date"].(string) })
	sum := func(n int) int64 {
		var total int64
		for i := 0; i < len(rows) && i < n; i++ {
			total += rows[i]["bytes"].(int64)
		}
		return total
	}
	days := make([]map[string]any, 0, len(rows))
	var todayBytes int64
	today := todayLocal()
	for _, r := range rows {
		days = append(days, map[string]any{"date": r["date"], "bytes": r["bytes"]})
		if r["date"] == today {
			todayBytes = r["bytes"].(int64)
		}
	}
	usedOfficial := toFloat(sub["traffic_used_gb"])
	usedVal := refineUsed(usedOfficial, todayBytes)
	return map[string]any{
		"ok": true, "configured": true, "signedInToday": signedToday(right),
		"giftTrafficGb": gift, "todayGiftGb": todayGiftGB(),
		"serverHost": cfg.ServerAddr,
		"tunnels":    items,
		"traffic": map[string]any{
			"today": sum(1), "sevenDays": sum(7), "thirtyDays": sum(30), "days": days,
		},
		"usedGb": usedVal, "usedGbOfficial": usedOfficial, "limitGb": toFloat(sub["traffic_limit_gb"]),
	}
}

func orDefault(v any, def string) any {
	if v == nil || fmt.Sprint(v) == "" || fmt.Sprint(v) == "<nil>" {
		return def
	}
	return v
}

type overviewCache struct {
	mu   sync.Mutex
	at   time.Time
	data map[string]any
}

var ovCache = &overviewCache{}

func (s *Service) TunnelOverview(force bool) map[string]any {
	ovCache.mu.Lock()
	if !force && ovCache.data != nil && time.Since(ovCache.at) < 15*time.Second {
		data := ovCache.data
		ovCache.mu.Unlock()
		return data
	}
	ovCache.mu.Unlock()
	result := s.fetchOverview()
	if ok, _ := result["ok"].(bool); ok {
		ovCache.mu.Lock()
		ovCache.at = time.Now()
		ovCache.data = result
		ovCache.mu.Unlock()
	}
	return result
}

func (s *Service) handleTunnelOverview(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query().Get("refresh")
	force := q == "1" || q == "true" || q == "yes"
	result := s.TunnelOverview(force)
	if ok, _ := result["ok"].(bool); ok {
		result["ok"] = true
		gateway.WriteJSON(w, 200, result)
		return
	}
	gateway.WriteJSON(w, 200, result)
}

func (s *Service) handleTunnelCheckin(w http.ResponseWriter, _ *http.Request) {
	gateway.WriteJSON(w, 200, s.Checkin("手动"))
}

// Checkin 向 88FRP 面板签到并把赠送流量兑换进套餐；source 只用于日志区分触发来源。
func (s *Service) Checkin(source string) map[string]any {
	u, p := panelAccount()
	if u == "" || p == "" {
		return s.checkinFailed(source, map[string]any{"ok": false, "configured": false, "error": "88FRP 面板账号未配置"})
	}
	payload, err := panelCall("/domain/value-added-rights/signIn", "POST", nil)
	if err != "" {
		return s.checkinFailed(source, map[string]any{"ok": false, "configured": true, "error": err})
	}
	message := fmt.Sprint(payload["message"])
	if message == "<nil>" || message == "" {
		message = fmt.Sprint(payload["msg"])
	}
	if strings.ToLower(message) == "success" {
		message = "签到成功"
	}
	if message == "<nil>" {
		message = ""
	}
	signed := payload["success"] == true || strings.Contains(message, "已签到")
	if signed {
		writeJSONFile(panel.checkin, map[string]any{"date": todayLocal(), "at": time.Now().UTC().Format(time.RFC3339)})
	}
	result := map[string]any{"ok": true, "configured": true, "signed": signed, "message": message}
	if result["message"] == "" {
		result["message"] = "签到完成"
	}
	if signed {
		redeem := s.redeemGift()
		added := toFloat(redeem["addedTrafficGb"])
		redeemMsg := fmt.Sprint(redeem["message"])
		if redeemMsg == "<nil>" {
			redeemMsg = ""
		}
		if redeemMsg == "" {
			redeemMsg = fmt.Sprint(redeem["error"])
			if redeemMsg == "<nil>" {
				redeemMsg = ""
			}
		}
		if len(redeemMsg) > 60 {
			redeemMsg = redeemMsg[:60]
		}
		writeJSONFile(panel.checkin, map[string]any{
			"date": todayLocal(), "at": time.Now().UTC().Format(time.RFC3339),
			"addedGb": float64(int(added*1000+0.5)) / 1000, "redeemed": redeem["redeemed"] == true,
			"redeemMessage": redeemMsg,
		})
		result["redeem"] = redeem
		result["addedTrafficGb"] = added
	}
	ovCache.mu.Lock()
	ovCache.data = nil
	ovCache.mu.Unlock()
	if signed {
		s.log.Printf("隧道签到[%s]：%s，兑换 %g GB", source, message, toFloat(result["addedTrafficGb"]))
	} else {
		s.log.Printf("隧道签到[%s]未签上：%s", source, message)
	}
	return result
}

func (s *Service) checkinFailed(source string, result map[string]any) map[string]any {
	s.log.Printf("隧道签到[%s]失败：%v", source, result["error"])
	return result
}

func (s *Service) redeemGift() map[string]any {
	res := panelGetMulti(map[string]string{"user": "/users/mine", "subs": "/subscriptions/mine"})
	if res["user"].err != "" || res["subs"].err != "" {
		return map[string]any{"ok": false, "error": firstNonEmpty(res["user"].err, res["subs"].err)}
	}
	userData, _ := res["user"].payload["data"].(map[string]any)
	right, _ := userData["valueAddedRight"].(map[string]any)
	gift := toFloat(right["giftTraffic"])
	if gift <= 0 {
		return map[string]any{"ok": true, "redeemed": false, "message": "没有可兑换的赠送流量"}
	}
	sub := firstSub(res["subs"].payload)
	subID := sub["id"]
	if subID == nil {
		return map[string]any{"ok": false, "error": "未找到套餐订阅，无法兑换"}
	}
	body, _ := json.Marshal(map[string]any{"subscriptionId": subID, "trafficValue": gift})
	payload, err := panelCall("/subscriptions/redeem-gift-traffic", "POST", body)
	if err != "" {
		return map[string]any{"ok": false, "error": err}
	}
	inner, _ := payload["data"].(map[string]any)
	if payload["success"] == true {
		return map[string]any{"ok": true, "redeemed": true, "addedTrafficGb": inner["addedTraffic"], "remainingGiftTrafficGb": inner["remainingGiftTraffic"]}
	}
	msg := firstNonEmpty(fmt.Sprint(payload["message"]), fmt.Sprint(payload["msg"]), "兑换失败")
	return map[string]any{"ok": false, "error": msg}
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if v != "" && v != "<nil>" {
			return v
		}
	}
	return ""
}

func init() { initPanel() }

func (s *Service) handleTunnelQuota(w http.ResponseWriter, _ *http.Request) {
	u, p := panelAccount()
	if u == "" || p == "" {
		gateway.WriteJSON(w, 200, map[string]any{"ok": false, "configured": false, "error": "88FRP 面板账号未配置"})
		return
	}
	subPayload, err := panelCall("/subscriptions/mine", "GET", nil)
	if err != "" {
		gateway.WriteJSON(w, 200, map[string]any{"ok": false, "configured": true, "error": err})
		return
	}
	sub := firstSub(subPayload)
	userPayload, _ := panelCall("/users/mine", "GET", nil)
	userData, _ := userPayload["data"].(map[string]any)
	right, _ := userData["valueAddedRight"].(map[string]any)
	if right == nil {
		right = map[string]any{}
	}
	gateway.OK(w, map[string]any{
		"configured": true, "signedInToday": signedToday(right), "todayGiftGb": todayGiftGB(),
		"giftTrafficGb": toFloat(right["giftTraffic"]), "subscription": sub,
	})
}
