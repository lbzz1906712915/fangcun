package bridge

import (
	"bufio"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
)

const chatContractVersion = 1

type chatSub struct {
	ch chan map[string]any
}

type chatSessionState struct {
	status     string
	turn       int
	tools      map[string]map[string]any
	pending    map[string]map[string]any
	title      string
	sub        bool
	quiet      bool
	turnActive bool
	notified   bool
	fused      bool
	suppress   bool
	errored    bool
	compacting bool
	lastError  string
}

// formField 是 OpenCode v2 表单的一个字段：App 按题序只认识展示文字，
// 交回引擎要按 key 组装，并把选项 label 换回 value。
type formField struct {
	key         string
	multiple    bool
	custom      bool
	optionValue map[string]string
}

type questionForm struct {
	sessionID string
	fields    []formField
}

// ChatHub 订阅 OpenCode 原始事件，翻译成手机端认识的聊天域契约并缓存最近 500 条。
type ChatHub struct {
	svc           *Service
	mu            sync.Mutex
	seq           int64
	buffer        []map[string]any
	subs          map[*chatSub]struct{}
	sessions      map[string]*chatSessionState
	toolName      map[string]string
	forms         map[string]*questionForm
	formsSynced   bool
	notifyPath    string
	notifySeq     int64
	notifications []taskNotification
	notifySubs    map[*notifySub]struct{}
	// OpenCode /api/event 上游连接状态：App 的聊天实时事件全靠这条流，
	// 断流时页面看着还在线但回复永远不会来，所以巡检必须能读到它。
	upstreamOK    bool
	upstreamErr   string
	upstreamSince time.Time
}

func newChatHub(svc *Service) *ChatHub {
	h := &ChatHub{
		svc:      svc,
		subs:     map[*chatSub]struct{}{},
		sessions: map[string]*chatSessionState{},
		toolName: map[string]string{},
		forms:    map[string]*questionForm{},
	}
	h.initNotifications(svc)
	return h
}

func (h *ChatHub) sess(sid string) *chatSessionState {
	st := h.sessions[sid]
	if st == nil {
		st = &chatSessionState{tools: map[string]map[string]any{}, pending: map[string]map[string]any{}}
		h.sessions[sid] = st
	}
	return st
}

func (h *ChatHub) stamp(ev map[string]any) map[string]any {
	h.seq++
	ev["contractVersion"] = chatContractVersion
	ev["seq"] = h.seq
	if _, ok := ev["at"]; !ok {
		ev["at"] = time.Now().UTC().Format("2006-01-02T15:04:05Z")
	}
	h.buffer = append(h.buffer, ev)
	if len(h.buffer) > 500 {
		h.buffer = h.buffer[len(h.buffer)-500:]
	}
	return ev
}

func (h *ChatHub) broadcast(ev map[string]any) {
	h.mu.Lock()
	defer h.mu.Unlock()
	ev = h.stamp(ev)
	for sub := range h.subs {
		select {
		case sub.ch <- ev:
		default:
			// 队列溢出：清空后补一条 resync，让端上按快照重建，不拿半截状态猜。
			for {
				select {
				case <-sub.ch:
				default:
					goto drained
				}
			}
		drained:
			sub.ch <- map[string]any{"contractVersion": chatContractVersion, "type": "resync", "reason": "overflow"}
		}
	}
}

func (h *ChatHub) setUpstream(ok bool, errText string) {
	h.mu.Lock()
	h.upstreamOK = ok
	h.upstreamErr = errText
	if ok {
		h.upstreamSince = time.Now()
	} else {
		h.upstreamSince = time.Time{}
	}
	h.mu.Unlock()
}

func (h *ChatHub) upstreamStatus() (bool, string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.upstreamOK, h.upstreamErr
}

func (h *ChatHub) publishResync(reason string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	ev := h.stamp(map[string]any{"contractVersion": chatContractVersion, "type": "resync", "reason": reason})
	for sub := range h.subs {
		select {
		case sub.ch <- ev:
		default:
		}
	}
}

