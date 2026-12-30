package distill

import (
	"context"
	"errors"
	"fmt"
	"sort"
	"strings"
	"testing"
	"time"
)

func daysAgo(n int) string {
	return time.Now().AddDate(0, 0, -n).Format("2006-01-02")
}

func sess(sid, day string) Session {
	return Session{
		ID: sid, Title: sid, Layout: "v2", MessageCount: 3,
		CreatedAt: day + "T10:00:00Z", UpdatedAt: day + "T11:00:00Z",
	}
}

func TestDaysOldCountsCalendarDays(t *testing.T) {
	today := time.Now()
	if got := daysOld(daysAgo(0), today); got != 0 {
		t.Fatalf("today got %d", got)
	}
	if got := daysOld(daysAgo(1), today); got != 1 {
		t.Fatalf("yesterday got %d", got)
	}
	if got := daysOld("not-a-date", today); got != 0 {
		t.Fatalf("bad day got %d", got)
	}
}

func TestSessionDayPrefersUpdated(t *testing.T) {
	s := Session{CreatedAt: "2026-12-01T10:00:00Z", UpdatedAt: "2026-12-03T09:00:00Z"}
	if got := sessionDay(s); got != "2026-12-03" {
		t.Fatalf("got %s", got)
	}
}

func TestPromptListsSessionIDsNotLedgerKeys(t *testing.T) {
	prompt := buildPrompt([]Session{{ID: "ses_abc123"}}, "http://127.0.0.1:8888", "技能正文")
	if !strings.Contains(prompt, "- ses_abc123") {
		t.Fatalf("missing session id line")
	}
	if strings.Contains(prompt, "opencode-ses-abc123") {
		t.Fatalf("should not leak ledger key")
	}
}

func TestDueDeleteOnlyAfterTwoDays(t *testing.T) {
	today := time.Now()
	sessions := []Session{
		sess("ses_today", daysAgo(0)), sess("ses_yday", daysAgo(1)),
		sess("ses_two", daysAgo(2)), sess("ses_old", daysAgo(3)),
	}
	ledger := map[string]LedgerEntry{}
	for _, s := range sessions {
		ledger[s.ID] = LedgerEntry{At: "x"}
	}
	due := dueDelete(sessions, ledger, today)
	got := []string{}
	for _, s := range due {
		got = append(got, s.ID)
	}
	sort.Strings(got)
	want := "ses_old,ses_two"
	if strings.Join(got, ",") != want {
		t.Fatalf("got %v want %s", got, want)
	}
}

func TestDueDeleteRequiresLedgerEntry(t *testing.T) {
	today := time.Now()
	if got := dueDelete([]Session{sess("ses_old", daysAgo(5))}, map[string]LedgerEntry{}, today); len(got) != 0 {
		t.Fatalf("got %v", got)
	}
}

func TestLedgerOlderThanSessionIsNotCovered(t *testing.T) {
	s := sess("ses_yday", daysAgo(1))
	s.UpdatedAt = daysAgo(1) + "T20:00:00Z"
	stale := map[string]LedgerEntry{"ses_yday": {At: daysAgo(1) + "T04:30:00Z"}}
	if ledgerCovered(s, stale) {
		t.Fatal("stale ledger should not cover session")
	}
	fresh := map[string]LedgerEntry{"ses_yday": {At: daysAgo(1) + "T21:00:00Z"}}
	if !ledgerCovered(s, fresh) {
		t.Fatal("fresh ledger should cover session")
	}
}

func TestLedgerCoveredComparesAcrossTimezones(t *testing.T) {
	updated := time.Date(2026, 12, 21, 21, 12, 1, 0, time.Local)
	s := Session{ID: "ses_tz", UpdatedAt: updated.Format("2006-01-02T15:04:05")}
	sameMoment := map[string]LedgerEntry{"ses_tz": {At: updated.UTC().Format(time.RFC3339)}}
	if !ledgerCovered(s, sameMoment) {
		t.Fatal("UTC ledger timestamp should cover local session timestamp at same instant")
	}
	stale := map[string]LedgerEntry{"ses_tz": {At: updated.Add(-time.Minute).UTC().Format(time.RFC3339)}}
	if ledgerCovered(s, stale) {
		t.Fatal("earlier UTC ledger timestamp should not cover local session timestamp")
	}
}

