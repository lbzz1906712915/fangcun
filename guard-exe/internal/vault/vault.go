package vault

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
)

// Provider 是配置库里的一条 LLM 供应商记录；只保留调用方需要的字段。
type Provider struct {
	ID        string
	APIKey    string
	APIKeyEnv string
}

// FilePath 是配置库 JSON 的真实路径，供密钥库/工具面共用同一份存储。
func FilePath() string { return vaultPath() }

func vaultPath() string {
	home, err := os.UserHomeDir()
	if err != nil {
		home = ""
	}
	for _, p := range []string{
		os.Getenv("FANGCUN_VAULT_FILE"),
		os.Getenv("GUARD_VAULT_FILE"),
	} {
		if p = strings.TrimSpace(p); p != "" {
			return p
		}
	}
	if home == "" {
		return ""
	}
	return filepath.Join(home, "Project", "assets", "state", "config-vault.json")
}

func collectNode(node any) []Provider {
	var items []any
	switch v := node.(type) {
	case []any:
		items = v
	case map[string]any:
		for _, it := range v {
			items = append(items, it)
		}
	}
	var out []Provider
	for _, it := range items {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		p := Provider{
			ID:        strings.TrimSpace(stringField(m, "id")),
			APIKey:    strings.TrimSpace(stringField(m, "apiKey")),
			APIKeyEnv: strings.TrimSpace(stringField(m, "apiKeyEnv")),
		}
		if p.ID != "" || p.APIKey != "" || p.APIKeyEnv != "" {
			out = append(out, p)
		}
	}
	return out
}

func stringField(m map[string]any, key string) string {
	if v, ok := m[key].(string); ok {
		return v
	}
	return ""
}

// GitHubToken 读取配置库里 GitHub 分类的令牌；环境变量优先，方便临时覆盖或测试。
func GitHubToken() string {
	for _, key := range []string{"FANGCUN_GITHUB_TOKEN", "GH_TOKEN", "GITHUB_TOKEN"} {
		if v := strings.TrimSpace(os.Getenv(key)); v != "" {
			return v
		}
	}
	path := vaultPath()
	if path == "" {
		return ""
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		return ""
	}
	var doc map[string]any
	if json.Unmarshal(raw, &doc) != nil {
		return ""
	}
	cats, _ := doc["categories"].(map[string]any)
	github, _ := cats["github"].(map[string]any)
	data, _ := github["data"].(map[string]any)
	return strings.TrimSpace(stringField(data, "token"))
}

// Providers 按「现结构 llm.providers → 历史 categories.llm.data.providers」顺序返回配置库条目。
func Providers() []Provider {
	path := vaultPath()
	if path == "" {
		return nil
	}
	raw, err := os.ReadFile(path)
	if err != nil {
		return nil
	}
	var doc map[string]any
	if json.Unmarshal(raw, &doc) != nil {
		return nil
	}
	var out []Provider
	if llm, ok := doc["llm"].(map[string]any); ok {
		out = append(out, collectNode(llm["providers"])...)
	}
	if cats, ok := doc["categories"].(map[string]any); ok {
		if llm, ok := cats["llm"].(map[string]any); ok {
			if data, ok := llm["data"].(map[string]any); ok {
				out = append(out, collectNode(data["providers"])...)
			}
		}
	}
	return out
}

// ProviderAPIKey 与 Python 口径一致：环境变量优先（变量名取条目 apiKeyEnv），其次配置库 apiKey。
func ProviderAPIKey(providerID string) string {
	var envName string
	legacyEnv := map[string]string{"deepseek": "DEEPSEEK_API_KEY"}
	for _, p := range Providers() {
		if p.ID != providerID {
			continue
		}
		if envName == "" && p.APIKeyEnv != "" {
			envName = p.APIKeyEnv
		}
	}
	if envName == "" {
		envName = legacyEnv[providerID]
	}
	if envName != "" {
		if v := os.Getenv(envName); v != "" {
			return v
		}
	}
	for _, p := range Providers() {
		if p.ID == providerID && p.APIKey != "" {
			return p.APIKey
		}
	}
	return ""
}

// APIKeysByEnv 返回 环境变量名 → 密钥，供拉起 OpenCode 子进程时注入。
func APIKeysByEnv() map[string]string {
	out := map[string]string{}
	for _, p := range Providers() {
		if p.APIKeyEnv != "" && p.APIKey != "" {
			out[p.APIKeyEnv] = p.APIKey
		}
	}
	return out
}
