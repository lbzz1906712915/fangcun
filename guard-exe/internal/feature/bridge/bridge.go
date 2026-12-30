package bridge

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"sort"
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
	archives map[string]bool
	client   *http.Client
	proxyMu  sync.Mutex
	tokenHub *tokenHubProxy
	chatOnce sync.Once
	chatHub  *ChatHub

	sessionDigest  func(id string, maxMessages, maxChars int) (map[string]any, error)
	importSessions func() []map[string]any
	importHistory  func(id string) (map[string]any, bool)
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

// lite 为 true 时不注入主机专属规则（项目目录、构建与同步接口只在主机存在）。
func PrepareOpenCode(paths kernel.Paths, lite bool) (string, error) {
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
		"tool_output":        map[string]any{"max_lines": 2000, "max_bytes": 51200},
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
	if files := opencodeInstructions(lite); len(files) > 0 {
		doc["instructions"] = files
	}
	raw, _ := json.MarshalIndent(doc, "", "  ")
	if err := os.WriteFile(cfgPath, append(raw, '\n'), 0o644); err != nil {
		return "", err
	}
	return pw, nil
}

// 方寸自己生成的 opencode.json 会覆盖用户配置，这里带上规则文件，否则新会话读不到 AGENTS.md。
func opencodeInstructions(lite bool) []string {
	home, err := os.UserHomeDir()
	if err != nil || home == "" {
		return nil
	}
	return existingInstructionPaths(home, lite)
}

func existingInstructionPaths(home string, lite bool) []string {
	paths := []string{
		filepath.Join(home, "Project", "agent", "AGENTS.md"),
		filepath.Join(home, "Project", "assets", "state", "memory-core.md"),
	}
	if !lite {
		paths = append(paths, filepath.Join(home, "Project", "assets", "state", "host-rules.md"))
	}
	var out []string
	for _, p := range paths {
		if st, err := os.Stat(p); err == nil && !st.IsDir() {
			out = append(out, p)
		}
	}
	return out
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
		locks: map[string]bool{}, archives: map[string]bool{}, client: &http.Client{}}
	s.chatHub = newChatHub(s)
	_ = kernel.ReadJSON(filepath.Join(paths.StateDir, "model-selection.json"), &s.sel)
	_ = kernel.ReadJSON(filepath.Join(paths.StateDir, "session-locks.json"), &s.locks)
	_ = kernel.ReadJSON(filepath.Join(paths.StateDir, "session-archives.json"), &s.archives)
	if s.locks == nil {
		s.locks = map[string]bool{}
	}
	if s.archives == nil {
		s.archives = map[string]bool{}
	}
	return s
}

func (s *Service) SetEnsurer(fn func() error) { s.ensure = fn }

func (s *Service) SetSessionDigest(fn func(id string, maxMessages, maxChars int) (map[string]any, error)) {
	s.sessionDigest = fn
}