type fakeOps struct {
	sessions        []Session
	ledgerEntries   map[string]LedgerEntry
	ledgerCalls     int
	deleted         []string
	aborted         []string
	openSpecs       []string
	openErrs        []error
	openCount       int
	turns           []bool
	turnDetails     []string
	waitHook        func(idx int, sid string)
	busy            map[string]bool
	locked          map[string]bool
	updated         []string
	liveCount       int
	deleteFail      bool
	deleteFalseGone bool
}

func (f *fakeOps) ListSessions() ([]Session, error) { return f.sessions, nil }

func (f *fakeOps) Ledger() (map[string]LedgerEntry, error) {
	f.ledgerCalls++
	out := map[string]LedgerEntry{}
	for k, v := range f.ledgerEntries {
		out[k] = v
	}
	return out, nil
}

func (f *fakeOps) PruneLedger(liveKeys []string) (int, int, error) {
	return 0, len(f.ledgerEntries), nil
}

func (f *fakeOps) RemoveLedger(sessionIDs []string) (int, error) {
	removed := 0
	for _, sid := range sessionIDs {
		if _, ok := f.ledgerEntries[LedgerKey(sid)]; ok {
			delete(f.ledgerEntries, LedgerKey(sid))
			removed++
		}
	}
	return removed, nil
}

func (f *fakeOps) DeleteSession(sessionID, layout string) (bool, error) {
	f.deleted = append(f.deleted, sessionID)
	if f.deleteFail {
		if f.deleteFalseGone {
			kept := f.sessions[:0]
			for _, s := range f.sessions {
				if s.ID != sessionID {
					kept = append(kept, s)
				}
			}
			f.sessions = kept
		}
		return false, errors.New("delete failed")
	}
	return true, nil
}

func (f *fakeOps) LockedSessions() (map[string]bool, error) {
	if f.locked == nil {
		return map[string]bool{}, nil
	}
	return f.locked, nil
}

func (f *fakeOps) BusySessions() (map[string]bool, error) {
	if f.busy == nil {
		return map[string]bool{}, nil
	}
	return f.busy, nil
}

func (f *fakeOps) UpdatedMemoryToday() ([]string, error) { return f.updated, nil }

func (f *fakeOps) CurrentMemoryCount() (int, error) { return f.liveCount, nil }

func (f *fakeOps) OpenDedicated(prompt, provider, model string) (string, error) {
	idx := f.openCount
	spec := provider + "/" + model
	f.openSpecs = append(f.openSpecs, spec)
	if idx < len(f.openErrs) && f.openErrs[idx] != nil {
		f.openCount++
		return "", f.openErrs[idx]
	}
	f.openCount++
	return fmt.Sprintf("ses_ded%d", idx+1), nil
}

func (f *fakeOps) WaitTurn(ctx context.Context, sessionID string) (bool, string) {
	idx := f.openCount - 1
	if f.waitHook != nil {
		f.waitHook(idx, sessionID)
	}
	ok := false
	if idx < len(f.turns) {
		ok = f.turns[idx]
	}
	detail := "session.idle"
	if !ok {
		detail = "session.error"
	}
	if idx < len(f.turnDetails) && f.turnDetails[idx] != "" {
		detail = f.turnDetails[idx]
	}
	return ok, detail
}

func (f *fakeOps) AbortSession(sessionID string) { f.aborted = append(f.aborted, sessionID) }

func newTestEngine(ops *fakeOps) (*Engine, time.Time) {
	today := time.Now()
	return New(ops, Config{Now: func() time.Time { return today }, Models: []string{"a/x"}, SkillBody: "skill"}), today
}

