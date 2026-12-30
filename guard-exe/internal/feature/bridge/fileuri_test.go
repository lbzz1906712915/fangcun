package bridge

import "testing"

func TestNormalizeFileURI(t *testing.T) {
	cases := map[string]string{
		"file:///Users/mac/Project/.tmp/a b.png":      "file:///Users/mac/Project/.tmp/a%20b.png",
		`file://C:\Users\mac\Project\.tmp\a b.png`:    "file:///C:/Users/mac/Project/.tmp/a%20b.png",
		"file:///C:/Users/mac/Project/.tmp/a.png":     "file:///C:/Users/mac/Project/.tmp/a.png",
		`file:///C:\Users\mac\Project\.tmp\a.png`:     "file:///C:/Users/mac/Project/.tmp/a.png",
		"file:///C:/Users/mac/Project/.tmp/a%20b.png": "file:///C:/Users/mac/Project/.tmp/a%20b.png",
		`file://C:/Users/mac/Project/.tmp/a.png`:      "file:///C:/Users/mac/Project/.tmp/a.png",
		"data:text/plain;base64,aGk=":                 "data:text/plain;base64,aGk=",
	}
	for in, want := range cases {
		if got := normalizeFileURI(in); got != want {
			t.Errorf("normalizeFileURI(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestFileURIToPath(t *testing.T) {
	cases := map[string]string{
		"file:///Users/mac/Project/.tmp/a.png":        "/Users/mac/Project/.tmp/a.png",
		`file://C:\Users\mac\Project\.tmp\a.png`:      "C:/Users/mac/Project/.tmp/a.png",
		"file:///C:/Users/mac/Project/.tmp/a%20b.png": "C:/Users/mac/Project/.tmp/a b.png",
	}
	for in, want := range cases {
		if got := fileURIToPath(in); got != want {
			t.Errorf("fileURIToPath(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestNormalizePromptFiles(t *testing.T) {
	in := []any{
		map[string]any{"uri": `file://C:\Users\mac\Project\.tmp\a.png`, "name": "a.png"},
	}
	out := normalizePromptFiles(in).([]any)
	item := out[0].(map[string]any)
	if got, want := item["uri"], "file:///C:/Users/mac/Project/.tmp/a.png"; got != want {
		t.Fatalf("uri = %v, want %v", got, want)
	}
	if got := item["name"]; got != "a.png" {
		t.Fatalf("name changed: %v", got)
	}
}
