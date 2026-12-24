package bridge

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// OpenDedicatedSession 是给夜间提炼用的最小入口：建空会话、落模型、发提示词。
// 与用户聊天页当前选中的模型无关。
func (s *Service) OpenDedicatedSession(text, provider, model string) (string, error) {
	if err := s.ensureReady(); err != nil {
		return "", err
	}
	code, raw, err := s.call(http.MethodPost, "/api/session", []byte("{}"), 30*time.Second)
	if err != nil || code >= 400 {
		return "", errors.New("专用会话创建失败")
	}
	sid := ""
	if m, ok := unwrapData(raw).(map[string]any); ok {
		sid = strVal(m, "id")
	}
	if sid == "" {
		return "", errors.New("专用会话创建失败（未返回 sessionId）")
	}
	if s.chatHub != nil {
		s.chatHub.markQuiet(sid)
	}
	if provider != "" && model != "" {
		_, ref := normalizePromptModel(provider, model, "")
		payload, _ := json.Marshal(map[string]any{"model": ref})
		code, _, err = s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/model", payload, 30*time.Second)
		if err != nil || code >= 400 {
			s.DeleteSessionViaServe(sid)
			return "", errors.New("设置专用会话模型失败")
		}
	}
	payload, _ := json.Marshal(map[string]any{"text": text})
	code, _, err = s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/prompt", payload, 30*time.Second)
	if err != nil || code >= 400 {
		s.DeleteSessionViaServe(sid)
		return "", errors.New("专用会话发送提示词失败")
	}
	return sid, nil
}

// WaitTurn 等待专用会话收尾：serve 事件流里的 idle/error 优先，事件静默时轮询会话状态兜底。
func (s *Service) WaitTurn(ctx context.Context, sid string) (bool, string) {
	events := make(chan string, 8)
	go s.watchSessionEvents(ctx, sid, events)
	ticker := time.NewTicker(2 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			if errors.Is(ctx.Err(), context.DeadlineExceeded) {
				return false, "等待超时"
			}
			return false, "等待取消"
		case kind := <-events:
			if kind == "idle" {
				return true, "session.idle"
			}
			if kind == "error" {
				return false, "session.error"
			}
		case <-ticker.C:
			if ok, finished := s.turnFinished(sid); finished {
				if ok {
					return true, "serve 状态确认收尾"
				}
				return false, "session.error"
			}
		}
	}
}

func (s *Service) watchSessionEvents(ctx context.Context, sid string, events chan<- string) {
	for {
		if ctx.Err() != nil {
			return
		}
		req, err := http.NewRequestWithContext(ctx, http.MethodGet,
			fmt.Sprintf("http://127.0.0.1:%d/api/event", s.port), nil)
		if err != nil {
			return
		}
		req.SetBasicAuth("opencode", s.password)
		resp, err := (&http.Client{}).Do(req)
		if err != nil {
			if !sleepCtx(ctx, 2*time.Second) {
				return
			}
			continue
		}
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
			typ := strVal(raw, "type")
			props := mapVal(raw, "properties")
			if props == nil {
				props = mapVal(raw, "data")
			}
			if strVal(props, "sessionID", "sessionId") != sid {
				continue
			}
			switch typ {
			case "session.idle", "session.execution.succeeded":
				select {
				case events <- "idle":
				default:
				}
			case "session.error", "session.execution.failed":
				select {
				case events <- "error":
				default:
				}
			case "session.status":
				switch strVal(mapVal(props, "status"), "type") {
				case "idle":
					select {
					case events <- "idle":
					default:
					}
				case "error":
					select {
					case events <- "error":
					default:
					}
				}
			}
		}
		resp.Body.Close()
		if !sleepCtx(ctx, 2*time.Second) {
			return
		}
	}
}

func sleepCtx(ctx context.Context, d time.Duration) bool {
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-t.C:
		return true
	}
}

func (s *Service) turnFinished(sid string) (ok bool, finished bool) {
	code, raw, err := s.call(http.MethodGet, "/api/session/"+url.PathEscape(sid), nil, 3*time.Second)
	if err != nil || code != http.StatusOK {
		return false, false
	}
	info, _ := unwrapData(raw).(map[string]any)
	if info == nil {
		return false, false
	}
	if outcome := strVal(info, "outcome"); outcome != "" {
		switch strings.ToLower(outcome) {
		case "succeeded", "success", "completed":
			return true, true
		case "failed", "error", "cancelled", "interrupted", "aborted":
			return false, true
		}
	}
	tm := mapVal(info, "time")
	if tm == nil {
		return false, false
	}
	busy := int64(numVal(tm["busy"]))
	idle := int64(numVal(tm["idle"]))
	if idle > 0 && (busy == 0 || busy <= idle) {
		return true, true
	}
	return false, false
}

func (s *Service) AbortSession(sid string) {
	sid = strings.TrimSpace(sid)
	if sid == "" {
		return
	}
	_, _, _ = s.call(http.MethodPost, "/api/session/"+url.PathEscape(sid)+"/interrupt", []byte("{}"), 5*time.Second)
}

func (s *Service) DeleteSessionViaServe(sid string) bool {
	sid = strings.TrimSpace(sid)
	if sid == "" {
		return false
	}
	code, _, err := s.call(http.MethodDelete, "/api/session/"+url.PathEscape(sid), nil, 15*time.Second)
	return err == nil && code < 400
}

// ActiveSessions 返回当前仍在跑的会话 id：serve 会话信息里 busy 晚于 idle 就是在跑。
func (s *Service) ActiveSessions() map[string]bool {
	out := map[string]bool{}
	code, raw, err := s.call(http.MethodGet, "/api/session", nil, 5*time.Second)
	if err != nil || code != http.StatusOK {
		return out
	}
	for _, item := range sliceVal(unwrapData(raw)) {
		m, _ := item.(map[string]any)
		if m == nil {
			continue
		}
		sid := strVal(m, "id")
		if sid == "" {
			continue
		}
		tm := mapVal(m, "time")
		if tm == nil {
			continue
		}
		busy := int64(numVal(tm["busy"]))
		idle := int64(numVal(tm["idle"]))
		if busy > 0 && busy > idle {
			out[sid] = true
		}
	}
	return out
}
