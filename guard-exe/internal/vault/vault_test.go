package vault

import (
	"os"
	"path/filepath"
	"testing"
)

func writeVault(t *testing.T, doc string) string {
	t.Helper()
	path := filepath.Join(t.TempDir(), "config-vault.json")
	if err := os.WriteFile(path, []byte(doc), 0o600); err != nil {
		t.Fatal(err)
	}
	t.Setenv("FANGCUN_VAULT_FILE", path)
	return path
}

func TestProviderAPIKeyLegacyAndOrder(t *testing.T) {
	writeVault(t, `{
		"llm": {"providers": [
			{"id": "opencode-go", "apiKeyEnv": "OPENCODE_API_KEY", "apiKey": "new-key"},
			{"id": "cmd", "apiKey": "cmd-key"}
		]},
		"categories": {"llm": {"data": {"providers": [
			{"id": "opencode-go", "apiKey": "old-key"},
			{"id": "tokenhub", "apiKeyEnv": "TOKENHUB_API_KEY", "apiKey": "th-key"}
		]}}}
	}`)
	t.Setenv("OPENCODE_API_KEY", "")
	t.Setenv("COMMAND_CODE_API_KEY", "")
	t.Setenv("TOKENHUB_API_KEY", "")
	t.Setenv("DEEPSEEK_API_KEY", "")

	if got := ProviderAPIKey("opencode-go"); got != "new-key" {
		t.Fatalf("opencode-go = %q, want new-key", got)
	}
	if got := ProviderAPIKey("cmd"); got != "cmd-key" {
		t.Fatalf("cmd = %q, want cmd-key", got)
	}
	if got := ProviderAPIKey("tokenhub"); got != "th-key" {
		t.Fatalf("tokenhub = %q, want th-key", got)
	}
	if got := ProviderAPIKey("missing"); got != "" {
		t.Fatalf("missing = %q, want empty", got)
	}
}

func TestProviderAPIKeyEnvOverridesVault(t *testing.T) {
	writeVault(t, `{"llm": {"providers": [{"id": "opencode-go", "apiKeyEnv": "OPENCODE_API_KEY", "apiKey": "vault-key"}]}}`)
	t.Setenv("OPENCODE_API_KEY", "env-key")
	if got := ProviderAPIKey("opencode-go"); got != "env-key" {
		t.Fatalf("opencode-go = %q, want env-key", got)
	}
}

func TestAPIKeysByEnv(t *testing.T) {
	writeVault(t, `{"llm": {"providers": [
		{"id": "opencode-go", "apiKeyEnv": "OPENCODE_API_KEY", "apiKey": "k1"},
		{"id": "cmd", "apiKeyEnv": "COMMAND_CODE_API_KEY", "apiKey": "k2"},
		{"id": "tokenhub", "apiKey": "no-env"}
	]}}`)
	got := APIKeysByEnv()
	if got["OPENCODE_API_KEY"] != "k1" || got["COMMAND_CODE_API_KEY"] != "k2" || len(got) != 2 {
		t.Fatalf("APIKeysByEnv = %#v", got)
	}
}
