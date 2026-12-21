package bridge

import (
	"encoding/json"
	"net/http"
	"strconv"
	"strings"
	"time"
)

// OpenCode v2 的提问是表单（form）：字段有 key、type（string / multiselect）、options（value + label）。
// App 端契约仍是旧版按题序的 answers，这里负责两边的翻译与登记。

func isMultiField(f map[string]any) bool {
	t := strings.ToLower(chatString(f, "type"))
	if t == "multiselect" || t == "multiple" {
		return true
	}
	b, _ := f["multiple"].(bool)
	return b
}

func formFieldFromMap(f map[string]any) formField {
	ff := formField{
		key:         chatString(f, "key"),
		multiple:    isMultiField(f),
		custom:      f["custom"] == true,
		optionValue: map[string]string{},
	}
	for _, o := range chatSlice(f["options"]) {
		switch x := o.(type) {
		case map[string]any:
			label := chatString(x, "label")
			value := chatString(x, "value")
			if value == "" {
				value = label
			}
			if value == "" {
				continue
			}
			if label != "" {
				ff.optionValue[label] = value
			}
			ff.optionValue[value] = value
		case string:
			if s := strings.TrimSpace(x); s != "" {
				ff.optionValue[s] = s
			}
		}
	}
	return ff
}

// parseQuestionForm 只认 metadata.kind == "question" 的表单。
func parseQuestionForm(form map[string]any) (string, *questionForm, bool) {
	if len(form) == 0 {
		return "", nil, false
	}
	if chatString(chatMap(form["metadata"]), "kind") != "question" {
		return "", nil, false
	}
	rid := chatString(form, "id", "requestID")
	sid := chatString(form, "sessionID")
	if rid == "" || sid == "" {
		return "", nil, false
	}
	qf := &questionForm{sessionID: sid}
	for _, it := range chatSlice(form["fields"]) {
		qf.fields = append(qf.fields, formFieldFromMap(chatMap(it)))
	}
	return rid, qf, true
}

// questionPayloadFromForm 把表单字段翻成 App 认识的题目数组。
func questionPayloadFromForm(form map[string]any) []any {
	fields := chatSlice(form["fields"])
	questions := make([]any, 0, len(fields))
	for _, it := range fields {
		f := chatMap(it)
		options := []any{}
		for _, o := range chatSlice(f["options"]) {
			switch x := o.(type) {
			case map[string]any:
				if label := chatString(x, "label", "value"); label != "" {
					options = append(options, label)
				}
			case string:
				if s := strings.TrimSpace(x); s != "" {
					options = append(options, s)
				}
			}
		}
		questions = append(questions, map[string]any{
			"header":   chatString(f, "title"),
			"question": chatString(f, "description", "title"),
			"key":      chatString(f, "key"),
			"multiple": isMultiField(f),
			"custom":   f["custom"] == true,
			"options":  options,
		})
	}
	return questions
}

// formAnswerPayload：旧契约按题序的 answers → v2 的 {fieldKey: 值}。
// v2 校验器：multiselect 必须交字符串数组，单选必须交字符串；选项要把展示 label 换回 value。
func formAnswerPayload(form *questionForm, answers any) map[string]any {
	out := map[string]any{}
	arr, _ := answers.([]any)
	if form == nil {
		return out
	}
	for i, field := range form.fields {
		if field.key == "" {
			continue
		}
		var raw []any
		if i < len(arr) {
			switch v := arr[i].(type) {
			case []any:
				raw = v
			case []string:
				for _, s := range v {
					raw = append(raw, s)
				}
			case nil:
			default:
				raw = []any{v}
			}
		}
		strs := make([]string, 0, len(raw))
		for _, v := range raw {
			if v == nil {
				continue
			}
			s, ok := v.(string)
			if !ok {
				b, _ := json.Marshal(v)
				s = string(b)
			}
			trimmed := strings.TrimSpace(s)
			if trimmed == "" {
				continue
			}
			if mapped, ok := field.optionValue[trimmed]; ok {
				s = mapped
			} else {
				s = trimmed
			}
			strs = append(strs, s)
		}
		if field.multiple {
			out[field.key] = strs
		} else if len(strs) > 0 {
			out[field.key] = strs[0]
		} else {
			out[field.key] = ""
		}
	}
	return out
}

// rememberFormLocked 在已持锁的路径里登记表单，供回答/拒绝时按字段 key 组包。
func (h *ChatHub) rememberFormLocked(form map[string]any) (string, *questionForm, []any, bool) {
	rid, qf, ok := parseQuestionForm(form)
	if !ok {
		return "", nil, nil, false
	}
	h.forms[rid] = qf
	return rid, qf, questionPayloadFromForm(form), true
}

