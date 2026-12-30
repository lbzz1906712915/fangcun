package sessiondigest

import (
	"database/sql"
	"encoding/json"
	"path/filepath"
	"testing"

	_ "modernc.org/sqlite"
)

func writeJSON(t *testing.T, db *sql.DB, query string, args ...any) {
	t.Helper()
	if _, err := db.Exec(query, args...); err != nil {
		t.Fatalf("exec %s: %v", query, err)
	}
}

func TestDigestV2KeepsOnlyFinalRepliesAndDropsInjected(t *testing.T) {
	path := filepath.Join(t.TempDir(), "opencode.db")
	db, err := sql.Open("sqlite", path)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	for _, q := range []string{
		`create table session_v2(id text primary key, title text)`,
		`create table session_message(id text, session_id text, type text, seq int, time_created int, data text)`,
		`create table session_part(session_id text, message_id text, ordinal int, data text)`,
	} {
		writeJSON(t, db, q)
	}
	writeJSON(t, db, `insert into session_v2 values ('ses_test12345', '测试会话')`)
	writeJSON(t, db, `insert into session_message values ('m1','ses_test12345','user',1,1,?)`, `{"text":"你好"}`)
	writeJSON(t, db, `insert into session_message values ('m2','ses_test12345','assistant',2,2,?)`, `{"content":[{"type":"tool"},{"type":"text","text":"过程"},{"type":"text","text":"半成品"}]}`)
	writeJSON(t, db, `insert into session_message values ('m3','ses_test12345','assistant',3,3,?)`, `{"content":[{"type":"text","text":"最终回复"}]}`)
	writeJSON(t, db, `insert into session_message values ('m4','ses_test12345','user',4,4,?)`, `{"text":"Current runtime context: x"}`)
	writeJSON(t, db, `insert into session_message values ('m5','ses_test12345','user',5,5,?)`, `{"text":"你好"}`)
	writeJSON(t, db, `insert into session_message values ('m6','ses_test12345','assistant',6,6,?)`, `{"content":[{"type":"text","text":"第二条"}]}`)
	db.Close()

	layout, err := Layout(path, "ses_test12345")
	if err != nil || layout != "v2" {
		t.Fatalf("layout=%q err=%v", layout, err)
	}
	res, err := Digest(path, "ses_test12345", layout, 500, 80000)
	if err != nil {
		t.Fatal(err)
	}
	raw, _ := json.Marshal(res["messages"])
	var msgs []struct {
		Role string `json:"role"`
		Text string `json:"text"`
	}
	_ = json.Unmarshal(raw, &msgs)
	want := []struct{ role, text string }{
		{"user", "你好"},
		{"assistant", "最终回复"},
		{"assistant", "第二条"},
	}
	if len(msgs) != len(want) {
		t.Fatalf("messages=%+v", msgs)
	}
	for i := range want {
		if msgs[i].Role != want[i].role || msgs[i].Text != want[i].text {
			t.Fatalf("message %d=%+v want=%+v", i, msgs[i], want[i])
		}
	}
	if res["skippedInjected"] != 1 || res["skippedDuplicate"] != 1 {
		t.Fatalf("skipped=%v/%v", res["skippedInjected"], res["skippedDuplicate"])
	}
}

func TestLayoutMissingAndInvalid(t *testing.T) {
	path := filepath.Join(t.TempDir(), "opencode.db")
	db, err := sql.Open("sqlite", path)
	if err != nil {
		t.Fatal(err)
	}
	writeJSON(t, db, `create table session(id text primary key, title text)`)
	db.Close()
	if _, err := Layout(path, "bad"); err == nil {
		t.Fatal("invalid id should fail")
	}
	layout, err := Layout(path, "ses_missing123")
	if err != nil || layout != "" {
		t.Fatalf("layout=%q err=%v", layout, err)
	}
}