func (s *Service) SetImportHooks(list func() []map[string]any, history func(id string) (map[string]any, bool)) {
	s.importSessions = list
	s.importHistory = history
}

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
	reqCtx := context.Background()
	var cancel context.CancelFunc
	if timeout > 0 {
		reqCtx, cancel = context.WithTimeout(reqCtx, timeout)
		defer cancel()
	}
	req, err := http.NewRequestWithContext(reqCtx, method, u, rd)
	if err != nil {
		return 0, nil, err
	}
	req.SetBasicAuth("opencode", s.password)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	// 复用同一个 http.Client/Transport 的连接池，只按次用 context 限时；
	// 每次 new http.Client 会让高频桥调用反复建连。
	c := s.client
	if c == nil {
		c = &http.Client{}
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
	g.GET("/api/v1/bridge/model", "读取当前模型选择", s.handleModelGet)
	g.POST("/api/v1/bridge/model", "保存当前模型选择", s.handleModelPost)
	g.GET("/api/v1/bridge/sessions", "会话列表", s.handleSessions)
	g.GET("/api/v1/bridge/session", "会话消息历史", s.handleSessionHistory)
	g.GET("/api/v1/bridge/session/digest", "会话纯文本摘要（子机导出用）", s.handleSessionDigest)
	g.POST("/api/v1/bridge/prompt", "发送聊天消息", s.handlePrompt)
	g.POST("/api/v1/bridge/abort", "打断当前轮次", s.handleAbort)
	g.POST("/api/v1/bridge/session/delete", "删除会话", s.handleSessionDelete)
	g.POST("/api/v1/bridge/session/lock", "设置会话锁定", s.handleSessionLock)
	g.POST("/api/v1/bridge/session/archive", "设置会话归档", s.handleSessionArchive)
	g.POST("/api/v1/bridge/session/fork", "分叉会话", s.handleSessionFork)
	g.POST("/api/v1/bridge/compact", "压缩会话", s.handleCompact)
	g.POST("/api/v1/bridge/revert", "撤回消息", s.handleRevert)
	g.GET("/api/v1/bridge/inbox", "收件箱", s.handleInbox)
	g.POST("/api/v1/bridge/inbox/remove", "撤销排队消息", s.handleInboxRemove)
	g.POST("/api/v1/bridge/question/reply", "回答模型提问", s.handleQuestionReply)
	g.POST("/api/v1/bridge/question/reject", "拒绝模型提问", s.handleQuestionReject)
	g.POST("/api/v1/bridge/permission/reply", "应答权限确认", s.handlePermissionReply)
	g.GET("/api/v1/chat/events", "聊天事件流", s.handleChatEvents)
	g.GET("/api/v1/chat/snapshot", "聊天状态快照", s.handleChatSnapshot)
	g.GET("/api/v1/notifications", "任务通知清单", s.handleTaskNotifications)
	g.GET("/api/v1/notifications/events", "任务通知事件流", s.handleTaskNotificationEvents)
}

func (s *Service) handleModels(w http.ResponseWriter, _ *http.Request) {
	if runtime.GOOS == "windows" {
		s.handleLiteModels(w, nil)
		return
	}
	s.handleCuratedModels(w, nil)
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
	archives := map[string]bool{}
	for k, v := range s.archives {
		archives[k] = v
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
			"locked": locks[id], "archived": archives[id], "model": model,
		})
	}
	if s.importSessions != nil {
		out = append(out, s.importSessions()...)
	}
	sort.SliceStable(out, func(i, j int) bool {
		return strVal(out[i], "updatedAt") > strVal(out[j], "updatedAt")
	})
	if len(out) > limit {
		out = out[:limit]
	}
	s.attachSessionContext(out, s.modelContextLimits())
	gateway.OK(w, map[string]any{"sessions": out, "compactThreshold": 10})
}

// modelContextLimits 读 OpenCode 模型表的上下文窗口，按 provider/model 索引。
func (s *Service) modelContextLimits() map[string]int {
	out := map[string]int{}
	code, raw, err := s.call(http.MethodGet, "/api/model", nil, 10*time.Second)
	if err != nil || code != http.StatusOK {
		return out
	}
	for _, item := range sliceVal(unwrapData(raw)) {
		m, ok := item.(map[string]any)
		if !ok {
			continue
		}
		pid, mid := strVal(m, "providerID"), strVal(m, "modelID", "id")
		lim := mapVal(m, "limit")
		ctx := int(numVal(lim["context"]))
		if pid != "" && mid != "" && ctx > 0 {
			out[pid+"/"+mid] = ctx
		}
	}
	return out
}

// attachSessionContext 给会话清单补上当前上下文用量（最新一条已完成的助手消息）与占用百分比。
func (s *Service) attachSessionContext(rows []map[string]any, limits map[string]int) {
	if len(rows) == 0 || len(limits) == 0 {
		return
	}
	sem := make(chan struct{}, 8)
	var wg sync.WaitGroup
	for _, row := range rows {
		sid := strVal(row, "id")
		if sid == "" || strVal(row, "sourceDeviceId") != "" {
			continue
		}
		wg.Add(1)
		sem <- struct{}{}
		go func(row map[string]any, sid string) {
			defer wg.Done()
			defer func() { <-sem }()
			if ctx, pct, ok := s.sessionContext(sid, row, limits); ok {
				row["context"] = ctx
				row["contextPct"] = pct
			}
		}(row, sid)
	}
	wg.Wait()
}