func chatMap(v any) map[string]any {
	if m, ok := v.(map[string]any); ok && m != nil {
		return m
	}
	return map[string]any{}
}

func chatString(m map[string]any, keys ...string) string {
	for _, k := range keys {
		if s, ok := m[k].(string); ok && strings.TrimSpace(s) != "" {
			return strings.TrimSpace(s)
		}
	}
	return ""
}

func chatErrText(v any) string {
	if s, ok := v.(string); ok {
		return s
	}
	m := chatMap(v)
	if msg := chatString(m, "message"); msg != "" {
		return msg
	}
	raw, _ := json.Marshal(v)
	s := string(raw)
	if s == "null" {
		return ""
	}
	return s
}

func (h *ChatHub) evFor(sid, kind string, st *chatSessionState, payload map[string]any) map[string]any {
	if kind == "tool" || kind == "message" {
		if st.turn == 0 {
			st.turn = 1
		}
	} else if st.turn == 0 {
		st.turn = 1
	}
	ev := map[string]any{
		"sessionId": sid,
		"turnId":    fmt.Sprintf("%s#%d", sid, st.turn),
		"type":      kind,
	}
	for k, v := range payload {
		ev[k] = v
	}
	return ev
}

// noteRunning 会话进入执行态就取消归档，归档列表不再挂正在跑的会话。
func (h *ChatHub) noteRunning(sid string) {
	if h.svc != nil {
		h.svc.unarchiveSession(sid)
	}
}

// clearCompactingLocked 结束压缩态并广播：结束事件与 idle/失败兜底都走这里，避免重复广播。
func (h *ChatHub) clearCompactingLocked(sid string, st *chatSessionState, state string) {
	if !st.compacting {
		return
	}
	st.compacting = false
	h.broadcastLocked(h.evFor(sid, "compact", st, map[string]any{"state": state}))
}

func (h *ChatHub) status(sid, status, reason, errText string) {
	st := h.sess(sid)
	payload := map[string]any{"status": status}
	if reason != "" {
		payload["reason"] = reason
	}
	if errText != "" {
		payload["error"] = errText
	}
	ev := h.evFor(sid, "status", st, payload)
	h.broadcast(ev)
}

func toolTitle(name string) string {
	known := map[string]string{
		"read": "读取文件", "write": "写入文件", "edit": "修改文件", "bash": "执行命令",
		"grep": "搜索内容", "glob": "查找文件", "list": "列出目录", "webfetch": "抓取网页",
		"websearch": "联网搜索", "todowrite": "更新待办", "todoread": "读取待办", "task": "子任务",
	}
	if v, ok := known[name]; ok {
		return v
	}
	if name == "" {
		return "工具"
	}
	return name
}

func toolDetail(args any, name string) string {
	m := chatMap(args)
	for _, k := range []string{"description", "filePath", "file_path", "path", "command", "pattern", "query", "url", "prompt"} {
		if s := chatString(m, k); s != "" {
			r := []rune(strings.Join(strings.Fields(s), " "))
			if len(r) > 100 {
				return string(r[:100]) + "…"
			}
			return string(r)
		}
	}
	raw, _ := json.Marshal(args)
	if len(raw) == 0 || string(raw) == "null" || string(raw) == "{}" {
		return ""
	}
	r := []rune(string(raw))
	if len(r) > 100 {
		return string(r[:100]) + "…"
	}
	return string(r)
}

func (h *ChatHub) emitTool(sid string, props map[string]any, name string, state map[string]any, status string) {
	st := h.sess(sid)
	tid := chatString(props, "id", "toolID", "toolCallID", "callID")
	if tid == "" {
		return
	}
	if name != "" {
		h.toolName[tid] = name
	} else {
		name = h.toolName[tid]
	}
	lower := strings.ToLower(status)
	mapped := "running"
	switch lower {
	case "pending", "running", "":
		mapped = "running"
	case "completed", "complete", "success", "succeeded", "done":
		mapped = "done"
	case "error", "failed", "failure", "cancelled", "canceled":
		mapped = "error"
	}
	detail := toolDetail(state["input"], name)
	shown := toolTitle(name)
	if mapped == "running" {
		st.tools[tid] = map[string]any{"toolId": tid, "name": shown, "raw": name, "detail": detail, "state": "running"}
	} else {
		delete(st.tools, tid)
	}
	h.broadcast(h.evFor(sid, "tool", st, map[string]any{
		"toolId": tid, "name": shown, "raw": name, "state": mapped, "detail": detail,
	}))
}