func TestTodayIsNeverDistilled(t *testing.T) {
	ops := &fakeOps{sessions: []Session{sess("ses_today", daysAgo(0))}, liveCount: 7}
	engine, _ := newTestEngine(ops)
	ok, result := engine.RunOnce(context.Background())
	if !ok {
		t.Fatalf("should be ok: %s", result)
	}
	if strings.Count(result, "今天的会话留到明晚") != 1 || !strings.Contains(result, "落档 0 条记忆") ||
		!strings.Contains(result, "精炼 0 条") || !strings.Contains(result, "当前记忆 7 条") {
		t.Fatalf("unexpected result: %s", result)
	}
	if len(ops.openSpecs) != 0 {
		t.Fatalf("should not open dedicated session: %v", ops.openSpecs)
	}
}

func TestYesterdayIsDistilledButKeptOneMoreDay(t *testing.T) {
	yday := sess("ses_yday", daysAgo(1))
	ops := &fakeOps{
		sessions:  []Session{yday},
		turns:     []bool{true},
		updated:   []string{"a.md"},
		liveCount: 42,
	}
	ops.waitHook = func(idx int, sid string) {
		ops.ledgerEntries = map[string]LedgerEntry{LedgerKey("ses_yday"): {At: daysAgo(0) + "T04:00:00Z"}}
	}
	engine, _ := newTestEngine(ops)
	ok, result := engine.RunOnce(context.Background())
	if !ok {
		t.Fatalf("should be ok: %s", result)
	}
	for _, sid := range ops.deleted {
		if sid == "ses_yday" {
			t.Fatalf("yesterday must not be deleted: %v", ops.deleted)
		}
	}
	if !strings.Contains(result, "精炼 1 条") || !strings.Contains(result, "落档 1 条记忆") ||
		!strings.Contains(result, "当前记忆 42 条") || !strings.Contains(result, "原文明晚进归档") {
		t.Fatalf("unexpected result: %s", result)
	}
}

func TestLeftoverFromLastNightIsCleanedEvenWithoutNewWork(t *testing.T) {
	old := sess("ses_old", daysAgo(3))
	ops := &fakeOps{
		sessions:      []Session{old},
		ledgerEntries: map[string]LedgerEntry{LedgerKey("ses_old"): {At: daysAgo(1) + "T04:00:00Z"}},
	}
	engine, _ := newTestEngine(ops)
	ok, result := engine.RunOnce(context.Background())
	if !ok {
		t.Fatalf("should be ok: %s", result)
	}
	if len(ops.deleted) != 1 || ops.deleted[0] != "ses_old" {
		t.Fatalf("expected ses_old deleted, got %v", ops.deleted)
	}
	if !strings.Contains(result, "1 条会话已删除") {
		t.Fatalf("unexpected result: %s", result)
	}
}

func TestPendingSessionKeepsSource(t *testing.T) {
	yday := sess("ses_yday", daysAgo(1))
	ops := &fakeOps{sessions: []Session{yday}, turns: []bool{true}}
	engine, _ := newTestEngine(ops)
	ok, result := engine.RunOnce(context.Background())
	if ok {
		t.Fatalf("should report incomplete: %s", result)
	}
	for _, sid := range ops.deleted {
		if sid == "ses_yday" {
			t.Fatalf("pending session must be kept: %v", ops.deleted)
		}
	}
	if !strings.Contains(result, "还没提炼完") {
		t.Fatalf("unexpected result: %s", result)
	}
}

