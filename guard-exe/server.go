package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

var lockMu sync.Mutex
var locksFile = filepath.Join(appPaths().StateDir, "session-locks.json")

// App 自己发起的会话白名单：Windows 上 DeepSeek Harness 与 EXE 共用同一个 OpenCode 数据目录，
// 不隔离的话 DSH 的调试会话会出现在 App 会话列表里并被冷启动自动打开，App 发消息就串进 DSH 正在跑的任务。
var appSessMu sync.Mutex
var appSessionsFile = filepath.Join(appPaths().StateDir, "app-sessions.json")

func loadAppSessions() map[string]bool {
	appSessMu.Lock()
	defer appSessMu.Unlock()
	raw, err := os.ReadFile(appSessionsFile)
	if err != nil {
		return map[string]bool{}
	}
	var m map[string]bool
	_ = json.Unmarshal(raw, &m)
	if m == nil {
		m = map[string]bool{}
	}
	return m
}

func isAppSession(id string) bool {
	if id == "" {
		return false
	}
	return loadAppSessions()[id]
}

func markAppSession(id string) {
	if id == "" {
		return
	}
	appSessMu.Lock()
	defer appSessMu.Unlock()
	m := map[string]bool{}
	if raw, err := os.ReadFile(appSessionsFile); err == nil {
		_ = json.Unmarshal(raw, &m)
	}
	if m == nil {
		m = map[string]bool{}
	}
	if m[id] {
		return
	}
	m[id] = true
	_ = writeJSONFile(appSessionsFile, m)
}

func loadLocks() map[string]bool {
	lockMu.Lock()
	defer lockMu.Unlock()
	raw, err := os.ReadFile(locksFile)
	if err != nil {
		return map[string]bool{}
	}
	var m map[string]bool
	_ = json.Unmarshal(raw, &m)
	if m == nil {
		m = map[string]bool{}
	}
	return m
}

func saveLocks(m map[string]bool) {
	lockMu.Lock()
	defer lockMu.Unlock()
	_ = writeJSONFile(locksFile, m)
}

func sendJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	raw, _ := json.Marshal(v)
	_, _ = w.Write(raw)
}

func okJSON(w http.ResponseWriter, v map[string]any) {
	if v == nil {
		v = map[string]any{}
	}
	v["ok"] = true
	sendJSON(w, 200, v)
}

func failJSON(w http.ResponseWriter, code int, errCode, msg string) {
	sendJSON(w, code, map[string]any{"ok": false, "error": errCode, "message": msg})
}

func localIPs() []string {
	var out []string
	addrs, _ := net.InterfaceAddrs()
	for _, a := range addrs {
		if ipnet, ok := a.(*net.IPNet); ok && !ipnet.IP.IsLoopback() {
			if ip4 := ipnet.IP.To4(); ip4 != nil {
				out = append(out, ip4.String())
			}
		}
	}
	sort.Strings(out)
	return out
}

type appServer struct {
	port int
}

func (a *appServer) handler() http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		path := strings.TrimSuffix(r.URL.Path, "/")
		if path == "" {
			path = "/"
		}
		switch r.Method {
		case "GET":
			a.get(w, r, path)
		case "POST":
			a.post(w, r, path)
		case "DELETE", "PUT", "OPTIONS":
			if path == "/api/v1/bridge/events" {
				a.get(w, r, path)
				return
			}
			failJSON(w, 404, "not-found", "")
		default:
			failJSON(w, 405, "method-not-allowed", "")
		}
	})
}