func (h *ChatHub) emitQuestion(sid, rid string, questions []any, state string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	st := h.sess(sid)
	if state == "asked" {
		st.pending[rid] = map[string]any{"requestId": rid, "sessionId": sid, "questions": questions}
		h.broadcastLocked(h.evFor(sid, "question", st, map[string]any{
			"requestId": rid, "questions": questions, "state": "asked",
		}))
		return
	}
	delete(st.pending, rid)
	h.broadcastLocked(h.evFor(sid, "question", st, map[string]any{"requestId": rid, "state": state}))
}

// broadcastLocked 在已持锁的路径里写事件（避免 emitQuestion 再锁一次）。
func (h *ChatHub) broadcastLocked(ev map[string]any) {
	ev = h.stamp(ev)
	for sub := range h.subs {
		select {
		case sub.ch <- ev:
		default:
		}
	}
}

func (h *ChatHub) handleRaw(raw map[string]any) {
	h.mu.Lock()
	defer h.mu.Unlock()
	t := chatString(raw, "type")
	props := chatMap(raw["properties"])
	if len(props) == 0 {
		props = chatMap(raw["data"])
	}
	if t == "form.created" {
		h.handleFormCreated(props)
		return
	}
	sid := chatString(props, "sessionID", "sessionId")
	if sid == "" || raw == nil {
		return
	}
	switch t {
	case "session.created":
		st := h.sess(sid)
		if parent := chatString(props, "parentID", "parentId"); parent != "" {
			st.sub = true
		}
		if title := chatString(props, "title"); title != "" {
			st.title = title
		}
	case "session.renamed":
		if title := chatString(props, "title"); title != "" {
			h.sess(sid).title = title
		}
	case "session.execution.started", "session.step.started":
		st := h.sess(sid)
		if st.status != "busy" {
			st.status = "busy"
			beginTurn(st)
			h.noteRunning(sid)
			h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "busy"}))
		}
	case "session.compaction.started":
		st := h.sess(sid)
		if st.status != "busy" {
			st.status = "busy"
			beginTurn(st)
			h.noteRunning(sid)
			h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "busy"}))
		}
		st.compacting = true
		payload := map[string]any{"state": "started"}
		if r := chatString(props, "reason"); r != "" {
			payload["reason"] = r
		}
		h.broadcastLocked(h.evFor(sid, "compact", st, payload))
	case "session.compaction.ended":
		h.clearCompactingLocked(sid, h.sess(sid), "ended")
	case "session.compaction.failed":
		st := h.sess(sid)
		payload := map[string]any{"state": "failed"}
		if errText := chatErrText(props["error"]); errText != "" {
			payload["error"] = errText
		}
		if st.compacting {
			st.compacting = false
			h.broadcastLocked(h.evFor(sid, "compact", st, payload))
		}
	case "session.execution.succeeded":
		st := h.sess(sid)
		st.status = "idle"
		h.clearCompactingLocked(sid, st, "ended")
		h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "idle"}))
		h.finishTurnLocked(sid, st, "succeeded", "")
	case "session.execution.interrupted":
		st := h.sess(sid)
		st.status = "idle"
		st.suppress = true
		h.clearCompactingLocked(sid, st, "ended")
		h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "idle", "reason": "interrupted"}))
		h.finishTurnLocked(sid, st, "interrupted", "")
	case "session.execution.failed":
		st := h.sess(sid)
		st.status = "idle"
		h.clearCompactingLocked(sid, st, "failed")
		errText := chatErrText(props["error"])
		if errText != "" {
			st.errored = true
			st.lastError = errText
			h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "error", "error": errText}))
		}
		h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "idle"}))
		h.finishTurnLocked(sid, st, "failed", errText)
	case "session.retry.scheduled":
		st := h.sess(sid)
		st.status = "busy"
		h.noteRunning(sid)
		h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "retry"}))
	case "session.status":
		st := h.sess(sid)
		kind := chatString(chatMap(props["status"]), "type")
		switch kind {
		case "busy":
			if st.status != "busy" {
				st.status = "busy"
				beginTurn(st)
				h.noteRunning(sid)
				h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "busy"}))
			}
		case "retry", "retrying":
			st.status = "busy"
			h.noteRunning(sid)
			h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "retry"}))
		case "idle", "error":
			st.status = "idle"
			h.clearCompactingLocked(sid, st, "ended")
			payload := map[string]any{"status": "idle"}
			if s := chatString(props, "reason"); s != "" {
				payload["reason"] = s
			}
			h.broadcastLocked(h.evFor(sid, "status", st, payload))
			outcome := "succeeded"
			errText := ""
			if kind == "error" || st.errored {
				outcome = "failed"
				errText = st.lastError
			}
			h.finishTurnLocked(sid, st, outcome, errText)
		}
	case "session.idle":
		st := h.sess(sid)
		st.status = "idle"
		h.clearCompactingLocked(sid, st, "ended")
		payload := map[string]any{"status": "idle"}
		if s := chatString(props, "reason"); s != "" {
			payload["reason"] = s
		}
		if r := chatString(props, "reason"); r == "interrupted" {
			st.suppress = true
		}
		h.broadcastLocked(h.evFor(sid, "status", st, payload))
		outcome := "succeeded"
		errText := ""
		if st.errored {
			outcome = "failed"
			errText = st.lastError
		}
		h.finishTurnLocked(sid, st, outcome, errText)
	case "session.error":
		st := h.sess(sid)
		errText := chatErrText(props["error"])
		st.errored = true
		st.lastError = errText
		if isFuseText(errText) {
			st.fused = true
		}
		h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "error", "error": errText}))
	case "session.step.failed":
		if errText := chatErrText(props["error"]); isFuseText(errText) {
			h.sess(sid).fused = true
		}
	case "session.deleted":
		delete(h.sessions, sid)
		h.broadcastLocked(map[string]any{"sessionId": sid, "turnId": nil, "type": "session", "action": "deleted"})
	case "session.reasoning.started", "session.text.started":
		msgID := chatString(props, "assistantMessageID", "messageID")
		if msgID == "" {
			return
		}
		kind := "text"
		if strings.Contains(t, "reasoning") {
			kind = "reasoning"
		}
		st := h.sess(sid)
		h.broadcastLocked(h.evFor(sid, "message", st, map[string]any{
			"partId": msgID + ":" + kind, "part": kind, "state": "start", "delta": "",
		}))
	case "session.reasoning.delta", "session.text.delta":
		msgID := chatString(props, "assistantMessageID", "messageID")
		delta, _ := props["delta"].(string)
		if msgID == "" || delta == "" {
			return
		}
		kind := "text"
		if strings.Contains(t, "reasoning") {
			kind = "reasoning"
		}
		st := h.sess(sid)
		h.broadcastLocked(h.evFor(sid, "message", st, map[string]any{
			"partId": msgID + ":" + kind, "part": kind, "state": "delta", "delta": delta,
		}))
	case "session.tool.input.started":
		name := chatString(props, "name", "tool")
		st := chatMap(props["state"])
		h.emitToolLocked(sid, props, name, st, "running")
	case "session.tool.called":
		name := chatString(props, "name", "tool")
		state := map[string]any{"input": props["input"]}
		h.emitToolLocked(sid, props, name, state, "running")
	case "session.tool.success":
		h.emitToolLocked(sid, props, "", map[string]any{"input": props["input"]}, "completed")
	case "session.tool.failed":
		if errText := chatErrText(props["error"]); errText != "" {
			st := h.sess(sid)
			if isFuseText(errText) {
				st.fused = true
			} else if isAbortText(errText) {
				st.suppress = true
			}
		}
		h.emitToolLocked(sid, props, "", map[string]any{"input": props["input"]}, "error")
	case "message.part.updated":
		h.handlePartLocked(sid, chatMap(props["part"]))
	case "message.part.delta":
		pid := chatString(props, "partID", "partId")
		delta, _ := props["delta"].(string)
		if pid == "" || delta == "" {
			return
		}
		kind := "text"
		if strings.HasSuffix(pid, ":reasoning") {
			kind = "reasoning"
		}
		st := h.sess(sid)
		h.broadcastLocked(h.evFor(sid, "message", st, map[string]any{
			"partId": pid, "part": kind, "state": "delta", "delta": delta,
		}))
	case "question.asked":
		h.emitQuestionLocked(sid, chatString(props, "id", "requestID"), chatSlice(props["questions"]), "asked")
	case "question.replied":
		h.emitQuestionLocked(sid, chatString(props, "requestID", "id"), nil, "answered")
	case "question.rejected":
		h.emitQuestionLocked(sid, chatString(props, "requestID", "id"), nil, "rejected")
	case "permission.asked":
		st := h.sess(sid)
		rid := chatString(props, "id", "permissionID", "requestID")
		h.broadcastLocked(h.evFor(sid, "permission", st, map[string]any{"requestId": rid, "state": "asked"}))
	case "permission.replied":
		st := h.sess(sid)
		rid := chatString(props, "id", "permissionID", "requestID")
		h.broadcastLocked(h.evFor(sid, "permission", st, map[string]any{"requestId": rid, "state": "answered"}))
	case "form.replied":
		rid := chatString(props, "id", "requestID")
		delete(h.forms, rid)
		h.emitQuestionLocked(sid, rid, nil, "answered")
	case "form.cancelled":
		rid := chatString(props, "id", "requestID")
		delete(h.forms, rid)
		h.emitQuestionLocked(sid, rid, nil, "rejected")
	}
}

