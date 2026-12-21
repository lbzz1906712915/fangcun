package bridge

import (
	"bufio"
	"bytes"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type EnvResolver interface {
	Resolve(id string) (binPath, version string, ok bool)
}

type ModelSelection struct {
	Provider string `json:"provider"`
	Model    string `json:"model"`
	Variant  string `json:"variant,omitempty"`
}

type Service struct {
	paths    kernel.Paths
	log      *kernel.Logger
	port     int
	password string
	ensure   func() error
	mu       sync.RWMutex
	sel      ModelSelection
	locks    map[string]bool
	client   *http.Client
	proxyMu  sync.Mutex
	tokenHub *tokenHubProxy
	chatOnce sync.Once
	chatHub  *ChatHub
}

func OpencodeConfigDir(paths kernel.Paths) string {
	return filepath.Join(paths.DataDir, "xdg", "config")
}

func mcpHubCommand() []string {
	exe := kernel.DefaultPaths().Executable
	if exe == "" {
		exe = "fangcun-backend"
	}
	return []string{exe, "mcp"}
}

func PrepareOpenCode(paths kernel.Paths) (string, error) {
	for _, d := range []string{
		filepath.Join(paths.DataDir, "xdg", "config", "opencode"),
		filepath.Join(paths.DataDir, "xdg", "data"),
		filepath.Join(paths.DataDir, "xdg", "state"),
		filepath.Join(paths.DataDir, "xdg", "cache"),
		filepath.Join(paths.DataDir, "workspace"),
	} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			return "", err
		}
	}
	pw := readOrCreate(paths.StateDir, "serve-password", 32)
	cfgPath := filepath.Join(OpencodeConfigDir(paths), "opencode", "opencode.json")
	// 配置由方寸统一维护：默认模型与手机端模型库的两家自定义供应商。
	doc := map[string]any{
		"$schema":            "https://opencode.ai/config.json",
		"model":              "opencode-go/deepseek-v4.1-flash",
		"disabled_providers": []string{"commandcode"},
		"compaction":         map[string]any{"auto": true, "keep": map[string]any{"tokens": 30000}, "buffer": "20%"},
		"agents": map[string]any{
			"compaction": map[string]any{"model": "opencode-go/deepseek-v4.1-flash"},
			"title":      map[string]any{"model": "opencode-go/deepseek-v4.1-flash"},
			"summary":    map[string]any{"model": "opencode-go/deepseek-v4.1-flash"},
		},
		"mcp": map[string]any{
			"servers": map[string]any{
				"guard-hub": map[string]any{
					"type":    "local",
					"command": mcpHubCommand(),
					"timeout": map[string]any{"startup": 45000},
				},
			},
		},
		"provider": map[string]any{
			"cmd": map[string]any{
				"npm": "@ai-sdk/openai-compatible", "name": "Command Code",
				"options": map[string]any{
					"baseURL": "https://api.commandcode.ai/provider/v1",
					"apiKey":  "{env:COMMAND_CODE_API_KEY}",
				},
				"models": map[string]any{
					"deepseek/deepseek-v4.1-flash": map[string]any{"name": "DeepSeek V4.1 Flash"},
				},
			},
			"tokenhub": map[string]any{
				"npm": "@ai-sdk/openai-compatible", "name": "TokenHub",
				"options": map[string]any{
					"baseURL": "http://127.0.0.1:8896/v1",
					"apiKey":  "{env:TOKENHUB_API_KEY}",
				},
				"models": map[string]any{
					"MiniMax-M4": map[string]any{"name": "MiniMax M4"},
				},
			},
		},
	}
	raw, _ := json.MarshalIndent(doc, "", "  ")
	if err := os.WriteFile(cfgPath, append(raw, '\n'), 0o644); err != nil {
		return "", err
	}
	return pw, nil
}

func OpenCodeEnv(paths kernel.Paths, password string) map[string]string {
	env := map[string]string{
		"XDG_CONFIG_HOME":          OpencodeConfigDir(paths),
		"XDG_DATA_HOME":            filepath.Join(paths.DataDir, "xdg", "data"),
		"XDG_STATE_HOME":           filepath.Join(paths.DataDir, "xdg", "state"),
		"XDG_CACHE_HOME":           filepath.Join(paths.DataDir, "xdg", "cache"),
		"OPENCODE_SERVER_PASSWORD": password,
	}
	for k, v := range vaultProviderEnv() {
		if _, exists := os.LookupEnv(k); !exists {
			env[k] = v
		}
	}
	return env
}