func (a *appServer) get(w http.ResponseWriter, r *http.Request, path string) {
	switch path {
	case "/", "/help", "/api/v1/help":
		okJSON(w, map[string]any{
			"service": "guard", "name": "Fangcun Guard EXE", "version": appVersion,
			"edition": "lite", "platform": "windows",
			"routes": []map[string]any{
				{"method": "GET", "path": "/api/v1/discovery"},
				{"method": "GET", "path": "/api/v1/snapshot"},
				{"method": "GET", "path": "/api/v1/units"},
				{"method": "GET", "path": "/api/v1/models"},
				{"method": "GET", "path": "/api/v1/bridge/sessions"},
				{"method": "GET", "path": "/api/v1/chat/events"},
				{"method": "GET", "path": "/api/v1/update"},
			},
		})
		return
	case "/api/v1/discovery", "/.well-known/guard.json", "/.well-known/dsh.json":
		routes := []map[string]any{
			{"name": "frp", "baseUrl": fmt.Sprintf("http://%s:%d/", frpServer, frpRemotePort),
				"transport": "frp", "priority": 20, "healthy": frpcMgr.running()},
		}
		if ips := localIPs(); len(ips) > 0 {
			routes = append([]map[string]any{{
				"name": "lan", "baseUrl": fmt.Sprintf("http://%s:%d/", ips[0], a.port),
				"transport": "lan", "priority": 10, "healthy": true,
			}}, routes...)
		}
		okJSON(w, map[string]any{
			"schema": "guard.discovery.v1", "instanceId": instanceID(),
			"host": hostName(), "platform": "windows", "edition": "lite",
			"generatedAt": time.Now().UTC().Format(time.RFC3339),
			"ttlSec":      30,
			"services": map[string]any{
				"daemon-gateway": map[string]any{
					"state": "running", "routes": routes,
				},
			},
		})
		return
	case "/api/v1/snapshot", "/status":
		okJSON(w, map[string]any{
			"service": "guard", "version": appVersion,
			"control":          map[string]any{"host": "0.0.0.0", "port": a.port, "pid": os.Getpid()},
			"full_disk_access": map[string]any{"ok": true, "available": false, "note": "Windows 无 TCC 目录授权"},
			"services": map[string]any{
				"bridge":         map[string]any{"id": "bridge", "name": "Bridge 聊天桥", "port": a.port, "running": true, "healthy": true},
				"opencode-serve": map[string]any{"id": "opencode-serve", "name": "OpenCode 引擎", "port": servePort(), "running": supervisor.Running(), "healthy": supervisor.serveAlive()},
				"tunnel":         map[string]any{"id": "tunnel", "name": "隧道", "port": 10585, "running": frpcMgr.running(), "healthy": frpcMgr.running()},
			},
			"servicesOrder":      []string{"tunnel", "bridge", "opencode-serve"},
			"autoRelaunch":       true,
			"devices":            []any{},
			"debugTarget":        map[string]any{"usable": false, "reason": "精简版不提供 Android 设备与调试"},
			"macProcesses":       []any{},
			"deviceId":           r.Header.Get("X-Device-ID"),
			"temporary_services": map[string]any{},
		})
		return
	case "/api/v1/overview":
		okJSON(w, map[string]any{"services": map[string]any{"running": 3, "total": 3}, "devices": map[string]any{"online": 0, "total": 0}})
		return
	case "/api/v1/units":
		units := []map[string]any{
			{"id": "bridge", "name": "Bridge 聊天桥", "kind": "service", "owner": "system", "status": "running", "healthy": true, "port": a.port, "actions": []string{"start", "stop", "restart"}},
			{"id": "opencode-serve", "name": "OpenCode 引擎", "kind": "service", "owner": "system", "status": boolStatus(supervisor.Running()), "healthy": supervisor.serveAlive(), "port": servePort(), "actions": []string{"restart"}},
			{"id": "tunnel", "name": "隧道", "kind": "service", "owner": "system", "status": boolStatus(frpcMgr.running()), "healthy": frpcMgr.running(), "port": 10585, "actions": []string{"start", "stop", "restart"}},
		}
		okJSON(w, map[string]any{"units": units, "count": len(units)})
		return
	case "/api/v1/settings":
		okJSON(w, map[string]any{"autoRelaunch": true})
		return
	case "/api/v1/update":
		info, err := fetchLatestRelease(false)
		sendJSON(w, 200, updateInfoMap(info, err))
		return
	case "/api/v1/opencode/versions":
		st := readVersionState()
		okJSON(w, map[string]any{"active": st.Active, "previous": st.Previous, "versions": listOpencodeVersions(), "embedded": opencodeVersion})
		return
	case "/api/v1/models":
		a.handleModels(w)
		return
	case "/api/v1/bridge/sessions":
		a.handleSessions(w, r)
		return
	case "/api/v1/bridge/session":
		a.handleSessionHistory(w, r)
		return
	case "/api/v1/bridge/models":
		a.handleBridgeModels(w)
		return
	case "/api/v1/bridge/model":
		sel := readModelSelection()
		okJSON(w, map[string]any{"selection": sel})
		return
	case "/api/v1/bridge/inbox":
		okJSON(w, map[string]any{"items": []any{}})
		return
	case "/api/v1/bridge/events":
		a.handleRawEvents(w, r)
		return
	case "/api/v1/chat/events":
		a.handleChatEvents(w, r)
		return
	case "/api/v1/chat/snapshot":
		sendJSON(w, 200, eventHub.snapshot())
		return
	case "/api/v1/tools":
		okJSON(w, map[string]any{"tools": []any{}})
		return
	case "/api/v1/rules":
		okJSON(w, map[string]any{"rules": []any{}})
		return
	case "/api/v1/skills":
		okJSON(w, map[string]any{"skills": []any{}})
		return
	case "/api/v1/logs":
		a.handleLogs(w, r)
		return
	case "/api/v1/memory":
		a.handleMemoryProxy(w, r)
		return
	}
	if strings.HasPrefix(path, "/api/v1/units/") {
		id := strings.TrimPrefix(path, "/api/v1/units/")
		if id != "" {
			okJSON(w, map[string]any{"unit": map[string]any{"id": id, "kind": "service", "name": id,
				"status": "running", "healthy": true, "actions": []string{"start", "stop", "restart"}}})
			return
		}
	}
	failJSON(w, 404, "not-found", "没有这个接口: "+path)
}

func boolStatus(b bool) string {
	if b {
		return "running"
	}
	return "stopped"
}

func hostName() string {
	h, err := os.Hostname()
	if err != nil || h == "" {
		return "windows"
	}
	return h
}

// ---------- models ----------

