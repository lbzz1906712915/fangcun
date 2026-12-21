package main

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/feature/bridge"
	"fangcun-guard/internal/feature/distill"
	"fangcun-guard/internal/feature/legacy"
)

type distillOps struct {
	legacy *legacy.Service
	bridge *bridge.Service
}

func (o *distillOps) call(op string, args map[string]any, timeout time.Duration) (any, error) {
	return o.legacy.DistillCall(op, args, timeout)
}

func (o *distillOps) ListSessions() ([]distill.Session, error) {
	payload, err := o.call("sessions", nil, 60*time.Second)
	if err != nil {
		return nil, err
	}
	raw, _ := json.Marshal(payload)
	var out []distill.Session
	if err := json.Unmarshal(raw, &out); err != nil {
		return nil, err
	}
	return out, nil
}

func (o *distillOps) Ledger() (map[string]distill.LedgerEntry, error) {
	payload, err := o.call("ledger", nil, 30*time.Second)
	if err != nil {
		return nil, err
	}
	raw, _ := json.Marshal(payload)
	var doc struct {
		Entries map[string]distill.LedgerEntry `json:"entries"`
	}
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil, err
	}
	if doc.Entries == nil {
		doc.Entries = map[string]distill.LedgerEntry{}
	}
	return doc.Entries, nil
}

func (o *distillOps) PruneLedger(liveKeys []string) (int, int, error) {
	payload, err := o.call("ledger_prune", map[string]any{"liveKeys": liveKeys}, 30*time.Second)
	if err != nil {
		return 0, 0, err
	}
	raw, _ := json.Marshal(payload)
	var res struct {
		Pruned int `json:"pruned"`
		Count  int `json:"count"`
	}
	if err := json.Unmarshal(raw, &res); err != nil {
		return 0, 0, err
	}
	return res.Pruned, res.Count, nil
}

func (o *distillOps) DeleteSession(sessionID, layout string) (bool, error) {
	if layout == "" || layout == "v2" {
		if o.bridge.DeleteSessionViaServe(sessionID) {
			return true, nil
		}
	}
	payload, err := o.call("delete", map[string]any{"sessionId": sessionID}, 30*time.Second)
	if err != nil {
		return false, err
	}
	raw, _ := json.Marshal(payload)
	var res struct {
		Deleted bool `json:"deleted"`
	}
	if err := json.Unmarshal(raw, &res); err != nil {
		return false, err
	}
	return res.Deleted, nil
}

func (o *distillOps) LockedSessions() (map[string]bool, error) {
	payload, err := o.call("locks", nil, 30*time.Second)
	if err != nil {
		return map[string]bool{}, err
	}
	raw, _ := json.Marshal(payload)
	var list []string
	if err := json.Unmarshal(raw, &list); err != nil {
		return map[string]bool{}, err
	}
	out := map[string]bool{}
	for _, sid := range list {
		if strings.TrimSpace(sid) != "" {
			out[sid] = true
		}
	}
	return out, nil
}

func (o *distillOps) BusySessions() (map[string]bool, error) {
	return o.bridge.ActiveSessions(), nil
}

func (o *distillOps) UpdatedMemoryToday() ([]string, error) {
	payload, err := o.call("updated_on", nil, 30*time.Second)
	if err != nil {
		return nil, err
	}
	raw, _ := json.Marshal(payload)
	var list []string
	if err := json.Unmarshal(raw, &list); err != nil {
		return nil, err
	}
	return list, nil
}

func (o *distillOps) OpenDedicated(prompt, provider, model string) (string, error) {
	return o.bridge.OpenDedicatedSession(prompt, provider, model)
}

func (o *distillOps) WaitTurn(ctx context.Context, sessionID string) (bool, string) {
	return o.bridge.WaitTurn(ctx, sessionID)
}

func (o *distillOps) AbortSession(sessionID string) {
	o.bridge.AbortSession(sessionID)
}

func distillAIRoot() string {
	for _, k := range []string{"FANGCUN_AI_ROOT", "GUARD_AI_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Project")
}