func readOrCreate(dir, name string, n int) string {
	target := filepath.Join(dir, name)
	if raw, err := os.ReadFile(target); err == nil {
		if v := strings.TrimSpace(string(raw)); v != "" {
			return v
		}
	}
	b := make([]byte, n)
	_, _ = rand.Read(b)
	v := hex.EncodeToString(b)
	_ = os.WriteFile(target, []byte(v), 0o600)
	return v
}

func New(paths kernel.Paths, port int, password string, log *kernel.Logger) *Service {
	s := &Service{paths: paths, log: log, port: port, password: password,
		locks: map[string]bool{}, client: &http.Client{}}
	s.chatHub = newChatHub(s)
	_ = kernel.ReadJSON(filepath.Join(paths.StateDir, "model-selection.json"), &s.sel)
	_ = kernel.ReadJSON(filepath.Join(paths.StateDir, "session-locks.json"), &s.locks)
	return s
}

func (s *Service) SetEnsurer(fn func() error) { s.ensure = fn }

func (s *Service) ID() string   { return "bridge" }
func (s *Service) Name() string { return "Bridge 聊天桥" }
func (s *Service) Port() int    { return 0 }

func (s *Service) Start() error {
	s.proxyMu.Lock()
	if s.tokenHub == nil {
		if p, err := startTokenHubProxy(s.log); err == nil {
			s.tokenHub = p
		} else {
			s.log.Printf("TokenHub 转发口未启动: %v", err)
		}
	}
	s.proxyMu.Unlock()
	s.chatOnce.Do(func() { go s.chatHub.run() })
	if s.ensure == nil {
		return nil
	}
	return s.ensure()
}
func (s *Service) Stop() error {
	s.proxyMu.Lock()
	p := s.tokenHub
	s.tokenHub = nil
	s.proxyMu.Unlock()
	if p != nil {
		p.Close()
	}
	return nil
}

func (s *Service) Status() units.Status {
	code, _, err := s.call(http.MethodGet, "/api/session", nil, 2*time.Second)
	healthy := err == nil && code >= 200 && code < 300
	st := units.Status{Healthy: healthy, State: "running", Detail: "已连接 OpenCode"}
	if !healthy {
		st.State = "degraded"
		st.Detail = "OpenCode 未就绪"
		if err != nil {
			st.LastError = err.Error()
		}
	}
	return st
}

func (s *Service) call(method, path string, body []byte, timeout time.Duration) (int, []byte, error) {
	if !strings.HasPrefix(path, "/api/") && path != "/api" {
		path = "/api" + path
	}
	u := fmt.Sprintf("http://127.0.0.1:%d%s", s.port, path)
	var rd io.Reader
	if body != nil {
		rd = bytes.NewReader(body)
	}
	req, err := http.NewRequest(method, u, rd)
	if err != nil {
		return 0, nil, err
	}
	req.SetBasicAuth("opencode", s.password)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	c := s.client
	if timeout > 0 {
		c = &http.Client{Timeout: timeout}
	}
	resp, err := c.Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, raw, nil
}

func (s *Service) ensureReady() error {
	if s.ensure != nil {
		if err := s.ensure(); err != nil {
			return err
		}
	}
	deadline := time.Now().Add(15 * time.Second)
	for {
		code, _, err := s.call(http.MethodGet, "/api/session", nil, 2*time.Second)
		if err == nil && code >= 200 && code < 300 {
			return nil
		}
		if time.Now().After(deadline) {
			return errors.New("OpenCode 引擎 15 秒内未就绪")
		}
		time.Sleep(300 * time.Millisecond)
	}
}

func unwrapData(raw []byte) any {
	var doc any
	if json.Unmarshal(raw, &doc) != nil {
		return nil
	}
	if m, ok := doc.(map[string]any); ok {
		if d, ok := m["data"]; ok {
			return d
		}
	}
	return doc
}