func (a *appServer) handleModels(w http.ResponseWriter) {
	_ = supervisor.Ensure()
	providers := []map[string]any{}
	code, raw, err := supervisor.serveRequest("GET", "/api/model", nil, 15*time.Second)
	if err == nil && code == 200 {
		rows := sliceVal(unwrapData(raw))
		names := map[string]string{}
		if c2, r2, e2 := supervisor.serveRequest("GET", "/api/provider", nil, 10*time.Second); e2 == nil && c2 == 200 {
			for _, item := range sliceVal(unwrapData(r2)) {
				if m, ok := item.(map[string]any); ok {
					id := strVal(m, "id")
					if id != "" {
						names[id] = strVal(m, "name")
					}
				}
			}
		}
		groups := map[string]map[string]any{}
		order := []string{}
		for _, item := range rows {
			m, ok := item.(map[string]any)
			if !ok {
				continue
			}
			pid := strVal(m, "providerID")
			mid := strVal(m, "modelID", "id")
			if pid == "" || mid == "" {
				continue
			}
			if settings := mapVal(m, "settings"); settings != nil {
				if dis, _ := settings["disabled"].(bool); dis {
					continue
				}
			}
			g := groups[pid]
			if g == nil {
				name := names[pid]
				if name == "" {
					name = pid
				}
				g = map[string]any{"id": pid, "name": name, "configured": true,
					"bridgeProvider": pid, "models": []map[string]any{}}
				if q := liteQuotaBlock(pid); q != nil {
					g["quota"] = q
				}
				groups[pid] = g
				order = append(order, pid)
			}
			variants := []string{}
			for _, v := range sliceVal(m, "variants") {
				if vm, ok := v.(map[string]any); ok {
					if id := strVal(vm, "id"); id != "" {
						variants = append(variants, id)
					}
				}
			}
			modelName := strVal(m, "name")
			if modelName == "" {
				modelName = mid
			}
			g["models"] = append(g["models"].([]map[string]any), map[string]any{
				"id": mid, "name": modelName, "enabled": true, "variants": variants,
			})
		}
		for _, pid := range order {
			models := groups[pid]["models"].([]map[string]any)
			if len(models) == 0 {
				continue
			}
			providers = append(providers, groups[pid])
		}
	}
	body := map[string]any{"ok": true, "providers": providers}
	if len(providers) > 0 {
		def := map[string]any{}
		user := loadConfig()
		ref := user.Model
		if ref == "" {
			ref = "opencode-go/deepseek-v4.1-flash"
		}
		parts := strings.SplitN(ref, "/", 2)
		if len(parts) == 2 {
			def["provider"] = parts[0]
			def["model"] = parts[1]
		}
		body["default"] = def
	}
	sendJSON(w, 200, body)
}

// liteQuotaBlock 给模型配置列表里的分组带上额度直连参数，App 直接调供应商接口。
func liteQuotaBlock(pid string) map[string]any {
	if pid != "opencode-go" {
		return nil
	}
	key := strings.TrimSpace(os.Getenv("OPENCODE_API_KEY"))
	if key == "" {
		for k, v := range loadConfig().APIKeys {
			if strings.EqualFold(strings.TrimSpace(k), "OPENCODE_API_KEY") {
				key = strings.TrimSpace(v)
				break
			}
		}
	}
	return map[string]any{"id": "opencode-go", "base": "https://opencode.ai", "apiKey": key, "configured": key != ""}
}

func (a *appServer) handleBridgeModels(w http.ResponseWriter) {
	code, raw, err := supervisor.serveRequest("GET", "/api/model", nil, 15*time.Second)
	if err != nil || code != 200 {
		okJSON(w, map[string]any{"models": []any{}})
		return
	}
	sendJSON(w, 200, map[string]any{"ok": true, "models": unwrapData(raw)})
}

// ---------- sessions / history ----------

func (a *appServer) handleSessions(w http.ResponseWriter, r *http.Request) {
	_ = supervisor.Ensure()
	code, raw, err := supervisor.serveRequest("GET", "/api/session", nil, 15*time.Second)
	if err != nil || code != 200 {
		okJSON(w, map[string]any{"sessions": []any{}, "compactThreshold": 10, "error": errText(err)})
		return
	}
	list := sliceVal(unwrapData(raw))
	limit := 50
	if q := r.URL.Query().Get("limit"); q != "" {
		if n, e := strconv.Atoi(q); e == nil && n > 0 {
			limit = n
		}
	}
	locks := loadLocks()
	allowed := loadAppSessions()
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		m, ok := item.(map[string]any)
		if !ok {
			continue
		}
		id := strVal(m, "id")
		if id == "" || !allowed[id] {
			continue
		}
		title := strVal(m, "title", "name")
		if title == "" {
			title = id
		}
		updated := int64(0)
		if tm := mapVal(m, "time"); tm != nil {
			updated = int64(numVal(tm["updated"]))
			if updated == 0 {
				updated = int64(numVal(tm["created"]))
			}
		}
		updatedAt := ""
		if updated > 0 {
			updatedAt = time.UnixMilli(updated).Format("2006-01-02T15:04:05")
		}
		var model any
		if mm := mapVal(m, "model"); mm != nil {
			model = map[string]any{
				"provider": strVal(mm, "providerID", "provider"),
				"model":    strVal(mm, "id", "model"),
				"variant":  strVal(mm, "variant"),
			}
		}
		out = append(out, map[string]any{
			"id": id, "name": title, "agent": strVal(m, "agent"),
			"updatedAt": updatedAt, "messageCount": int(numVal(m["messageCount"])),
			"sub": false, "locked": locks[id], "model": model,
		})
		if len(out) >= limit {
			break
		}
	}
	okJSON(w, map[string]any{"sessions": out, "compactThreshold": 10})
}

func numVal(v any) float64 {
	switch x := v.(type) {
	case float64:
		return x
	case int:
		return float64(x)
	case int64:
		return float64(x)
	case json.Number:
		f, _ := x.Float64()
		return f
	}
	return 0
}