// sessionContext 取当前活跃上下文的占用：优先读 OpenCode 的上下文用量（压缩后 measured 归零，
// 自动回落 estimatedTotal），接口不可用时退回最新一条带 tokens 的助手消息。
func (s *Service) sessionContext(sid string, row map[string]any, limits map[string]int) (map[string]any, int, bool) {
	if ctx, pct, ok := s.sessionContextUsage(sid, row, limits); ok {
		return ctx, pct, true
	}
	var msg map[string]any
	var total int
	for _, lim := range []int{1, 5} {
		q := "/api/session/" + url.PathEscape(sid) + "/message?limit=" + strconv.Itoa(lim)
		code, raw, err := s.call(http.MethodGet, q, nil, 8*time.Second)
		if err != nil || (code != http.StatusOK && code != http.StatusNoContent) {
			continue
		}
		for _, item := range sliceVal(unwrapData(raw)) {
			m, ok := item.(map[string]any)
			if !ok {
				continue
			}
			role := strings.ToLower(strVal(m, "type", "role"))
			if info := mapVal(m, "info"); info != nil {
				if rv := strVal(info, "role"); rv != "" {
					role = strings.ToLower(rv)
				}
			}
			if role != "" && role != "assistant" {
				continue
			}
			tokens := mapVal(m, "tokens")
			if tokens == nil {
				continue
			}
			if n := tokenTotal(tokens); n > 0 {
				msg = m
				total = n
				break
			}
		}
		if msg != nil {
			break
		}
	}
	if msg == nil {
		return nil, 0, false
	}
	mm := mapVal(msg, "model")
	provider := strVal(mm, "providerID", "provider")
	modelID := strVal(mm, "id", "model")
	if provider == "" || modelID == "" {
		sm := mapVal(row, "model")
		if provider == "" {
			provider = strVal(sm, "provider", "providerID")
		}
		if modelID == "" {
			modelID = strVal(sm, "model", "id")
		}
	}
	window := limits[provider+"/"+modelID]
	if window <= 0 {
		return nil, 0, false
	}
	pct := contextPct(total, window)
	at := int64(0)
	if tm := mapVal(msg, "time"); tm != nil {
		at = int64(numVal(tm["completed"]))
		if at == 0 {
			at = int64(numVal(tm["streamed"]))
		}
		if at == 0 {
			at = int64(numVal(tm["created"]))
		}
	}
	ctx := map[string]any{"tokens": total, "modelId": modelID, "providerId": provider, "at": at}
	return ctx, pct, true
}

func (s *Service) sessionContextUsage(sid string, row map[string]any, limits map[string]int) (map[string]any, int, bool) {
	q := "/api/experimental/session/" + url.PathEscape(sid) + "/context/usage"
	code, raw, err := s.call(http.MethodGet, q, nil, 8*time.Second)
	if err != nil || code != http.StatusOK {
		return nil, 0, false
	}
	m, ok := unwrapData(raw).(map[string]any)
	if !ok {
		return nil, 0, false
	}
	window := mapVal(m, "window")
	total := int(numVal(window["measured"]))
	if total <= 0 {
		total = int(numVal(m["estimatedTotal"]))
	}
	if total <= 0 {
		return nil, 0, false
	}
	provider, modelID := "", ""
	if mm := mapVal(window, "model"); mm != nil {
		provider = strVal(mm, "providerID", "provider")
		modelID = strVal(mm, "id", "model")
	}
	if provider == "" || modelID == "" {
		sm := mapVal(row, "model")
		if provider == "" {
			provider = strVal(sm, "provider", "providerID")
		}
		if modelID == "" {
			modelID = strVal(sm, "model", "id")
		}
	}
	limit := int(numVal(window["limit"]))
	if limit <= 0 {
		limit = limits[provider+"/"+modelID]
	}
	if limit <= 0 {
		return nil, 0, false
	}
	ctx := map[string]any{
		"tokens": total, "modelId": modelID, "providerId": provider,
		"at": time.Now().UnixMilli(),
	}
	return ctx, contextPct(total, limit), true
}