func strVal(v any, keys ...string) string {
	m, ok := v.(map[string]any)
	if !ok {
		return ""
	}
	for _, k := range keys {
		if s, ok := m[k].(string); ok && s != "" {
			return s
		}
	}
	return ""
}

func mapVal(v any, keys ...string) map[string]any {
	m, ok := v.(map[string]any)
	if !ok {
		return nil
	}
	for _, k := range keys {
		if mm, ok := m[k].(map[string]any); ok {
			return mm
		}
	}
	return nil
}

func sliceVal(v any, keys ...string) []any {
	if arr, ok := v.([]any); ok {
		return arr
	}
	if m, ok := v.(map[string]any); ok {
		for _, k := range keys {
			if arr, ok := m[k].([]any); ok {
				return arr
			}
		}
	}
	return nil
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

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/models", "可用模型清单", s.handleModels)
	g.POST("/api/v1/models/toggle", "开关模型（只改守护库），不改变会话当前模型", s.handleModelsToggle)
	g.POST("/api/v1/models/upsert", "新增或改写模型（只写守护库）", s.handleModelsUpsert)
	g.POST("/api/v1/models/remove", "从模型库删除模型", s.handleModelsRemove)
	g.GET("/api/v1/repair/models", "模型运行时体检（缺文件/版本不符/加载失败）", s.handleRepairModels)
	g.POST("/api/v1/repair/run", "按体检结果修复模型运行时", s.handleRepairRun)
	g.GET("/api/v1/providers/credentials", "额度页密钥仓库（兼容旧接口）", s.handleCredentials)
	g.GET("/api/v1/bridge/models", "OpenCode 原始模型清单", s.handleBridgeModels)
	g.GET("/api/v1/bridge/model", "读取当前模型选择", s.handleModelGet)
	g.POST("/api/v1/bridge/model", "保存当前模型选择", s.handleModelPost)
	g.GET("/api/v1/bridge/sessions", "会话列表", s.handleSessions)
	g.GET("/api/v1/bridge/session", "会话消息历史", s.handleSessionHistory)
	g.POST("/api/v1/bridge/prompt", "发送聊天消息", s.handlePrompt)
	g.POST("/api/v1/bridge/abort", "打断当前轮次", s.handleAbort)
	g.POST("/api/v1/bridge/session/delete", "删除会话", s.handleSessionDelete)
	g.POST("/api/v1/bridge/session/lock", "设置会话锁定", s.handleSessionLock)
	g.POST("/api/v1/bridge/session/fork", "分叉会话", s.handleSessionFork)
	g.POST("/api/v1/bridge/compact", "压缩会话", s.handleCompact)
	g.POST("/api/v1/bridge/revert", "撤回消息", s.handleRevert)
	g.GET("/api/v1/bridge/inbox", "收件箱", s.handleInbox)
	g.POST("/api/v1/bridge/inbox/remove", "撤销排队消息", s.handleInboxRemove)
	g.POST("/api/v1/bridge/question/reply", "回答模型提问", s.handleQuestionReply)
	g.POST("/api/v1/bridge/question/reject", "拒绝模型提问", s.handleQuestionReject)
	g.POST("/api/v1/bridge/permission/reply", "应答权限确认", s.handlePermissionReply)
	g.GET("/api/v1/bridge/events", "OpenCode 原始事件流", s.handleRawEvents)
	g.GET("/api/v1/chat/events", "聊天事件流", s.handleChatEvents)
	g.GET("/api/v1/chat/snapshot", "聊天状态快照", s.handleChatSnapshot)
	g.GET("/api/v1/opencode/versions", "OpenCode 版本", s.handleVersions)
}

func (s *Service) handleVersions(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{"active": "", "previous": "", "versions": []string{}})
}

func (s *Service) handleModels(w http.ResponseWriter, _ *http.Request) {
	s.handleCuratedModels(w, nil)
}

func (s *Service) handleCredentials(w http.ResponseWriter, _ *http.Request) {
	providers := map[string]any{}
	for _, id := range []string{"deepseek", "opencode-go", "cmd", "tokenhub"} {
		if q := quotaBlock(id); q != nil {
			providers[id] = q
		}
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "providers": providers})
}