func (a *appServer) handleSessionHistory(w http.ResponseWriter, r *http.Request) {
	sid := r.URL.Query().Get("id")
	if sid == "" {
		failJSON(w, 400, "bad-request", "缺少 id")
		return
	}
	_ = supervisor.Ensure()
	q := "/api/session/" + urlPathEscape(sid)
	code, raw, err := supervisor.serveRequest("GET", q, nil, 20*time.Second)
	sessionInfo := map[string]any{}
	if err == nil && code == 200 {
		if m, ok := unwrapData(raw).(map[string]any); ok {
			sessionInfo = m
		}
	}
	code, raw, err = supervisor.serveRequest("GET", q+"/message?limit=200", nil, 30*time.Second)
	if err != nil || (code != 200 && code != 204) {
		failJSON(w, 502, "bridge-unavailable", "读取会话失败")
		return
	}
	msgs := sliceVal(unwrapData(raw))
	// v2.2.6 的 /message 是新→旧返回，App 历史契约是旧→新（与 Mac opencode_bridge._messages_v1 一致）。
	for i, j := 0, len(msgs)-1; i < j; i, j = i+1, j-1 {
		msgs[i], msgs[j] = msgs[j], msgs[i]
	}
	lines := []map[string]any{}
	lastAssistantDone := true
	for _, item := range msgs {
		m, ok := item.(map[string]any)
		if !ok {
			continue
		}
		mid := strVal(m, "id")
		role := strings.ToLower(strVal(m, "type", "role"))
		if info := mapVal(m, "info"); info != nil {
			if rv := strVal(info, "role"); rv != "" {
				role = strings.ToLower(rv)
				if mid == "" {
					mid = strVal(info, "id")
				}
			}
			if role == "" {
				role = strings.ToLower(strVal(m, "type"))
			}
		}
		if role == "" {
			role = "assistant"
		}
		parts := sliceVal(m, "content")
		if parts == nil {
			parts = sliceVal(m, "parts")
		}
		var textBuf strings.Builder
		var thoughtBuf strings.Builder
		var toolBuf []string
		for _, p := range parts {
			pm, ok := p.(map[string]any)
			if !ok {
				continue
			}
			typ := strings.ToLower(strVal(pm, "type"))
			switch typ {
			case "text", "":
				if s := strVal(pm, "text"); s != "" {
					textBuf.WriteString(s)
				}
			case "reasoning", "thought":
				if s := strVal(pm, "text"); s != "" {
					if thoughtBuf.Len() > 0 {
						thoughtBuf.WriteString("\n\n")
					}
					thoughtBuf.WriteString(s)
				}
			case "tool":
				name := toolTitle(strVal(pm, "tool", "name"))
				st := mapVal(pm, "state")
				detail := toolDetail(mapVal(st, "input"), strVal(pm, "tool", "name"))
				mark := "完成"
				if strings.ToLower(strVal(st, "status")) == "error" {
					mark = "出错"
				}
				line := "⚙ " + name
				if detail != "" {
					line += "：" + detail
				}
				line += " · " + mark
				toolBuf = append(toolBuf, line)
			}
		}
		if role == "user" {
			// v2 user 消息正文在顶层 text 字段（不是 content 数组）；附件回填成简短标签。
			if textBuf.Len() == 0 {
				if t := strVal(m, "text"); t != "" {
					textBuf.WriteString(t)
				}
			}
			for _, f := range sliceVal(m, "files") {
				fm, _ := f.(map[string]any)
				if fm == nil {
					continue
				}
				name := strVal(fm, "name")
				if name == "" {
					name = "附件"
				}
				if textBuf.Len() > 0 {
					textBuf.WriteString("\n")
				}
				textBuf.WriteString("[附件 " + name + "]")
			}
		}
		if role == "assistant" {
			_, hasFinish := m["finish"]
			tm := mapVal(m, "time")
			completed := false
			if tm != nil {
				if v, ok := tm["completed"]; ok && numVal(v) > 0 {
					completed = true
				}
			}
			_, hasErr := m["error"]
			lastAssistantDone = hasFinish || completed || hasErr
		}
		if role == "assistant" && thoughtBuf.Len() > 0 {
			t := thoughtBuf.String()
			if len([]rune(t)) > 200 {
				t = string([]rune(t)[:200]) + "…"
			}
			lines = append(lines, map[string]any{"role": "thought", "text": t, "id": mid})
		}
		if len(toolBuf) > 0 {
			lines = append(lines, map[string]any{"role": "tool", "text": strings.Join(toolBuf, "\n"), "id": mid})
		}
		if role == "user" || role == "assistant" {
			if t := strings.TrimSpace(textBuf.String()); t != "" {
				lines = append(lines, map[string]any{"role": role, "text": t, "id": mid})
			}
		}
	}
	if strings.Contains(r.URL.RawQuery, "keepRunning=1") && !lastAssistantDone {
		// 正在跑的最后一轮：未完成的 assistant 正文靠事件流续写，历史别先摆半截
		for i := len(lines) - 1; i >= 0; i-- {
			if lines[i]["role"] == "assistant" {
				lines = append(lines[:i], lines[i+1:]...)
				break
			}
		}
	}
	title := strVal(sessionInfo, "title", "name")
	if title == "" {
		title = sid
	}
	var sessionModel any
	if mm := mapVal(sessionInfo, "model"); mm != nil {
		sessionModel = map[string]any{
			"provider": strVal(mm, "providerID", "provider"),
			"model":    strVal(mm, "id", "model"),
			"variant":  strVal(mm, "variant"),
		}
	}
	okJSON(w, map[string]any{
		"session": map[string]any{
			"id": sid, "name": title, "model": sessionModel,
			"messageCount": len(lines),
		},
		"messages":         lines,
		"totalMessages":    len(lines),
		"pendingQuestions": pendingQuestionsFor(sid),
		"olderMessages":    0,
		"hasMore":          false,
	})
}

