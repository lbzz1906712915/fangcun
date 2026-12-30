package rules

import (
	"os"
	"path/filepath"
	"testing"
)

func setupRules(t *testing.T) (string, string) {
	t.Helper()
	base := t.TempDir()
	root := filepath.Join(base, "Project", "agent")
	host := filepath.Join(base, "Project", "assets", "state", "host-rules.md")
	for _, d := range []string{root, filepath.Dir(host)} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.WriteFile(filepath.Join(root, "AGENTS.md"), []byte("# 通用规则\n公共一\n\n公共二\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(host, []byte("# 主机规则\n主机一\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	return root, host
}

func TestListingSplitsGeneralAndHostRules(t *testing.T) {
	root, host := setupRules(t)
	got := New(root, true).listing()
	if got["count"] != 3 {
		t.Fatalf("count=%v, want 3", got["count"])
	}
	files := got["files"].([]map[string]any)
	if len(files) != 2 || files[0]["fileLabel"] != "通用规则" || files[1]["fileLabel"] != "主机规则" {
		t.Fatalf("files=%v", files)
	}
	if files[1]["file"] != host || files[1]["count"] != 1 {
		t.Fatalf("host file=%v", files[1])
	}
	lite := New(root, false).listing()
	if lite["count"] != 2 {
		t.Fatalf("lite count=%v, want 2", lite["count"])
	}
	if f := lite["files"].([]map[string]any); len(f) != 1 || f[0]["fileLabel"] != "通用规则" {
		t.Fatalf("lite files=%v", f)
	}
}

func TestEditHostRuleAndRejectLite(t *testing.T) {
	root, host := setupRules(t)
	svc := New(root, true)
	items := svc.listing()["rules"].([]map[string]any)
	var hostRule map[string]any
	for _, it := range items {
		if it["file"] == host {
			hostRule = it
		}
	}
	if hostRule == nil || hostRule["section"] != "主机规则" {
		t.Fatalf("host rule not listed: %v", items)
	}
	_, code, msg := svc.HandleEdit(host, hostRule["line"].(int), hostRule["hash"].(string), "主机一（改）")
	if code != "" {
		t.Fatalf("edit failed: %s %s", code, msg)
	}
	raw, _ := os.ReadFile(host)
	if string(raw) != "# 主机规则\n主机一（改）\n" {
		t.Fatalf("host file after edit: %q", raw)
	}
	if _, code, _ := New(root, false).HandleDelete(host, 2, ""); code != "not-allowed" {
		t.Fatalf("lite should not edit host rules, code=%s", code)
	}
}