func TestFallsBackWhenModelUnusable(t *testing.T) {
	yday := sess("ses_yday", daysAgo(1))
	ops := &fakeOps{sessions: []Session{yday}, turns: []bool{false, true}, updated: []string{"m.md"}}
	ops.waitHook = func(idx int, sid string) {
		if idx == 1 {
			ops.ledgerEntries = map[string]LedgerEntry{LedgerKey("ses_yday"): {At: daysAgo(0) + "T04:00:00Z"}}
		}
	}
	engine, _ := newTestEngine(ops)
	engine.cfg.Models = []string{"a/x", "b/y"}
	ok, result := engine.RunOnce(context.Background())
	if !ok {
		t.Fatalf("should be ok: %s", result)
	}
	if strings.Join(ops.openSpecs, ",") != "a/x,b/y" {
		t.Fatalf("models used %v", ops.openSpecs)
	}
	if !strings.Contains(result, "用 b/y") {
		t.Fatalf("unexpected result: %s", result)
	}
}

func TestStaleLedgerEntryIsRemovedBeforeDistill(t *testing.T) {
	yday := sess("ses_yday", "2026-12-20")
	ops := &fakeOps{
		sessions:      []Session{yday},
		ledgerEntries: map[string]LedgerEntry{LedgerKey("ses_yday"): {At: "2026-12-19T04:00:00Z"}},
		turns:         []bool{true},
	}
	ops.waitHook = func(idx int, sid string) {
		if _, stillThere := ops.ledgerEntries[LedgerKey("ses_yday")]; stillThere {
			t.Fatalf("stale ledger entry must be removed before prompting the model")
		}
		ops.ledgerEntries = map[string]LedgerEntry{LedgerKey("ses_yday"): {At: "2026-12-20T19:01:00Z"}}
	}
	engine, _ := newTestEngine(ops)
	ok, result := engine.RunOnce(context.Background())
	if !ok {
		t.Fatalf("should be ok: %s", result)
	}
}

func TestAlreadyGoneSessionCountsAsDeleted(t *testing.T) {
	old := sess("ses_old", "2026-12-18")
	ops := &fakeOps{
		sessions:        []Session{old},
		ledgerEntries:   map[string]LedgerEntry{LedgerKey("ses_old"): {At: "2026-12-20T04:00:00Z"}},
		deleteFail:      true,
		deleteFalseGone: true,
	}
	engine, _ := newTestEngine(ops)
	ok, result := engine.RunOnce(context.Background())
	if !ok {
		t.Fatalf("already-gone session must not fail the pass: %s", result)
	}
	if !strings.Contains(result, "1 条会话已删除") || strings.Contains(result, "没删掉") {
		t.Fatalf("unexpected result: %s", result)
	}
}

func TestDeleteFailureStillCountsAsFailure(t *testing.T) {
	old := sess("ses_old", "2026-12-18")
	ops := &fakeOps{
		sessions:      []Session{old},
		ledgerEntries: map[string]LedgerEntry{LedgerKey("ses_old"): {At: "2026-12-20T04:00:00Z"}},
		deleteFail:    true,
	}
	engine, _ := newTestEngine(ops)
	ok, result := engine.RunOnce(context.Background())
	if ok {
		t.Fatalf("remaining session must fail the pass: %s", result)
	}
	if !strings.Contains(result, "1 条待删会话没删掉") {
		t.Fatalf("unexpected result: %s", result)
	}
}

func TestStopsSwitchingAfterProgress(t *testing.T) {
	yday := sess("ses_yday", daysAgo(1))
	ops := &fakeOps{sessions: []Session{yday}, turns: []bool{false}}
	ops.waitHook = func(idx int, sid string) {
		ops.ledgerEntries = map[string]LedgerEntry{LedgerKey("ses_yday"): {At: daysAgo(0) + "T04:00:00Z"}}
	}
	engine, _ := newTestEngine(ops)
	engine.cfg.Models = []string{"a/x", "b/y"}
	ok, result := engine.RunOnce(context.Background())
	if ok {
		t.Fatalf("should be incomplete: %s", result)
	}
	if strings.Join(ops.openSpecs, ",") != "a/x" {
		t.Fatalf("should stop after progress, models used %v", ops.openSpecs)
	}
}