// pendingQuestionsFor：該會話此刻掛著的待答提問。提問不在消息歷史裡，question.asked
// 又是一次性事件，端上打開會話靠這份才不用等快照校準。
func pendingQuestionsFor(sid string) []any {
	out := []any{}
	forms, ok := fetchPendingForms()
	if !ok {
		return out
	}
	for _, f := range forms {
		if strVal(f, "sessionID", "sessionId") == sid {
			out = append(out, f)
		}
	}
	return out
}

func urlPathEscape(s string) string {
	r := strings.NewReplacer("%", "%25", " ", "%20", "#", "%23", "?", "%3F", "&", "%26")
	return r.Replace(s)
}

// ---------- prompt / actions ----------

func (a *appServer) post(w http.ResponseWriter, r *http.Request, path string) {
	switch path {
	case "/api/v1/bridge/prompt":
		a.handlePrompt(w, r)
		return
	case "/api/v1/bridge/abort":
		body := parseJSONBody(r)
		sid := strVal(body, "sessionId", "id")
		if sid == "" {
			failJSON(w, 400, "bad-request", "缺少 sessionId")
			return
		}
		code, raw, err := supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/interrupt", []byte("{}"), 5*time.Second)
		if err != nil || code >= 400 {
			failJSON(w, 502, "abort-failed", fmt.Sprintf("打断失败: %d %s", code, string(raw)))
			return
		}
		okJSON(w, map[string]any{"sessionId": sid, "aborted": true})
		return
	case "/api/v1/bridge/session/delete":
		body := parseJSONBody(r)
		sid := strVal(body, "id")
		if sid == "" {
			failJSON(w, 400, "bad-request", "缺少 id")
			return
		}
		code, _, err := supervisor.serveRequest("DELETE", "/api/session/"+urlPathEscape(sid), nil, 15*time.Second)
		if err != nil || code >= 400 {
			failJSON(w, 502, "delete-failed", "删除会话失败")
			return
		}
		locks := loadLocks()
		delete(locks, sid)
		saveLocks(locks)
		okJSON(w, map[string]any{"id": sid, "deleted": true})
		return
	case "/api/v1/bridge/session/lock":
		body := parseJSONBody(r)
		sid := strVal(body, "id")
		locked, _ := body["locked"].(bool)
		if sid == "" {
			failJSON(w, 400, "bad-request", "缺少 id")
			return
		}
		locks := loadLocks()
		locks[sid] = locked
		saveLocks(locks)
		okJSON(w, map[string]any{"id": sid, "locked": locked})
		return
	case "/api/v1/bridge/session/fork":
		body := parseJSONBody(r)
		sid := strVal(body, "id")
		if sid == "" {
			failJSON(w, 400, "bad-request", "缺少 id")
			return
		}
		code, raw, err := supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/fork", []byte("{}"), 20*time.Second)
		if err != nil || code >= 400 {
			failJSON(w, 502, "fork-failed", "会话分叉失败")
			return
		}
		m, _ := unwrapData(raw).(map[string]any)
		okJSON(w, map[string]any{"sessionID": strVal(m, "id"), "title": strVal(m, "title")})
		return
	case "/api/v1/bridge/compact":
		body := parseJSONBody(r)
		sid := strVal(body, "id", "sessionId")
		if sid == "" {
			failJSON(w, 400, "bad-request", "缺少 id")
			return
		}
		_, _, _ = supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/compact", []byte("{}"), 5*time.Second)
		okJSON(w, map[string]any{"sessionID": sid, "requested": true})
		return
	case "/api/v1/bridge/revert":
		body := parseJSONBody(r)
		sid := strVal(body, "sessionId", "id")
		mid := strVal(body, "messageId", "messageID")
		if sid == "" || mid == "" {
			failJSON(w, 400, "bad-request", "缺少 sessionId/messageId")
			return
		}
		payload, _ := json.Marshal(map[string]any{"messageID": mid})
		code, _, err := supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/revert", payload, 10*time.Second)
		if err != nil || code >= 400 {
			failJSON(w, 502, "revert-failed", "撤回失败")
			return
		}
		okJSON(w, map[string]any{"sessionId": sid, "reverted": true})
		return
	case "/api/v1/bridge/inbox/remove":
		okJSON(w, map[string]any{"removed": true})
		return
	case "/api/v1/bridge/question/reply":
		body := parseJSONBody(r)
		rid := strVal(body, "requestID", "requestId")
		if rid == "" {
			failJSON(w, 400, "bad-request", "缺少 requestID")
			return
		}
		// v2 的提问是表单：按 fieldKey 交卷（多选交数组、单选交字符串），
		// 端上给的还是按题序的 answers，这里查登记翻译过去。
		entry := resolveForm(rid)
		if entry == nil || entry.sid == "" {
			failJSON(w, 502, "question-failed", "提问 "+rid+" 不在表单登记里（可能已过期，重试本轮）")
			return
		}
		payload, _ := json.Marshal(map[string]any{"answer": formAnswerPayload(entry, body["answers"])})
		code, raw, err := supervisor.serveRequest("POST",
			"/api/session/"+urlPathEscape(entry.sid)+"/form/"+urlPathEscape(rid)+"/reply", payload, 8*time.Second)
		if err != nil || code >= 400 {
			failJSON(w, 502, "question-failed", fmt.Sprintf("回答失败: %s", string(raw)))
			return
		}
		dropForm(rid)
		okJSON(w, map[string]any{"requestID": rid, "replied": true})
		return
	case "/api/v1/bridge/question/reject":
		body := parseJSONBody(r)
		rid := strVal(body, "requestID", "requestId")
		if rid == "" {
			failJSON(w, 400, "bad-request", "缺少 requestID")
			return
		}
		entry := resolveForm(rid)
		if entry == nil || entry.sid == "" {
			failJSON(w, 502, "question-failed", "提问 "+rid+" 不在表单登记里（可能已过期，重试本轮）")
			return
		}
		// v2 的拒绝是撤回表单：DELETE /session/{sid}/form/{rid}
		code, raw, err := supervisor.serveRequest("DELETE",
			"/api/session/"+urlPathEscape(entry.sid)+"/form/"+urlPathEscape(rid), nil, 8*time.Second)
		if err != nil || code >= 400 {
			failJSON(w, 502, "question-failed", fmt.Sprintf("拒绝失败: %s", string(raw)))
			return
		}
		dropForm(rid)
		okJSON(w, map[string]any{"requestID": rid, "rejected": true})
		return
	case "/api/v1/bridge/permission/reply":
		body := parseJSONBody(r)
		sid := strVal(body, "sessionId")
		pid := strVal(body, "permissionId", "permissionID", "requestID")
		response := strings.ToLower(strVal(body, "response"))
		if response == "" {
			response = "once"
		}
		if sid == "" || pid == "" {
			failJSON(w, 400, "bad-request", "缺少 sessionId/permissionId")
			return
		}
		payload, _ := json.Marshal(map[string]any{"decision": response})
		_, _, _ = supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/permission/"+urlPathEscape(pid)+"/reply", payload, 5*time.Second)
		okJSON(w, map[string]any{"sessionID": sid, "permissionID": pid, "replied": true})
		return
	case "/api/v1/bridge/model":
		body := parseJSONBody(r)
		p := strVal(body, "provider")
		m := strVal(body, "model")
		v := strVal(body, "variant")
		if p != "" && m != "" {
			writeModelSelection(p, m, v)
		}
		okJSON(w, map[string]any{"selection": readModelSelection()})
		return
	case "/api/v1/settings":
		okJSON(w, map[string]any{"autoRelaunch": true})
		return
	case "/api/v1/update/check":
		info, err := fetchLatestRelease(true)
		sendJSON(w, 200, updateInfoMap(info, err))
		return
	case "/api/v1/update/apply":
		info, err := fetchLatestRelease(true)
		if err != nil {
			failJSON(w, 502, "update-check-failed", err.Error())
			return
		}
		if compareVersions(appVersion, info.VersionName) >= 0 {
			okJSON(w, map[string]any{"currentVersion": appVersion, "latestVersion": info.VersionName,
				"updateAvailable": false, "started": false, "message": "已是最新版本 " + appVersion})
			return
		}
		// 下载校验放到后台，先把回包发出去；当前进程随后会被新安装器替换重启
		go func() {
			if err := downloadAndInstallUpdate(info); err != nil {
				logf("更新失败: %v", err)
			}
		}()
		okJSON(w, map[string]any{"currentVersion": appVersion, "latestVersion": info.VersionName,
			"updateAvailable": true, "started": true, "message": "正在下载更新 " + info.VersionName})
		return
	case "/api/v1/opencode/use":
		body := parseJSONBody(r)
		ver := strVal(body, "version")
		if err := useOpencodeVersion(ver); err != nil {
			failJSON(w, 400, "bad-request", err.Error())
			return
		}
		_ = supervisor.Restart()
		okJSON(w, map[string]any{"active": ver})
		return
	case "/api/v1/opencode/rollback":
		if err := rollbackOpencodeVersion(); err != nil {
			failJSON(w, 400, "bad-request", err.Error())
			return
		}
		_ = supervisor.Restart()
		okJSON(w, map[string]any{"state": readVersionState()})
		return
	case "/api/v1/units/restart":
		_ = supervisor.Restart()
		okJSON(w, map[string]any{"restarted": true})
		return
	}
	if strings.HasPrefix(path, "/api/v1/units/") && strings.HasSuffix(path, "/actions/restart") {
		_ = supervisor.Restart()
		okJSON(w, map[string]any{"ok": true})
		return
	}
	failJSON(w, 404, "not-found", "没有这个接口: "+path)
}

