package bridge

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

// taskNotification 是一轮任务收尾后给手机的通知；按整轮只发一条，与提醒音口径一致。
type taskNotification struct {
	ID        int64  `json:"id"`
	SessionID string `json:"sessionId"`
	Title     string `json:"title,omitempty"`
	Status    string `json:"status"` // succeeded | failed
	Error     string `json:"error,omitempty"`
	At        int64  `json:"at"`
}

type notifySub struct {
	ch chan taskNotification
}

type notifyFile struct {
	Latest int64              `json:"latest"`
	Items  []taskNotification `json:"items"`
}

const maxTaskNotifications = 80

func (h *ChatHub) initNotifications(svc *Service) {
	h.notifyPath = filepath.Join(svc.paths.StateDir, "task-notifications.json")
	h.notifySubs = map[*notifySub]struct{}{}
	var doc notifyFile
	if err := kernel.ReadJSON(h.notifyPath, &doc); err == nil {
		h.notifications = doc.Items
		h.notifySeq = doc.Latest
		for _, item := range h.notifications {
			if item.ID > h.notifySeq {
				h.notifySeq = item.ID
			}
		}
	}
}

func beginTurn(st *chatSessionState) {
	st.turn++
	st.turnActive = true
	st.notified = false
	st.fused = false
	st.suppress = false
	st.errored = false
	st.lastError = ""
}

func isFuseText(raw string) bool {
	s := strings.ToLower(raw)
	return strings.Contains(raw, "执行熔断") || strings.Contains(s, "loopfuse") || strings.Contains(s, "loop-fuse")
}

func isAbortText(raw string) bool {
	s := strings.ToLower(raw)
	return strings.Contains(s, "aborted") ||
		strings.Contains(s, "step interrupted") ||
		strings.Contains(s, "messageaborted") ||
		strings.Contains(s, "interrupted")
}

func trimNotifyError(raw string) string {
	text := strings.TrimSpace(strings.ReplaceAll(strings.ReplaceAll(raw, "\r", " "), "\n", " "))
	runes := []rune(text)
	if len(runes) > 160 {
		text = string(runes[:160]) + "…"
	}
	return text
}

// finishTurnLocked 在已持锁路径调用：整轮只落一条通知，子会话/专用提炼/主动打断/熔断续跑一律静音。
func (h *ChatHub) finishTurnLocked(sid string, st *chatSessionState, outcome, errText string) {
	if st.notified || !st.turnActive {
		return
	}
	st.notified = true
	st.turnActive = false
	if st.sub || st.quiet || st.suppress || st.fused || outcome == "interrupted" {
		return
	}
	if outcome == "failed" && (isFuseText(errText) || isAbortText(errText)) {
		return
	}
	status := "succeeded"
	if outcome == "failed" {
		status = "failed"
	}
	if strings.TrimSpace(st.title) == "" {
		// 守护中途接管时没收到 session.created/renamed，会话标题要现查一次再落通知。
		go h.pushNotificationWithFetchedTitle(sid, status, errText)
		return
	}
	h.pushNotificationLocked(sid, st, status, errText, "")
}

func (h *ChatHub) pushNotificationWithFetchedTitle(sid, status, errText string) {
	title := ""
	if code, raw, err := h.svc.call(http.MethodGet, "/api/session/"+url.PathEscape(sid), nil, 3*time.Second); err == nil && code < 400 {
		if m, ok := unwrapData(raw).(map[string]any); ok {
			title = chatString(m, "title", "name")
		}
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	st := h.sess(sid)
	h.pushNotificationLocked(sid, st, status, errText, title)
}

func (h *ChatHub) pushNotificationLocked(sid string, st *chatSessionState, status, errText, titleOverride string) {
	h.notifySeq++
	title := strings.TrimSpace(titleOverride)
	if title == "" {
		title = strings.TrimSpace(st.title)
	}
	if title == "" {
		title = "方寸"
	}
	item := taskNotification{
		ID:        h.notifySeq,
		SessionID: sid,
		Title:     title,
		Status:    status,
		Error:     trimNotifyError(errText),
		At:        time.Now().UnixMilli(),
	}
	h.notifications = append(h.notifications, item)
	if len(h.notifications) > maxTaskNotifications {
		h.notifications = h.notifications[len(h.notifications)-maxTaskNotifications:]
	}
	_ = kernel.WriteJSONAtomic(h.notifyPath, notifyFile{Latest: h.notifySeq, Items: h.notifications}, 0o600)
	for sub := range h.notifySubs {
		select {
		case sub.ch <- item:
		default:
		}
	}
}

func (h *ChatHub) listNotifications(since int64, hasSince bool) ([]taskNotification, int64) {
	h.mu.Lock()
	defer h.mu.Unlock()
	out := []taskNotification{}
	if hasSince {
		for _, item := range h.notifications {
			if item.ID > since {
				out = append(out, item)
			}
		}
	}
	return out, h.notifySeq
}

func (h *ChatHub) subscribeNotify(since *int64) (*notifySub, []taskNotification) {
	h.mu.Lock()
	defer h.mu.Unlock()
	sub := &notifySub{ch: make(chan taskNotification, 64)}
	h.notifySubs[sub] = struct{}{}
	replay := []taskNotification{}
	if since != nil {
		for _, item := range h.notifications {
			if item.ID > *since {
				replay = append(replay, item)
			}
		}
	}
	return sub, replay
}

func (h *ChatHub) unsubscribeNotify(sub *notifySub) {
	h.mu.Lock()
	delete(h.notifySubs, sub)
	h.mu.Unlock()
}

func (h *ChatHub) markUserAbort(sid string) {
	h.mu.Lock()
	h.sess(sid).suppress = true
	h.mu.Unlock()
}

func (h *ChatHub) markQuiet(sid string) {
	h.mu.Lock()
	h.sess(sid).quiet = true
	h.mu.Unlock()
}

func (s *Service) handleTaskNotifications(w http.ResponseWriter, r *http.Request) {
	if s.chatHub == nil {
		gateway.OK(w, map[string]any{"notifications": []taskNotification{}, "latest": int64(0)})
		return
	}
	rawSince := strings.TrimSpace(r.URL.Query().Get("since"))
	hasSince := rawSince != ""
	var since int64
	if hasSince {
		parsed, err := strconv.ParseInt(rawSince, 10, 64)
		if err != nil {
			gateway.Fail(w, http.StatusBadRequest, "bad-request", "since 要是整数")
			return
		}
		since = parsed
	}
	items, latest := s.chatHub.listNotifications(since, hasSince)
	gateway.OK(w, map[string]any{"notifications": items, "latest": latest})
}

func (s *Service) handleTaskNotificationEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		http.Error(w, "streaming unsupported", http.StatusInternalServerError)
		return
	}
	if s.chatHub == nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "bridge-unavailable", "通知服务未启动")
		return
	}
	var since *int64
	if raw := strings.TrimSpace(r.URL.Query().Get("since")); raw != "" {
		if n, err := strconv.ParseInt(raw, 10, 64); err == nil {
			since = &n
		}
	}
	sub, replay := s.chatHub.subscribeNotify(since)
	defer s.chatHub.unsubscribeNotify(sub)

	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.WriteHeader(http.StatusOK)
	_, _ = fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()
	writeOne := func(item taskNotification) {
		raw, _ := json.Marshal(item)
		_, _ = fmt.Fprintf(w, "data: %s\n\n", raw)
		flusher.Flush()
	}
	for _, item := range replay {
		writeOne(item)
	}
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case item := <-sub.ch:
			writeOne(item)
		case <-ticker.C:
			_, _ = fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}