func (s *Service) handleBridgeModels(w http.ResponseWriter, _ *http.Request) {
	_ = s.ensureReady()
	code, raw, err := s.call(http.MethodGet, "/api/model", nil, 15*time.Second)
	if err != nil || code != 200 {
		gateway.OK(w, map[string]any{"models": []any{}})
		return
	}
	gateway.OK(w, map[string]any{"models": unwrapData(raw)})
}

func (s *Service) handleModelGet(w http.ResponseWriter, _ *http.Request) {
	s.mu.RLock()
	sel := s.sel
	s.mu.RUnlock()
	gateway.OK(w, map[string]any{"selection": sel})
}

func (s *Service) handleModelPost(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Provider string  `json:"provider"`
		Model    string  `json:"model"`
		Variant  *string `json:"variant"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if body.Provider == "" || body.Model == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "provider/model 不能为空")
		return
	}
	s.mu.Lock()
	sel := ModelSelection{Provider: body.Provider, Model: body.Model}
	if body.Variant != nil {
		sel.Variant = *body.Variant
	} else if s.sel.Provider == body.Provider && s.sel.Model == body.Model {
		sel.Variant = s.sel.Variant
	}
	s.sel = sel
	s.mu.Unlock()
	_ = kernel.WriteJSONAtomic(filepath.Join(s.paths.StateDir, "model-selection.json"), sel, 0o600)
	gateway.OK(w, map[string]any{"selection": sel})
}

func (s *Service) handleSessions(w http.ResponseWriter, r *http.Request) {
	_ = s.ensureReady()
	code, raw, err := s.call(http.MethodGet, "/api/session", nil, 15*time.Second)
	if err != nil || code != 200 {
		gateway.OK(w, map[string]any{"sessions": []any{}, "compactThreshold": 10, "error": "OpenCode 未就绪"})
		return
	}
	list := sliceVal(unwrapData(raw))
	limit := 50
	if q := r.URL.Query().Get("limit"); q != "" {
		if n, e := strconv.Atoi(q); e == nil && n > 0 {
			limit = n
		}
	}
	s.mu.RLock()
	locks := map[string]bool{}
	for k, v := range s.locks {
		locks[k] = v
	}
	s.mu.RUnlock()
	out := make([]map[string]any, 0, len(list))
	for _, item := range list {
		m, ok := item.(map[string]any)
		if !ok {
			continue
		}
		id := strVal(m, "id")
		if id == "" {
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
			"id": id, "name": title, "agent": strVal(m, "agent"), "updatedAt": updatedAt,
			"messageCount": int(numVal(m["messageCount"])), "sub": false,
			"locked": locks[id], "model": model,
		})
		if len(out) >= limit {
			break
		}
	}
	gateway.OK(w, map[string]any{"sessions": out, "compactThreshold": 10})
}

func (s *Service) handleSessionHistory(w http.ResponseWriter, r *http.Request) {
	sid := r.URL.Query().Get("id")
	if sid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 id")
		return
	}
	_ = s.ensureReady()
	q := "/api/session/" + url.PathEscape(sid)
	code, raw, err := s.call(http.MethodGet, q, nil, 20*time.Second)
	sessionInfo := map[string]any{}
	if err == nil && code == 200 {
		if m, ok := unwrapData(raw).(map[string]any); ok {
			sessionInfo = m
		}
	}
	code, raw, err = s.call(http.MethodGet, q+"/message?limit=200", nil, 30*time.Second)
	if err != nil || (code != 200 && code != 204) {
		gateway.Fail(w, http.StatusBadGateway, "bridge-unavailable", "读取会话失败")
		return
	}
	msgs := sliceVal(unwrapData(raw))
	for i, j := 0, len(msgs)-1; i < j; i, j = i+1, j-1 {
		msgs[i], msgs[j] = msgs[j], msgs[i]
	}
	lines := []map[string]any{}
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
			}
			if mid == "" {
				mid = strVal(info, "id")
			}
		}
		if role == "" {
			role = "assistant"
		}
		parts := sliceVal(m, "content")
		if parts == nil {
			parts = sliceVal(m, "parts")
		}
		var textBuf, thoughtBuf, toolBuf strings.Builder
		for _, p := range parts {
			pm, _ := p.(map[string]any)
			if pm == nil {
				continue
			}
			switch strings.ToLower(strVal(pm, "type")) {
			case "text", "":
				textBuf.WriteString(strVal(pm, "text"))
			case "reasoning", "thought":
				if s := strVal(pm, "text"); s != "" {
					if thoughtBuf.Len() > 0 {
						thoughtBuf.WriteString("\n\n")
					}
					thoughtBuf.WriteString(s)
				}
			case "tool":
				name := strVal(pm, "tool", "name")
				if toolBuf.Len() > 0 {
					toolBuf.WriteString("\n")
				}
				toolBuf.WriteString("⚙ " + name)
			}
		}
		if role == "user" && textBuf.Len() == 0 {
			textBuf.WriteString(strVal(m, "text"))
		}
		if role == "assistant" && thoughtBuf.Len() > 0 {
			t := thoughtBuf.String()
			if len([]rune(t)) > 200 {
				t = string([]rune(t)[:200]) + "…"
			}
			lines = append(lines, map[string]any{"role": "thought", "text": t, "id": mid})
		}
		if toolBuf.Len() > 0 {
			lines = append(lines, map[string]any{"role": "tool", "text": toolBuf.String(), "id": mid})
		}
		if (role == "user" || role == "assistant") && strings.TrimSpace(textBuf.String()) != "" {
			lines = append(lines, map[string]any{"role": role, "text": strings.TrimSpace(textBuf.String()), "id": mid})
		}
	}
	title := strVal(sessionInfo, "title", "name")
	if title == "" {
		title = sid
	}
	gateway.OK(w, map[string]any{
		"session":       map[string]any{"id": sid, "name": title, "messageCount": len(lines)},
		"messages":      lines,
		"totalMessages": len(lines), "olderMessages": 0, "hasMore": false,
	})
}

func (s *Service) handlePrompt(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	text := strVal(body, "text")
	if strings.TrimSpace(text) == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "text 不能为空")
		return
	}
	if err := s.ensureReady(); err != nil {
		gateway.Fail(w, http.StatusBadGateway, "opencode-unavailable", err.Error())
		return
	}
	sid := strVal(body, "sessionId")
	fresh := false
	if sid == "" {
		code, raw, err := s.call(http.MethodPost, "/api/session", []byte("{}"), 30*time.Second)
		if err != nil || code >= 400 {
			gateway.Fail(w, http.StatusBadGateway, "create-session-failed", "创建会话失败")
			return
		}
		if m, ok := unwrapData(raw).(map[string]any); ok {
			sid = strVal(m, "id")
		}
		if sid == "" {
			gateway.Fail(w, http.StatusBadGateway, "create-session-failed", "创建会话未返回 id")
			return
		}
		fresh = true
	}
	provider, model, variant := strVal(body, "provider"), strVal(body, "model"), strVal(body, "variant")
	if provider == "" && model == "" && !fresh {
		// 已有会话未带模型时沿用会话自己，不再套全局默认。
	} else if provider == "" && model == "" {
		s.mu.RLock()
		if s.sel.Provider != "" && s.sel.Model != "" {
			provider, model = s.sel.Provider, s.sel.Model
			if variant == "" {
				variant = s.sel.Variant
			}
		}
		s.mu.RUnlock()
	}
	if provider != "" && model != "" {
		_, ref := normalizePromptModel(provider, model, variant)
		payload, _ := json.Marshal(map[string]any{"model": ref})
		code, _, err := s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/model", payload, 30*time.Second)
		if err != nil || code >= 400 {
			gateway.Fail(w, http.StatusBadGateway, "model-failed", "设置会话模型失败")
			return
		}
	}
	if agent := strVal(body, "agent"); agent != "" {
		payload, _ := json.Marshal(map[string]any{"agent": agent})
		_, _, _ = s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/agent", payload, 15*time.Second)
	}
	payload := map[string]any{"text": text}
	if files, ok := body["files"]; ok {
		payload["files"] = files
	}
	if delivery := strVal(body, "delivery"); delivery != "" {
		payload["delivery"] = delivery
	}
	rawReq, _ := json.Marshal(payload)
	code, raw, err := s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/prompt", rawReq, 30*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "prompt-failed", "发送失败")
		return
	}
	mid := ""
	if m, ok := unwrapData(raw).(map[string]any); ok {
		mid = strVal(m, "id")
	}
	gateway.OK(w, map[string]any{"sessionId": sid, "messageId": mid})
}

func (s *Service) handleAbort(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	sid := strVal(body, "sessionId", "id")
	if sid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 sessionId")
		return
	}
	code, _, err := s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/interrupt", []byte("{}"), 5*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "abort-failed", "打断失败")
		return
	}
	gateway.OK(w, map[string]any{"sessionId": sid, "aborted": true})
}

func (s *Service) handleSessionDelete(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	id := strVal(body, "id")
	if id == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 id")
		return
	}
	code, _, err := s.call(http.MethodDelete, "/api/session/"+url.PathEscape(id), nil, 15*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "delete-failed", "删除会话失败")
		return
	}
	s.mu.Lock()
	delete(s.locks, id)
	s.saveLocksLocked()
	s.mu.Unlock()
	gateway.OK(w, map[string]any{"id": id, "deleted": true})
}

func (s *Service) handleSessionLock(w http.ResponseWriter, r *http.Request) {
	var body struct {
		ID     string `json:"id"`
		Locked bool   `json:"locked"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil || body.ID == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 id")
		return
	}
	s.mu.Lock()
	s.locks[body.ID] = body.Locked
	s.saveLocksLocked()
	s.mu.Unlock()
	gateway.OK(w, map[string]any{"id": body.ID, "locked": body.Locked})
}