func (a *appServer) handlePrompt(w http.ResponseWriter, r *http.Request) {
	body := parseJSONBody(r)
	text := strVal(body, "text")
	if strings.TrimSpace(text) == "" {
		failJSON(w, 400, "bad-request", "text 不能为空")
		return
	}
	if err := supervisor.Ensure(); err != nil {
		failJSON(w, 502, "opencode-unavailable", err.Error())
		return
	}
	sid := strVal(body, "sessionId")
	fresh := false
	if sid == "" {
		code, raw, err := supervisor.serveRequest("POST", "/api/session", []byte("{}"), 30*time.Second)
		if err != nil || code >= 400 {
			failJSON(w, 502, "create-session-failed", fmt.Sprintf("创建会话失败: %v %d %s", err, code, string(raw)))
			return
		}
		if m, ok := unwrapData(raw).(map[string]any); ok {
			sid = strVal(m, "id")
		}
		if sid == "" {
			failJSON(w, 502, "create-session-failed", "创建会话未返回 id")
			return
		}
		fresh = true
	} else {
		code, _, err := supervisor.serveRequest("GET", "/api/session/"+urlPathEscape(sid), nil, 15*time.Second)
		if err == nil && code == 404 {
			failJSON(w, 404, "session-not-found", "会话不存在: "+sid)
			return
		}
		// 尾部悬空自愈：serve 一步完成时会预创建下一步占位，轮次到此结束或异常中断时
		// 占位留在尾部且永不落 finished，serve 由此把会话当仍在跑——prompt 受理后静默不执行，
		// 消息入库、无输出、无报错。事件中枢确认它没在忙就先打断清掉尾巴再发。
		if tailDangling(sid) && !eventHub.isBusy(sid) {
			logf("会话 %s 尾部悬空，先打断再发送", sid)
			_, _, _ = supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/interrupt", []byte("{}"), 5*time.Second)
		}
	}
	markAppSession(sid)
	provider := strVal(body, "provider")
	model := strVal(body, "model")
	variant := strVal(body, "variant")
	_, hasVariant := body["variant"]
	if provider != "" && model != "" {
		// 没带档位但存档里是同一个模型：沿用已存档位，别每一发都掉回引擎默认。
		if !hasVariant || variant == "" {
			if sp, sm, sv, ok := readSelection(); ok && sp == provider && sm == model && sv != "" {
				variant = sv
			}
		}
		modelRef := map[string]any{"providerID": provider, "id": model}
		if variant != "" {
			modelRef["variant"] = variant
		}
		payload, _ := json.Marshal(map[string]any{"model": modelRef})
		code, raw, err := supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/model", payload, 30*time.Second)
		if err != nil || code >= 400 {
			// 设模型失败显式报错，绝不降级成"悄悄用旧模型跑"。
			failJSON(w, 502, "model-failed", fmt.Sprintf("设置会话模型失败: %v %d %s", err, code, string(raw)))
			return
		}
	} else if fresh {
		// 新会话没指定模型才落到"用户当前选择"；已有会话的模型是会话自己的，不去覆盖。
		if sp, sm, sv, ok := readSelection(); ok {
			modelRef := map[string]any{"providerID": sp, "id": sm}
			if sv != "" {
				modelRef["variant"] = sv
			}
			payload, _ := json.Marshal(map[string]any{"model": modelRef})
			_, _, _ = supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/model", payload, 30*time.Second)
		}
	}
	if agent := strVal(body, "agent"); agent != "" {
		payload, _ := json.Marshal(map[string]any{"agent": agent})
		_, _, _ = supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/agent", payload, 15*time.Second)
	}
	payload := map[string]any{"text": text}
	if files := sliceVal(body, "files"); len(files) > 0 {
		payload["files"] = files
	}
	if delivery := strVal(body, "delivery"); delivery != "" {
		payload["delivery"] = delivery
	}
	rawReq, _ := json.Marshal(payload)
	code, raw, err := supervisor.serveRequest("POST", "/api/session/"+urlPathEscape(sid)+"/prompt", rawReq, 30*time.Second)
	if err != nil || code >= 400 {
		failJSON(w, 502, "prompt-failed", fmt.Sprintf("发送失败: %v %d %s", err, code, string(raw)))
		return
	}
	mid := ""
	if m, ok := unwrapData(raw).(map[string]any); ok {
		mid = strVal(m, "id")
	}
	okJSON(w, map[string]any{"sessionId": sid, "messageId": mid})
}