func (h *ChatHub) lookupForm(rid string) *questionForm {
	h.mu.Lock()
	defer h.mu.Unlock()
	f := h.forms[rid]
	if f == nil {
		return nil
	}
	return &questionForm{sessionID: f.sessionID, fields: append([]formField(nil), f.fields...)}
}

// settleForm：回答/拒绝成功后立刻清掉登记与待答状态并通知端上，不依赖 form.replied 事件必达。
func (h *ChatHub) settleForm(rid, state string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	qf := h.forms[rid]
	delete(h.forms, rid)
	sid := ""
	if qf != nil {
		sid = qf.sessionID
	}
	if sid == "" {
		for s, st := range h.sessions {
			if _, ok := st.pending[rid]; ok {
				sid = s
				break
			}
		}
	}
	if sid == "" {
		return
	}
	had := false
	if st := h.sessions[sid]; st != nil {
		_, had = st.pending[rid]
	}
	if qf == nil && !had {
		return
	}
	h.emitQuestionLocked(sid, rid, nil, state)
}

// syncPendingForms：用 GET /api/form 对齐引擎此刻挂着的待答提问。
// 事件流重连/守护重启会错过 form.created 或 form.replied，光靠事件会让待答卡丢失或长期残留。
func (h *ChatHub) syncPendingForms() {
	if h.svc == nil {
		return
	}
	code, raw, err := h.svc.call(http.MethodGet, "/api/form", nil, 3*time.Second)
	if err != nil || code < 200 || code >= 300 {
		return
	}
	list, ok := unwrapData(raw).([]any)
	if !ok {
		return
	}
	type pendingForm struct {
		rid       string
		form      *questionForm
		questions []any
	}
	found := make([]pendingForm, 0, len(list))
	seen := map[string]bool{}
	for _, item := range list {
		form, ok := item.(map[string]any)
		if !ok {
			continue
		}
		rid, qf, ok := parseQuestionForm(form)
		if !ok {
			continue
		}
		seen[rid] = true
		found = append(found, pendingForm{rid: rid, form: qf, questions: questionPayloadFromForm(form)})
	}

	h.mu.Lock()
	defer h.mu.Unlock()
	h.formsSynced = true
	// 引擎上已经不存在的先清掉；若端上还挂着卡，补一条终态把它撤掉。
	for rid, qf := range h.forms {
		if seen[rid] {
			continue
		}
		delete(h.forms, rid)
		if st := h.sessions[qf.sessionID]; st != nil {
			if _, had := st.pending[rid]; had {
				h.emitQuestionLocked(qf.sessionID, rid, nil, "answered")
			}
		}
	}
	// 引擎上挂着的补登记；已经展示过的不重复广播。
	for _, p := range found {
		h.forms[p.rid] = p.form
		st := h.sess(p.form.sessionID)
		if _, had := st.pending[p.rid]; had {
			st.pending[p.rid] = map[string]any{
				"requestId": p.rid, "sessionId": p.form.sessionID, "questions": p.questions,
			}
			continue
		}
		h.emitQuestionLocked(p.form.sessionID, p.rid, p.questions, "asked")
	}
}

func (h *ChatHub) ensureFormsSynced() {
	h.mu.Lock()
	synced := h.formsSynced
	h.mu.Unlock()
	if !synced {
		h.syncPendingForms()
	}
}

func (s *Service) resolveQuestionForm(rid string) *questionForm {
	if s.chatHub == nil {
		return nil
	}
	if f := s.chatHub.lookupForm(rid); f != nil {
		return f
	}
	// 守护重启后错过了 form.created：现查引擎的待答表单补登记。
	s.chatHub.syncPendingForms()
	return s.chatHub.lookupForm(rid)
}

// opencodeErrorText 把引擎错误体压成一句人能看懂的文案。
func opencodeErrorText(code int, raw []byte) string {
	text := strings.TrimSpace(string(raw))
	if text != "" {
		var doc map[string]any
		if json.Unmarshal(raw, &doc) == nil {
			tag := strVal(doc, "_tag", "error")
			msg := strVal(doc, "message")
			if msg != "" {
				if tag != "" && tag != msg {
					return tag + ": " + msg
				}
				return msg
			}
			if tag != "" {
				return tag
			}
		}
		if r := []rune(text); len(r) > 200 {
			return string(r[:200]) + "…"
		}
		return text
	}
	return "HTTP " + strconv.Itoa(code)
}