func contextPct(total, window int) int {
	pct := int(math.Round(float64(total) * 100 / float64(window)))
	if pct < 0 {
		pct = 0
	} else if pct > 100 {
		pct = 100
	}
	return pct
}

func tokenTotal(tokens map[string]any) int {
	total := int(numVal(tokens["input"])) + int(numVal(tokens["output"])) + int(numVal(tokens["reasoning"]))
	if cache := mapVal(tokens, "cache"); cache != nil {
		total += int(numVal(cache["read"])) + int(numVal(cache["write"]))
	}
	return total
}

func (s *Service) handleSessionDigest(w http.ResponseWriter, r *http.Request) {
	if s.sessionDigest == nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "digest-unavailable", "当前后端不支持会话摘要")
		return
	}
	q := r.URL.Query()
	sid := strings.TrimSpace(q.Get("id"))
	if sid == "" {
		sid = strings.TrimSpace(q.Get("sessionId"))
	}
	maxMessages := 500
	if v := strings.TrimSpace(q.Get("maxMessages")); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			maxMessages = min(n, 500)
		}
	}
	maxChars := 80000
	if v := strings.TrimSpace(q.Get("maxChars")); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			maxChars = min(n, 160000)
		}
	}
	res, err := s.sessionDigest(sid, maxMessages, maxChars)
	if err != nil {
		status := http.StatusServiceUnavailable
		if strings.Contains(err.Error(), "不存在") {
			status = http.StatusNotFound
		}
		if strings.Contains(err.Error(), "格式非法") {
			status = http.StatusBadRequest
		}
		gateway.Fail(w, status, "digest-failed", err.Error())
		return
	}
	gateway.OK(w, res)
}

func (s *Service) handleSessionHistory(w http.ResponseWriter, r *http.Request) {
	sid := r.URL.Query().Get("id")
	if sid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 id")
		return
	}
	if s.importHistory != nil {
		if payload, ok := s.importHistory(sid); ok {
			gateway.OK(w, payload)
			return
		}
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
				if toolBuf.Len() > 0 {
					toolBuf.WriteString("\n")
				}
				toolBuf.WriteString(historyToolLine(pm))
			}
		}
		if role == "user" {
			if textBuf.Len() == 0 {
				textBuf.WriteString(strVal(m, "text"))
			}
			// 用户附件在引擎侧单独存 files[]，正文里没有对应行；回填时补回端上发送气泡同款标记，
			// 否则 AI 回答收尾后按历史对齐会把刚发的图片泡抹成纯文字（图片消失）。
			tags := historyAttachTags(sliceVal(m, "files"))
			if len(tags) > 0 {
				if strings.TrimSpace(textBuf.String()) != "" {
					textBuf.WriteString("\n")
				}
				textBuf.WriteString(strings.Join(tags, "\n"))
			}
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

// historyToolLine 把一条工具 part 还原成端上认识的「⚙ 动作：目标 · 完成/出错」格式。
func historyToolLine(part map[string]any) string {
	name := strVal(part, "tool", "name")
	state := mapVal(part, "state")
	line := "⚙ " + toolTitle(name)
	if detail := toolDetail(state["input"], name); detail != "" {
		line += "：" + detail
	}
	switch strings.ToLower(strVal(state, "status")) {
	case "completed", "complete", "success", "succeeded", "done":
		line += " · 完成"
	case "error", "failed", "failure", "cancelled", "canceled":
		line += " · 出错"
	}
	return line
}

func historyAttachTags(files []any) []string {
	out := make([]string, 0, len(files))
	for _, item := range files {
		fm, _ := item.(map[string]any)
		if fm == nil {
			continue
		}
		raw := strVal(mapVal(fm, "source"), "uri", "path")
		if raw == "" {
			continue
		}
		path := fileURIToPath(raw)
		if path == "" {
			continue
		}
		name := strings.TrimSpace(strVal(fm, "name"))
		if name == "" {
			name = filepath.Base(path)
		}
		if name == "" || name == "." || name == string(filepath.Separator) {
			name = "附件"
		}
		kind := "附件"
		if strings.HasPrefix(strings.ToLower(strVal(fm, "mime")), "image/") || historyImageExt(name) {
			kind = "图片"
		}
		out = append(out, "["+kind+" "+name+"]("+path+")")
	}
	return out
}

func historyImageExt(name string) bool {
	ext := strings.ToLower(strings.TrimPrefix(filepath.Ext(name), "."))
	switch ext {
	case "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "svg", "ico", "tif", "tiff":
		return true
	}
	return false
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
		payload["files"] = normalizePromptFiles(files)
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
	s.unarchiveSession(sid)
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
	if s.chatHub != nil {
		s.chatHub.markUserAbort(sid)
	}
	code, _, err := s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/interrupt", []byte("{}"), 5*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "abort-failed", "打断失败")
		return
	}
	// 打断只会停当前这一轮：OpenCode 把排队消息继续晾在收件箱，不会自己开下一轮。
	// 把最前面那条排队消息改成 steer，借它唤醒执行，后面的排队消息会按序跟着投递。
	s.wakeQueued(sid)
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
	delete(s.archives, id)
	s.saveLocksLocked()
	s.saveArchivesLocked()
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
	if body.Locked {
		s.locks[body.ID] = true
	} else {
		delete(s.locks, body.ID)
	}
	s.saveLocksLocked()
	locked := make([]string, 0, len(s.locks))
	for id, on := range s.locks {
		if on {
			locked = append(locked, id)
		}
	}
	s.mu.Unlock()
	sort.Strings(locked)
	gateway.OK(w, map[string]any{"id": body.ID, "locked": body.Locked, "lockedSessions": locked})
}

