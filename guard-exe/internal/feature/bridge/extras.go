package bridge

import (
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
)

func (s *Service) handleInbox(w http.ResponseWriter, r *http.Request) {
	sid := strings.TrimSpace(r.URL.Query().Get("id"))
	if sid == "" {
		gateway.OK(w, map[string]any{"sessionId": "", "items": []any{}})
		return
	}
	code, raw, err := s.call(http.MethodGet, "/session/"+url.PathEscape(sid)+"/inbox", nil, 8*time.Second)
	if err != nil || code >= 400 {
		gateway.OK(w, map[string]any{"sessionId": sid, "items": []any{}})
		return
	}
	rows := unwrapData(raw)
	list, _ := rows.([]any)
	if list == nil {
		list = []any{}
	}
	gateway.OK(w, map[string]any{"sessionId": sid, "items": list})
}

func (s *Service) handleInboxRemove(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	sid := strVal(body, "sessionId")
	iid := strVal(body, "id")
	if sid == "" || iid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 sessionId 或 id")
		return
	}
	code, _, err := s.call(http.MethodDelete, "/session/"+url.PathEscape(sid)+"/inbox/"+url.PathEscape(iid), nil, 12*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "inbox-remove-failed", "撤销排队消息失败")
		return
	}
	gateway.OK(w, map[string]any{"removed": true, "sessionId": sid, "id": iid})
}

// wakeQueued 把收件箱里最早的一条排队用户消息改成 steer，唤醒因打断而停下的会话；
// 其余排队消息会在这一轮结束后照常按序投递。箱里没有排队消息就什么都不做。
func (s *Service) wakeQueued(sid string) {
	code, raw, err := s.call(http.MethodGet, "/session/"+url.PathEscape(sid)+"/inbox", nil, 5*time.Second)
	if err != nil || code >= 400 {
		return
	}
	list, _ := unwrapData(raw).([]any)
	for _, row := range list {
		m, _ := row.(map[string]any)
		if m == nil || strVal(m, "type") != "user" || strVal(m, "delivery") != "queue" {
			continue
		}
		iid := strVal(m, "id")
		if iid == "" {
			continue
		}
		payload, _ := json.Marshal(map[string]any{"delivery": "steer"})
		_, _, _ = s.call(http.MethodPatch, "/session/"+url.PathEscape(sid)+"/inbox/"+url.PathEscape(iid), payload, 8*time.Second)
		return
	}
}

func (s *Service) handleQuestionReply(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON")
		return
	}
	rid := strVal(body, "requestID", "requestId")
	if rid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 requestID")
		return
	}
	// OpenCode v2 的提问是表单：按 fieldKey 交卷（多选交数组、单选交字符串），
	// App 给的仍是按题序的 answers，这里查登记（必要时现查 /api/form）翻译过去。
	form := s.resolveQuestionForm(rid)
	if form == nil {
		gateway.Fail(w, http.StatusBadGateway, "question-failed", "提问 "+rid+" 已过期或已处理，请重试本轮")
		return
	}
	payload, _ := json.Marshal(map[string]any{"answer": formAnswerPayload(form, body["answers"])})
	code, raw, err := s.call(http.MethodPost,
		"/session/"+url.PathEscape(form.sessionID)+"/form/"+url.PathEscape(rid)+"/reply",
		payload, 8*time.Second)
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "question-failed", "回答提问失败: "+err.Error())
		return
	}
	if code < 200 || code >= 300 {
		// 404/409 说明这张表单在引擎侧已经结束，清掉本地登记与卡片，别让人反复点同一张死卡。
		if code == http.StatusNotFound || code == http.StatusConflict {
			s.settleQuestionForm(rid, "answered")
		}
		gateway.Fail(w, http.StatusBadGateway, "question-failed", "回答提问失败: "+opencodeErrorText(code, raw))
		return
	}
	s.settleQuestionForm(rid, "answered")
	gateway.OK(w, map[string]any{"requestID": rid, "replied": true})
}

func (s *Service) handleQuestionReject(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	rid := strVal(body, "requestID", "requestId")
	if rid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 requestID")
		return
	}
	form := s.resolveQuestionForm(rid)
	if form == nil {
		gateway.Fail(w, http.StatusBadGateway, "question-failed", "提问 "+rid+" 已过期或已处理，请重试本轮")
		return
	}
	// v2 的拒绝是撤回表单：DELETE /api/session/{sessionID}/form/{formID}
	code, raw, err := s.call(http.MethodDelete,
		"/session/"+url.PathEscape(form.sessionID)+"/form/"+url.PathEscape(rid), nil, 8*time.Second)
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "question-failed", "拒绝提问失败: "+err.Error())
		return
	}
	if code < 200 || code >= 300 {
		if code == http.StatusNotFound || code == http.StatusConflict {
			s.settleQuestionForm(rid, "rejected")
		}
		gateway.Fail(w, http.StatusBadGateway, "question-failed", "拒绝提问失败: "+opencodeErrorText(code, raw))
		return
	}
	s.settleQuestionForm(rid, "rejected")
	gateway.OK(w, map[string]any{"requestID": rid, "rejected": true})
}

func (s *Service) settleQuestionForm(rid, state string) {
	if s.chatHub != nil {
		s.chatHub.settleForm(rid, state)
	}
}

func (s *Service) handlePermissionReply(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON")
		return
	}
	sid := strVal(body, "sessionId")
	pid := strVal(body, "permissionID")
	choice := strings.ToLower(strVal(body, "response"))
	if choice == "" {
		choice = "once"
	}
	if sid == "" || pid == "" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "缺少 sessionId 或 permissionID")
		return
	}
	if choice != "once" && choice != "always" && choice != "reject" {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "response 只能是 once/always/reject")
		return
	}
	payload, _ := json.Marshal(map[string]any{"decision": choice})
	code, _, err := s.call(http.MethodPost,
		"/session/"+url.PathEscape(sid)+"/permission/"+url.PathEscape(pid)+"/reply", payload, 30*time.Second)
	if err != nil || code >= 400 {
		gateway.Fail(w, http.StatusBadGateway, "permission-failed", "应答权限失败")
		return
	}
	gateway.OK(w, map[string]any{"sessionID": sid, "permissionID": pid, "replied": true})
}
