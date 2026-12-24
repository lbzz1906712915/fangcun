package bridge

import (
	"testing"

	"fangcun-guard/internal/kernel"
)

func testNotifyHub(t *testing.T) *ChatHub {
	t.Helper()
	svc := &Service{paths: kernel.Paths{StateDir: t.TempDir()}}
	return newChatHub(svc)
}

func rawEv(kind string, props map[string]any) map[string]any {
	return map[string]any{"type": kind, "data": props}
}

func TestTaskNotifyOncePerTurnAndPersist(t *testing.T) {
	h := testNotifyHub(t)
	h.handleRaw(rawEv("session.created", map[string]any{"sessionID": "s1", "title": "修一下通知"}))
	h.handleRaw(rawEv("session.execution.started", map[string]any{"sessionID": "s1"}))
	h.handleRaw(rawEv("session.execution.succeeded", map[string]any{"sessionID": "s1"}))
	h.handleRaw(rawEv("session.status", map[string]any{"sessionID": "s1", "status": map[string]any{"type": "idle"}}))
	h.handleRaw(rawEv("session.idle", map[string]any{"sessionID": "s1"}))

	items, latest := h.listNotifications(0, true)
	if len(items) != 1 || latest != 1 {
		t.Fatalf("want one notification, got %d latest=%d", len(items), latest)
	}
	if items[0].Status != "succeeded" || items[0].Title != "修一下通知" || items[0].SessionID != "s1" {
		t.Fatalf("unexpected notification: %+v", items[0])
	}
	reloaded := newChatHub(&Service{paths: kernel.Paths{StateDir: h.svc.paths.StateDir}})
	again, rlatest := reloaded.listNotifications(0, true)
	if len(again) != 1 || rlatest != 1 || again[0].ID != 1 {
		t.Fatalf("persistence lost: %+v latest=%d", again, rlatest)
	}
}

func TestTaskNotifySilencesSubFuseAbortAndDistill(t *testing.T) {
	cases := []struct {
		name string
		run  func(h *ChatHub)
	}{
		{
			name: "subagent",
			run: func(h *ChatHub) {
				h.handleRaw(rawEv("session.created", map[string]any{"sessionID": "sub", "parentID": "main"}))
				h.handleRaw(rawEv("session.execution.started", map[string]any{"sessionID": "sub"}))
				h.handleRaw(rawEv("session.execution.succeeded", map[string]any{"sessionID": "sub"}))
			},
		},
		{
			name: "user abort",
			run: func(h *ChatHub) {
				h.handleRaw(rawEv("session.created", map[string]any{"sessionID": "s1"}))
				h.handleRaw(rawEv("session.execution.started", map[string]any{"sessionID": "s1"}))
				h.markUserAbort("s1")
				h.handleRaw(rawEv("session.execution.succeeded", map[string]any{"sessionID": "s1"}))
			},
		},
		{
			name: "fuse",
			run: func(h *ChatHub) {
				h.handleRaw(rawEv("session.created", map[string]any{"sessionID": "s1"}))
				h.handleRaw(rawEv("session.execution.started", map[string]any{"sessionID": "s1"}))
				h.handleRaw(rawEv("session.tool.failed", map[string]any{
					"sessionID": "s1", "id": "t1",
					"error": map[string]any{"message": "[执行熔断] 本轮 shell 已调用太多次"},
				}))
				h.handleRaw(rawEv("session.execution.succeeded", map[string]any{"sessionID": "s1"}))
			},
		},
		{
			name: "distill",
			run: func(h *ChatHub) {
				h.handleRaw(rawEv("session.created", map[string]any{"sessionID": "d1"}))
				h.markQuiet("d1")
				h.handleRaw(rawEv("session.execution.started", map[string]any{"sessionID": "d1"}))
				h.handleRaw(rawEv("session.execution.succeeded", map[string]any{"sessionID": "d1"}))
			},
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			h := testNotifyHub(t)
			tc.run(h)
			if items, _ := h.listNotifications(0, true); len(items) != 0 {
				t.Fatalf("want silence, got %+v", items)
			}
		})
	}
}

func TestTaskNotifyFailedAndSince(t *testing.T) {
	h := testNotifyHub(t)
	h.handleRaw(rawEv("session.created", map[string]any{"sessionID": "s1", "title": "会失败的会话"}))
	h.handleRaw(rawEv("session.execution.started", map[string]any{"sessionID": "s1"}))
	h.handleRaw(rawEv("session.execution.failed", map[string]any{
		"sessionID": "s1", "error": map[string]any{"message": "模型额度用完了"},
	}))
	h.handleRaw(rawEv("session.created", map[string]any{"sessionID": "s2", "title": "成功的会话"}))
	h.handleRaw(rawEv("session.execution.started", map[string]any{"sessionID": "s2"}))
	h.handleRaw(rawEv("session.execution.succeeded", map[string]any{"sessionID": "s2"}))

	all, latest := h.listNotifications(0, true)
	if len(all) != 2 || latest != 2 || all[0].Status != "failed" || all[0].Error == "" {
		t.Fatalf("unexpected list: %+v latest=%d", all, latest)
	}
	tail, _ := h.listNotifications(1, true)
	if len(tail) != 1 || tail[0].ID != 2 || tail[0].Status != "succeeded" {
		t.Fatalf("since filter wrong: %+v", tail)
	}
	empty, latest := h.listNotifications(0, false)
	if len(empty) != 0 || latest != 2 {
		t.Fatalf("baseline query wrong: %+v latest=%d", empty, latest)
	}
}
