package main

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/feature/archive"
	"fangcun-guard/internal/feature/bridge"
	"fangcun-guard/internal/feature/distill"
	"fangcun-guard/internal/feature/memory"
)

type distillOps struct {
	archive *archive.Service
	memory  *memory.Service
	bridge  *bridge.Service
}

func (o *distillOps) ListSessions() ([]distill.Session, error) {
	sessions, err := o.archive.ListSessions()
	if err != nil {
		return nil, err
	}
	out := make([]distill.Session, 0, len(sessions))
	for _, s := range sessions {
		out = append(out, distill.Session{
			ID: s.ID, Title: s.Title, Layout: s.Layout,
			CreatedAt: s.CreatedAt, UpdatedAt: s.UpdatedAt,
			TimeCreated: s.TimeCreated, TimeUpdated: s.TimeUpdated,
			MessageCount: s.MessageCount,
		})
	}
	return out, nil
}

func (o *distillOps) Ledger() (map[string]distill.LedgerEntry, error) {
	res, err := o.archive.LedgerGet()
	if err != nil {
		return nil, err
	}
	raw, _ := json.Marshal(res)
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
	res, err := o.archive.LedgerPrune(liveKeys)
	if err != nil {
		return 0, 0, err
	}
	raw, _ := json.Marshal(res)
	var out struct {
		Pruned int `json:"pruned"`
		Count  int `json:"count"`
	}
	if err := json.Unmarshal(raw, &out); err != nil {
		return 0, 0, err
	}
	return out.Pruned, out.Count, nil
}

func (o *distillOps) RemoveLedger(sessionIDs []string) (int, error) {
	removed := 0
	for _, sid := range sessionIDs {
		if _, err := o.archive.LedgerRemove(sid); err == nil {
			removed++
		}
	}
	return removed, nil
}

func (o *distillOps) DeleteSession(sessionID, layout string) (bool, error) {
	if layout == "" || layout == "v2" {
		if o.bridge.DeleteSessionViaServe(sessionID) {
			return true, nil
		}
	}
	res, err := o.archive.DeleteSession(sessionID)
	if err != nil {
		return false, err
	}
	deleted, _ := res["deleted"].(bool)
	return deleted, nil
}

func (o *distillOps) LockedSessions() (map[string]bool, error) {
	return o.bridge.LockedSessions(), nil
}

func (o *distillOps) BusySessions() (map[string]bool, error) {
	return o.bridge.ActiveSessions(), nil
}

func (o *distillOps) UpdatedMemoryToday() ([]string, error) {
	return o.memory.UpdatedOn(""), nil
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

var _ = time.Second