// ---------- event streams ----------

func (a *appServer) handleChatEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		failJSON(w, 500, "stream-unsupported", "")
		return
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.Header().Set("X-Accel-Buffering", "no")
	var since int64
	if s := r.URL.Query().Get("since"); s != "" {
		since, _ = strconv.ParseInt(s, 10, 64)
	}
	id, ch, replay, resync := eventHub.subscribe(since)
	defer eventHub.unsubscribe(id)
	w.WriteHeader(200)
	// 立刻回一字节：建会话、切会话可能要几秒，别让端上连接干等被网络层掐掉。
	_, _ = fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()
	emit := func(ev map[string]any) {
		raw, _ := json.Marshal(ev)
		_, _ = fmt.Fprintf(w, "event: chat\ndata: %s\n\n", raw)
		flusher.Flush()
	}
	if resync != "" {
		emit(resyncEvent(resync))
	}
	for _, ev := range replay {
		emit(ev)
	}
	heartbeat := time.NewTicker(15 * time.Second)
	defer heartbeat.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case ev := <-ch:
			emit(ev)
		case <-heartbeat.C:
			_, _ = fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}

func (a *appServer) handleRawEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		failJSON(w, 500, "stream-unsupported", "")
		return
	}
	req, err := http.NewRequest("GET", fmt.Sprintf("http://127.0.0.1:%d/api/event", servePort()), nil)
	if err != nil {
		failJSON(w, 502, "bridge-unavailable", err.Error())
		return
	}
	req.SetBasicAuth("opencode", servePassword())
	resp, err := (&http.Client{}).Do(req)
	if err != nil {
		failJSON(w, 502, "bridge-unavailable", "连不上 OpenCode: "+err.Error())
		return
	}
	defer resp.Body.Close()
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.WriteHeader(200)
	flusher.Flush()
	sc := bufio.NewScanner(resp.Body)
	sc.Buffer(make([]byte, 0, 64*1024), 4*1024*1024)
	for sc.Scan() {
		line := sc.Text()
		// 与 Mac 桥同口径：v2 事件名/载荷键（session.execution.* / properties→data）
		// 先归一回旧契约再给端上，否则端上按旧形状解析，一条都认不出来。
		if strings.HasPrefix(line, "data:") {
			data := strings.TrimSpace(strings.TrimPrefix(line, "data:"))
			var raw map[string]any
			if data != "" && data != "[DONE]" && json.Unmarshal([]byte(data), &raw) == nil {
				for _, ev := range translateV2Event(raw) {
					out, _ := json.Marshal(ev)
					// 一行可能译出多条（终态 error+idle）：各自补空行成独立事件块，
					// 否则端上按 SSE 规范把连续 data 行拼成一个事件，JSON 直接坏掉。
					_, _ = fmt.Fprintf(w, "data: %s\n\n", out)
				}
				flusher.Flush()
			} else {
				_, _ = fmt.Fprintf(w, "%s\n", line)
				flusher.Flush()
			}
		} else {
			_, _ = fmt.Fprintf(w, "%s\n", line)
			flusher.Flush()
		}
		select {
		case <-r.Context().Done():
			return
		default:
		}
	}
}

