package bridge

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"fangcun-guard/internal/kernel"
)

func TestInstructionPathsByEdition(t *testing.T) {
	home := t.TempDir()
	for _, p := range []string{
		"Project/agent/AGENTS.md",
		"Project/assets/state/memory-core.md",
		"Project/assets/state/host-rules.md",
	} {
		full := filepath.Join(home, p)
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(full, []byte("x"), 0o644); err != nil {
			t.Fatal(err)
		}
	}
	full := existingInstructionPaths(home, false)
	if len(full) != 3 || full[2] != filepath.Join(home, "Project", "assets", "state", "host-rules.md") {
		t.Fatalf("full=%v", full)
	}
	lite := existingInstructionPaths(home, true)
	if len(lite) != 2 {
		t.Fatalf("lite=%v", lite)
	}
	for _, p := range lite {
		if filepath.Base(p) == "host-rules.md" {
			t.Fatalf("lite must not inject host rules: %v", lite)
		}
	}
}

func TestPrepareOpenCodeWritesInstructionsByEdition(t *testing.T) {
	data := t.TempDir()
	paths := kernel.Paths{DataDir: data, StateDir: filepath.Join(data, "state")}
	if err := os.MkdirAll(paths.StateDir, 0o755); err != nil {
		t.Fatal(err)
	}
	read := func() []string {
		raw, err := os.ReadFile(filepath.Join(OpencodeConfigDir(paths), "opencode", "opencode.json"))
		if err != nil {
			t.Fatal(err)
		}
		var doc struct {
			Instructions []string `json:"instructions"`
		}
		if err := json.Unmarshal(raw, &doc); err != nil {
			t.Fatal(err)
		}
		return doc.Instructions
	}
	if _, err := PrepareOpenCode(paths, true); err != nil {
		t.Fatal(err)
	}
	for _, p := range read() {
		if filepath.Base(p) == "host-rules.md" {
			t.Fatalf("lite config leaked host rules: %v", read())
		}
	}
	if _, err := PrepareOpenCode(paths, false); err != nil {
		t.Fatal(err)
	}
	got := read()
	if len(got) == 0 || filepath.Base(got[len(got)-1]) != "host-rules.md" {
		t.Fatalf("full config missing host rules: %v", got)
	}
}
