package bridge

import (
	"os"
	"path/filepath"
	"testing"
)

func TestQuotaBlockFromVault(t *testing.T) {
	path := filepath.Join(t.TempDir(), "config-vault.json")
	doc := `{"llm": {"providers": [
		{"id": "opencode-go", "apiKeyEnv": "OPENCODE_API_KEY", "apiKey": "og-key"},
		{"id": "cmd", "apiKeyEnv": "COMMAND_CODE_API_KEY", "apiKey": "cmd-key"},
		{"id": "tokenhub", "apiKeyEnv": "TOKENHUB_API_KEY", "apiKey": ""}
	]}}`
	if err := os.WriteFile(path, []byte(doc), 0o600); err != nil {
		t.Fatal(err)
	}
	t.Setenv("FANGCUN_VAULT_FILE", path)
	for _, k := range []string{"OPENCODE_API_KEY", "COMMAND_CODE_API_KEY", "TOKENHUB_API_KEY", "GUARD_CMD_API_BASE", "GUARD_TOKENHUB_API_BASE"} {
		t.Setenv(k, "")
	}
	og := quotaBlock("opencode-go")
	if og["id"] != "opencode-go" || og["base"] != "https://opencode.ai" || og["apiKey"] != "og-key" || og["configured"] != true {
		t.Fatalf("opencode-go quota = %#v", og)
	}
	cmd := quotaBlock("cmd")
	if cmd["base"] != "https://api.commandcode.ai" || cmd["apiKey"] != "cmd-key" {
		t.Fatalf("cmd quota = %#v", cmd)
	}
	th := quotaBlock("tokenhub")
	if th["apiKey"] != "" || th["configured"] != false {
		t.Fatalf("tokenhub quota = %#v", th)
	}
	if quotaBlock("opencode-free") != nil {
		t.Fatal("free group must not carry quota credentials")
	}
}

func TestQuotaBlockEnvOverrides(t *testing.T) {
	t.Setenv("FANGCUN_VAULT_FILE", filepath.Join(t.TempDir(), "missing.json"))
	t.Setenv("GUARD_CMD_API_BASE", "https://cmd.example.test")
	if got := quotaBlock("cmd")["base"]; got != "https://cmd.example.test" {
		t.Fatalf("cmd base = %v", got)
	}
}