// ---------- misc ----------

func (a *appServer) handleLogs(w http.ResponseWriter, r *http.Request) {
	path := filepath.Join(appPaths().LogsDir, "guard.log")
	raw, _ := os.ReadFile(path)
	lines := strings.Split(strings.TrimRight(string(raw), "\n"), "\n")
	if len(lines) > 200 {
		lines = lines[len(lines)-200:]
	}
	if len(lines) == 1 && lines[0] == "" {
		lines = []string{}
	}
	okJSON(w, map[string]any{"lines": lines, "total": len(lines)})
}

func (a *appServer) handleMemoryProxy(w http.ResponseWriter, r *http.Request) {
	path := "/api/v1/memory"
	if r.URL.RawQuery != "" {
		path += "?" + r.URL.RawQuery
	}
	code, raw, err := macRequest("GET", path, nil)
	if err != nil {
		failJSON(w, 502, "memroy-unavailable", "连不上 Mac 隧道: "+err.Error())
		return
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_, _ = w.Write(raw)
}

// ---------- model selection ----------

func modelSelectionFile() string {
	return filepath.Join(appPaths().StateDir, "model-selection.json")
}

func readModelSelection() any {
	raw, err := os.ReadFile(modelSelectionFile())
	if err != nil {
		return nil
	}
	var v any
	_ = json.Unmarshal(raw, &v)
	return v
}

func readSelection() (provider, model, variant string, ok bool) {
	m, isMap := readModelSelection().(map[string]any)
	if !isMap {
		return "", "", "", false
	}
	provider = strVal(m, "provider")
	model = strVal(m, "model")
	variant = strVal(m, "variant")
	return provider, model, variant, provider != "" && model != ""
}

// tailDangling：会话尾是否挂着悬空 assistant 占位（无 finish、tokens 全 0、无 completed）。
// 这种会话 serve 当仍在跑，后续 prompt 受理后静默不执行——消息入库、无输出、无报错。
func tailDangling(sid string) bool {
	code, raw, err := supervisor.serveRequest("GET", "/api/session/"+urlPathEscape(sid)+"/message?limit=20", nil, 20*time.Second)
	if err != nil || (code != 200 && code != 204) {
		return false // 历史拿不到就不臆断，正常发送
	}
	msgs := sliceVal(unwrapData(raw))
	if len(msgs) == 0 {
		return false
	}
	// v2 的 /message 是新→旧返回，第一条最新。
	m, _ := msgs[0].(map[string]any)
	if m == nil {
		return false
	}
	if info := mapVal(m, "info"); info != nil {
		m = info
	}
	if strings.ToLower(strVal(m, "type", "role")) != "assistant" {
		return false
	}
	if v, ok := m["finish"]; ok && v != nil {
		return false
	}
	if tok := mapVal(m, "tokens"); tok != nil {
		for _, k := range []string{"input", "output", "reasoning"} {
			if numVal(tok[k]) > 0 {
				return false
			}
		}
	}
	if tm := mapVal(m, "time"); tm != nil {
		if v, ok := tm["completed"]; ok && numVal(v) > 0 {
			return false
		}
	}
	return true
}

func writeModelSelection(provider, model, variant string) {
	doc := map[string]any{"provider": provider, "model": model}
	if variant != "" {
		doc["variant"] = variant
	}
	_ = writeJSONFile(modelSelectionFile(), doc)
	// 同步写回 OpenCode 配置顶层 model，让新会话默认跟随
	// 仅当 provider/model 为 opencode-go/opencode 等 engine 内建引用时，格式 provider/model
	// 已是 fallback；用户可按需在 opencode.json 自己改。
}

func printUsage() {
	fmt.Fprintln(os.Stderr, `FangcunGuard - Windows 后台守护 EXE
用法:
  FangcunGuard.exe                     直接双击运行（非安装目录时自动安装）
  FangcunGuard.exe install             安装到 ProgramDir 并注册计划任务/快捷方式
  FangcunGuard.exe uninstall [--keep-data] 卸载程序、计划任务、快捷方式与数据
  FangcunGuard.exe update              检查并安装新版本
  FangcunGuard.exe run                 计划任务运行守护本体（系统托盘图标）
  FangcunGuard.exe mcp-memory          MCP stdio 记忆工具（OpenCode 调用）
  FangcunGuard.exe version             打印版本
  FangcunGuard.exe opencode versions   列出 OpenCode 版本
  FangcunGuard.exe opencode use VER    切换 OpenCode 版本
  FangcunGuard.exe opencode rollback   回滚 OpenCode 上一版`)
}

var _ = bytes.MinRead
var _ = io.Discard
