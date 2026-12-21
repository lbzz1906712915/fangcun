package bridge

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strconv"
	"sync"
	"testing"
)

func sampleQuestionForm() map[string]any {
	return map[string]any{
		"id":        "frm_test_1",
		"sessionID": "ses_test_1",
		"metadata":  map[string]any{"kind": "question"},
		"fields": []any{
			map[string]any{
				"key": "q0", "title": "二进制存放位置", "description": "全部环境由方寸管理后，运行时文件放哪？",
				"type": "string", "custom": true,
				"options": []any{
					map[string]any{"value": "runtime", "label": "沿用 Project/assets/runtime（推荐）"},
					map[string]any{"value": "appbundle", "label": "全部收进 App 包 runtime"},
				},
			},
			map[string]any{
				"key": "q1", "title": "包含哪些环境", "description": "flutter、go 也要纳入管理吗？",
				"type": "multiselect", "custom": true,
				"options": []any{
					map[string]any{"value": "runtime10", "label": "只纳入 runtime.json 的 10 个"},
					map[string]any{"value": "extra3", "label": "把 flutter、go、camscanner 也一起纳入"},
				},
			},
		},
	}
}

func TestFormPayloadFromForm(t *testing.T) {
	rid, form, ok := parseQuestionForm(sampleQuestionForm())
	if !ok || rid != "frm_test_1" || form.sessionID != "ses_test_1" {
		t.Fatalf("parseQuestionForm: ok=%v rid=%q form=%+v", ok, rid, form)
	}
	if len(form.fields) != 2 || form.fields[0].multiple || !form.fields[1].multiple {
		t.Fatalf("fields not parsed correctly: %+v", form.fields)
	}
	qs := questionPayloadFromForm(sampleQuestionForm())
	if len(qs) != 2 {
		t.Fatalf("want 2 questions, got %d", len(qs))
	}
	first := chatMap(qs[0])
	if got := chatString(first, "question"); got != "全部环境由方寸管理后，运行时文件放哪？" {
		t.Fatalf("question text = %q", got)
	}
	if opts := chatSlice(first["options"]); len(opts) != 2 || opts[0] != "沿用 Project/assets/runtime（推荐）" {
		t.Fatalf("labels = %#v", opts)
	}
	if chatMap(qs[1])["multiple"] != true {
		t.Fatalf("second question should be multiple")
	}
}

func TestFormAnswerPayloadMapsLabelToValue(t *testing.T) {
	_, form, _ := parseQuestionForm(sampleQuestionForm())
	answers := []any{
		[]any{"沿用 Project/assets/runtime（推荐）"},
		[]any{"只纳入 runtime.json 的 10 个", "自定义补充"},
	}
	got := formAnswerPayload(form, answers)
	if got["q0"] != "runtime" {
		t.Fatalf("q0 = %#v, want runtime", got["q0"])
	}
	arr, ok := got["q1"].([]string)
	if !ok || len(arr) != 2 || arr[0] != "runtime10" || arr[1] != "自定义补充" {
		t.Fatalf("q1 = %#v", got["q1"])
	}

	// 也接受直接回传 value；空答案按单选空串、多选空数组交回。
	got = formAnswerPayload(form, []any{[]any{"appbundle"}, []any{}})
	if got["q0"] != "appbundle" {
		t.Fatalf("q0 by value = %#v", got["q0"])
	}
	if arr, ok := got["q1"].([]string); !ok || len(arr) != 0 {
		t.Fatalf("q1 empty = %#v", got["q1"])
	}
	got = formAnswerPayload(form, []any{[]any{}, []any{}})
	if got["q0"] != "" {
		t.Fatalf("q0 empty = %#v", got["q0"])
	}
}

func TestFormLifecycleClearsPending(t *testing.T) {
	h := newChatHub(&Service{})
	raw, _ := json.Marshal(map[string]any{
		"type": "form.created",
		"data": map[string]any{"form": sampleQuestionForm()},
	})
	var doc map[string]any
	_ = json.Unmarshal(raw, &doc)
	h.handleRaw(doc)

	if h.lookupForm("frm_test_1") == nil {
		t.Fatalf("form not registered on form.created")
	}
	snap := h.snapshot()
	if pending, ok := snap["pending"].([]map[string]any); !ok || len(pending) != 1 {
		t.Fatalf("pending after created = %#v", snap["pending"])
	}

	h.handleRaw(map[string]any{
		"type": "form.replied",
		"data": map[string]any{"id": "frm_test_1", "sessionID": "ses_test_1", "answer": map[string]any{"q0": "runtime"}},
	})
	if h.lookupForm("frm_test_1") != nil {
		t.Fatalf("form still registered after form.replied")
	}
	snap = h.snapshot()
	if pending, ok := snap["pending"].([]map[string]any); !ok || len(pending) != 0 {
		t.Fatalf("pending after replied = %#v", snap["pending"])
	}
}

func TestSyncPendingFormsReconciles(t *testing.T) {
	var mu sync.Mutex
	forms := []any{sampleQuestionForm()}
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/api/form" {
			http.NotFound(w, r)
			return
		}
		mu.Lock()
		list := forms
		mu.Unlock()
		_ = json.NewEncoder(w).Encode(map[string]any{"location": map[string]any{}, "data": list})
	}))
	defer ts.Close()
	u, _ := url.Parse(ts.URL)
	port, _ := strconv.Atoi(u.Port())
	svc := &Service{port: port, password: "pw"}
	svc.chatHub = newChatHub(svc)
	h := svc.chatHub

	sub, _, _ := h.subscribe(nil)
	defer h.unsubscribe(sub)

	h.syncPendingForms()
	if h.lookupForm("frm_test_1") == nil {
		t.Fatalf("sync did not register pending form")
	}
	select {
	case ev := <-sub.ch:
		if ev["type"] != "question" || ev["state"] != "asked" || ev["requestId"] != "frm_test_1" {
			t.Fatalf("unexpected first event: %#v", ev)
		}
	default:
		t.Fatalf("no asked event broadcast")
	}

	// 引擎侧已处理：再同步要移除登记与待答，并通知端上撤卡。
	mu.Lock()
	forms = []any{}
	mu.Unlock()
	h.syncPendingForms()
	if h.lookupForm("frm_test_1") != nil {
		t.Fatalf("stale form still registered after sync")
	}
	if pending, ok := h.snapshot()["pending"].([]map[string]any); !ok || len(pending) != 0 {
		t.Fatalf("pending not cleared after sync: %#v", pending)
	}
	select {
	case ev := <-sub.ch:
		if ev["type"] != "question" || ev["requestId"] != "frm_test_1" || ev["state"] == "asked" {
			t.Fatalf("unexpected settle event: %#v", ev)
		}
	default:
		t.Fatalf("no settle event broadcast")
	}
}

func TestOpencodeErrorText(t *testing.T) {
	if got := opencodeErrorText(400, []byte(`{"_tag":"FormInvalidAnswerError","message":"q0 is required"}`)); got != "FormInvalidAnswerError: q0 is required" {
		t.Fatalf("got %q", got)
	}
	if got := opencodeErrorText(500, nil); got != "HTTP 500" {
		t.Fatalf("got %q", got)
	}
	if got := opencodeErrorText(500, []byte("   ")); got != "HTTP 500" {
		t.Fatalf("got %q", got)
	}
}