func chatSlice(v any) []any {
	if a, ok := v.([]any); ok {
		return a
	}
	return []any{}
}

func (h *ChatHub) handlePartLocked(sid string, part map[string]any) {
	st := h.sess(sid)
	pid := chatString(part, "id")
	kind := chatString(part, "type")
	if kind == "tool" {
		name := chatString(part, "tool", "name")
		h.emitToolLocked(sid, map[string]any{"id": pid}, name, chatMap(part["state"]), chatString(chatMap(part["state"]), "status"))
		return
	}
	if pid == "" || (kind != "text" && kind != "reasoning") {
		return
	}
	h.broadcastLocked(h.evFor(sid, "message", st, map[string]any{
		"partId": pid, "part": kind, "state": "start", "delta": "",
	}))
}

func (h *ChatHub) emitToolLocked(sid string, props map[string]any, name string, state map[string]any, status string) {
	st := h.sess(sid)
	tid := chatString(props, "id", "toolID", "toolCallID", "callID")
	if tid == "" {
		return
	}
	if name != "" {
		h.toolName[tid] = name
	} else {
		name = h.toolName[tid]
	}
	mapped := "running"
	switch strings.ToLower(status) {
	case "completed", "complete", "success", "succeeded", "done":
		mapped = "done"
	case "error", "failed", "failure", "cancelled", "canceled":
		mapped = "error"
	}
	if props["input"] != nil && state["input"] == nil {
		state["input"] = props["input"]
	}
	detail := toolDetail(state["input"], name)
	shown := toolTitle(name)
	if mapped == "running" {
		st.tools[tid] = map[string]any{"toolId": tid, "name": shown, "raw": name, "detail": detail, "state": "running"}
	} else {
		delete(st.tools, tid)
	}
	h.broadcastLocked(h.evFor(sid, "tool", st, map[string]any{
		"toolId": tid, "name": shown, "raw": name, "state": mapped, "detail": detail,
	}))
}