func (s *Service) saveLocksLocked() {
	_ = kernel.WriteJSONAtomic(filepath.Join(s.paths.StateDir, "session-locks.json"), s.locks, 0o600)
}

func (s *Service) handleSessionFork(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	id := strVal(body, "id")
	if id == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 id")
		return
	}
	code, raw, err := s.call(http.MethodPost, "/api/session/"+url.PathEscape(id)+"/fork", []byte("{}"), 20*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "fork-failed", "会话分叉失败")
		return
	}
	m, _ := unwrapData(raw).(map[string]any)
	gateway.OK(w, map[string]any{"sessionID": strVal(m, "id"), "title": strVal(m, "title")})
}

func (s *Service) handleCompact(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	id := strVal(body, "id", "sessionId")
	if id == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 id")
		return
	}
	_, _, _ = s.call(http.MethodPost, "/api/session/"+url.PathEscape(id)+"/compact", []byte("{}"), 5*time.Second)
	gateway.OK(w, map[string]any{"sessionID": id, "requested": true})
}

func (s *Service) handleRevert(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	sid := strVal(body, "sessionId", "id")
	mid := strVal(body, "messageId", "messageID")
	if sid == "" || mid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 sessionId/messageId")
		return
	}
	payload, _ := json.Marshal(map[string]any{"messageID": mid})
	code, _, err := s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/revert", payload, 10*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "revert-failed", "撤回失败")
		return
	}
	gateway.OK(w, map[string]any{"sessionId": sid, "reverted": true})
}

func (s *Service) handleRawEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		gateway.Fail(w, http.StatusInternalServerError, "stream-unsupported", "")
		return
	}
	req, err := http.NewRequest(http.MethodGet, fmt.Sprintf("http://127.0.0.1:%d/api/event", s.port), nil)
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "bridge-unavailable", err.Error())
		return
	}
	req.SetBasicAuth("opencode", s.password)
	resp, err := (&http.Client{}).Do(req)
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "bridge-unavailable", "连不上 OpenCode: "+err.Error())
		return
	}
	defer resp.Body.Close()
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.WriteHeader(http.StatusOK)
	flusher.Flush()
	sc := bufio.NewScanner(resp.Body)
	sc.Buffer(make([]byte, 0, 64*1024), 4*1024*1024)
	for sc.Scan() {
		line := sc.Text()
		_, _ = io.WriteString(w, line+"\n")
		if strings.HasPrefix(line, "event:") {
			_, _ = io.WriteString(w, "event: chat\n")
		}
		if line == "" {
			flusher.Flush()
		}
		select {
		case <-r.Context().Done():
			return
		default:
		}
	}
}

var _ = url.Values{}
