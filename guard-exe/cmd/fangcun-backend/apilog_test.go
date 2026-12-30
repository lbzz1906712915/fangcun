package main

import "testing"

func TestRedactQuery(t *testing.T) {
	got := redactQuery("path=a&token=secret123&code=ABCD2345&normal=1")
	want := "path=a&token=***&code=***&normal=1"
	if got != want {
		t.Fatalf("redactQuery = %q, want %q", got, want)
	}
}

func TestSkipSensitiveLogPaths(t *testing.T) {
	for _, p := range []string{"/pair", "/api/v1/auth/pair/claim", "/api/v1/auth/allowlist"} {
		if !skipLog(p) {
			t.Fatalf("%s should not be logged", p)
		}
	}
	if skipLog("/api/v1/snapshot") {
		t.Fatal("normal endpoints must stay logged")
	}
}