func (h *ChatHub) emitQuestionLocked(sid, rid string, questions []any, state string) {
	st := h.sess(sid)
	if state == "asked" {
		if questions == nil {
			questions = []any{}
		}
		st.pending[rid] = map[string]any{"requestId": rid, "sessionId": sid, "questions": questions}
		h.broadcastLocked(h.evFor(sid, "question", st, map[string]any{
			"requestId": rid, "questions": questions, "state": "asked",
		}))
		return
	}
	delete(st.pending, rid)
	h.broadcastLocked(h.evFor(sid, "question", st, map[string]any{"requestId": rid, "state": state}))
}

func (h *ChatHub) handleFormCreated(props map[string]any) {
	form := chatMap(props["form"])
	if len(form) == 0 {
		return
	}
	rid, qf, questions, ok := h.rememberFormLocked(form)
	if !ok {
		return
	}
	h.emitQuestionLocked(qf.sessionID, rid, questions, "asked")
}

func (h *ChatHub) reconcileActive() {
	if h.svc == nil {
		return
	}
	code, raw, err := h.svc.call(http.MethodGet, "/api/session/active", nil, 2*time.Second)
	if err != nil || code != http.StatusOK {
		return
	}
	active := map[string]bool{}
	if m, ok := unwrapData(raw).(map[string]any); ok {
		for sid, v := range m {
			if vm, ok := v.(map[string]any); ok && chatString(vm, "type") != "" {
				active[sid] = true
			}
		}
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	for sid := range active {
		if h.sessions[sid] == nil {
			h.sessions[sid] = &chatSessionState{tools: map[string]map[string]any{}, pending: map[string]map[string]any{}}
		}
	}
	for sid, st := range h.sessions {
		if active[sid] {
			if st.status != "busy" {
				st.status = "busy"
				beginTurn(st)
				h.noteRunning(sid)
				h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "busy"}))
			}
			continue
		}
		if st.status == "busy" || len(st.tools) > 0 || st.compacting {
			st.status = "idle"
			st.tools = map[string]map[string]any{}
			h.clearCompactingLocked(sid, st, "ended")
			h.broadcastLocked(h.evFor(sid, "status", st, map[string]any{"status": "idle"}))
			h.finishTurnLocked(sid, st, "interrupted", "")
		}
	}
}