func (s *Service) LockedSessions() map[string]bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := map[string]bool{}
	for id, on := range s.locks {
		if on {
			out[id] = true
		}
	}
	return out
}

func (s *Service) handleSessionArchive(w http.ResponseWriter, r *http.Request) {
	var body struct {
		ID       string `json:"id"`
		Archived *bool  `json:"archived"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil || body.ID == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 id")
		return
	}
	archived := true
	if body.Archived != nil {
		archived = *body.Archived
	}
	s.mu.Lock()
	if archived {
		s.archives[body.ID] = true
	} else {
		delete(s.archives, body.ID)
	}
	s.saveArchivesLocked()
	s.mu.Unlock()
	gateway.OK(w, map[string]any{"id": body.ID, "archived": archived})
}

// unarchiveSession 清掉手动归档标记：会话重新聊天进入执行态就回普通列表。
func (s *Service) unarchiveSession(id string) {
	if id == "" {
		return
	}
	s.mu.Lock()
	if !s.archives[id] {
		s.mu.Unlock()
		return
	}
	delete(s.archives, id)
	s.saveArchivesLocked()
	s.mu.Unlock()
}

func (s *Service) saveLocksLocked() {
	_ = kernel.WriteJSONAtomic(filepath.Join(s.paths.StateDir, "session-locks.json"), s.locks, 0o600)
}

func (s *Service) saveArchivesLocked() {
	_ = kernel.WriteJSONAtomic(filepath.Join(s.paths.StateDir, "session-archives.json"), s.archives, 0o600)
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
	path := "/api/session/" + url.PathEscape(sid)
	code, _, err := s.call(http.MethodPost, path+"/revert/stage", payload, 10*time.Second)
	if err != nil || code >= 400 {
		revertFail(w, code)
		return
	}
	code, _, err = s.call(http.MethodPost, path+"/revert/commit", nil, 10*time.Second)
	if err != nil || code >= 400 {
		_, _, _ = s.call(http.MethodDelete, path+"/revert", nil, 5*time.Second)
		revertFail(w, code)
		return
	}
	gateway.OK(w, map[string]any{"sessionId": sid, "reverted": true})
}

func revertFail(w http.ResponseWriter, code int) {
	if code == http.StatusConflict {
		gateway.Fail(w, http.StatusConflict, "session-busy", "这一轮还在跑，等它收尾再撤回")
		return
	}
	gateway.Fail(w, http.StatusBadGateway, "revert-failed", "撤回失败")
}