func (h *ChatHub) snapshot() map[string]any {
	h.mu.Lock()
	defer h.mu.Unlock()
	sessions := []map[string]any{}
	pending := []map[string]any{}
	now := time.Now().UTC().Format("2006-01-02T15:04:05Z")
	for sid, st := range h.sessions {
		for _, p := range st.pending {
			pending = append(pending, p)
		}
		tools := []map[string]any{}
		for _, tool := range st.tools {
			tools = append(tools, tool)
		}
		var turn any
		if st.turn > 0 {
			turn = fmt.Sprintf("%s#%d", sid, st.turn)
		}
		status := st.status
		if status == "" {
			status = "idle"
		}
		sessions = append(sessions, map[string]any{
			"sessionId": sid, "turnId": turn, "status": status, "compacting": st.compacting,
			"tools": tools, "pendingCount": len(st.pending), "updatedAt": now,
		})
	}
	return map[string]any{
		"contractVersion": chatContractVersion,
		"seq":             h.seq,
		"sessions":        sessions,
		"pending":         pending,
		"upstreamOk":      h.upstreamOK,
		"upstreamError":   h.upstreamErr,
		"at":              now,
	}
}

func (h *ChatHub) subscribe(since *int64) (*chatSub, []map[string]any, string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	replay := []map[string]any{}
	resync := ""
	if since != nil {
		oldest := h.seq + 1
		if len(h.buffer) > 0 {
			if n, ok := h.buffer[0]["seq"].(int64); ok {
				oldest = n
			}
		}
		if *since > h.seq {
			resync = "since-ahead"
		} else if *since+1 < oldest {
			resync = "since-too-old"
		} else {
			for _, ev := range h.buffer {
				if n, ok := ev["seq"].(int64); ok && n > *since {
					replay = append(replay, ev)
				}
			}
		}
	}
	sub := &chatSub{ch: make(chan map[string]any, 2000)}
	h.subs[sub] = struct{}{}
	return sub, replay, resync
}

func (h *ChatHub) unsubscribe(sub *chatSub) {
	h.mu.Lock()
	delete(h.subs, sub)
	h.mu.Unlock()
}

func (h *ChatHub) run() {
	h.setUpstream(false, "未连接 OpenCode 事件流")
	for {
		err := h.consume()
		if err != nil {
			h.setUpstream(false, err.Error())
			h.svc.log.Printf("聊天事件流断开: %v", err)
		}
		h.publishResync("bridge-down")
		time.Sleep(2 * time.Second)
	}
}

func (h *ChatHub) consume() error {
	req, err := http.NewRequest(http.MethodGet, fmt.Sprintf("http://127.0.0.1:%d/api/event", h.svc.port), nil)
	if err != nil {
		return err
	}
	req.SetBasicAuth("opencode", h.svc.password)
	req.Header.Set("Accept", "text/event-stream")
	resp, err := (&http.Client{}).Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("OpenCode /api/event HTTP %d", resp.StatusCode)
	}
	h.setUpstream(true, "")
	// 事件流已接上：先用 /api/form 对齐一次待答提问，补回断线/重启期间错过的表单。
	h.syncPendingForms()
	// /api/event 是易失流，断线期间的终态事件会丢；按上游当前活跃会话校准 busy/idle，
	// 避免错过的 idle 让端上永远停在“进行中”。
	h.reconcileActive()
	sc := bufio.NewScanner(resp.Body)
	sc.Buffer(make([]byte, 0, 64*1024), 8*1024*1024)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if !strings.HasPrefix(line, "data:") {
			continue
		}
		var raw map[string]any
		if json.Unmarshal([]byte(strings.TrimSpace(line[5:])), &raw) != nil {
			continue
		}
		h.handleRaw(raw)
	}
	if err := sc.Err(); err != nil {
		return err
	}
	return fmt.Errorf("事件流结束")
}

func (s *Service) handleChatSnapshot(w http.ResponseWriter, _ *http.Request) {
	if s.chatHub == nil {
		gateway.OK(w, map[string]any{"sessions": []any{}, "pending": []any{}, "seq": 0})
		return
	}
	s.chatHub.ensureFormsSynced()
	gateway.OK(w, s.chatHub.snapshot())
}

func (s *Service) handleChatEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		http.Error(w, "streaming unsupported", http.StatusInternalServerError)
		return
	}
	if s.chatHub == nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "bridge-unavailable", "聊天事件流未启动")
		return
	}
	var since *int64
	if raw := strings.TrimSpace(r.URL.Query().Get("since")); raw != "" {
		var n int64
		if _, err := fmt.Sscan(raw, &n); err == nil {
			since = &n
		}
	}
	sub, replay, resyncReason := s.chatHub.subscribe(since)
	defer s.chatHub.unsubscribe(sub)
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.WriteHeader(http.StatusOK)
	// 立刻回一行并 flush：重连时 since 已追平缓冲，没有 replay/resync，不先 flush 端上
	// 会卡在读响应头上直到第一次心跳（最长 15 秒），「正在重连」就白挂那么久。
	_, _ = fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()
	writeSSE := func(ev map[string]any) {
		raw, _ := json.Marshal(ev)
		_, _ = fmt.Fprintf(w, "event: chat\ndata: %s\n\n", raw)
		flusher.Flush()
	}
	if resyncReason != "" {
		writeSSE(map[string]any{"contractVersion": chatContractVersion, "type": "resync", "reason": resyncReason})
	}
	for _, ev := range replay {
		writeSSE(ev)
	}
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case ev := <-sub.ch:
			writeSSE(ev)
		case <-ticker.C:
			_, _ = fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}
