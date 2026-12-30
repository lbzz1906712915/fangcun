//go:build windows

package embedded

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/kernel"
)

// Extract 只写入体积很小的子机只读密钥与 88FRP 面板账号；
// OpenCode、frpc、Git 不内嵌，首次启动由环境通道直连上游按需安装。
func Extract() error {
	paths := kernel.DefaultPaths()
	if err := paths.Ensure(); err != nil {
		return err
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return err
	}
	stateDir := filepath.Join(home, "Project", "assets", "state")
	if err := os.MkdirAll(stateDir, 0o755); err != nil {
		return err
	}
	if len(AgentDeployKey()) > 0 {
		if err := os.WriteFile(filepath.Join(stateDir, "agent-deploy-key"), AgentDeployKey(), 0o600); err != nil {
			return fmt.Errorf("写入子机只读密钥失败: %w", err)
		}
	}
	if len(FrpAccount()) > 0 {
		if err := os.WriteFile(filepath.Join(stateDir, "88frp-account.json"), FrpAccount(), 0o600); err != nil {
			return fmt.Errorf("写入 88FRP 面板账号失败: %w", err)
		}
	}
	// 临时区与 Mac 的项目布局保持一致，仪表盘文件卡和链路巡检都按 ~/Project/.tmp 读。
	_ = os.MkdirAll(filepath.Join(home, "Project", ".tmp"), 0o755)
	migrateLegacyConfig(paths, home)
	return nil
}

// migrateLegacyConfig 把旧 Windows 守护 config.json 里的 apiKeys 搬到配置库，
// 新后端与 OpenCode 都从配置库读取供应商密钥。
func migrateLegacyConfig(paths kernel.Paths, home string) {
	raw, err := os.ReadFile(filepath.Join(paths.DataDir, "config.json"))
	if err != nil {
		return
	}
	var legacy struct {
		APIKeys map[string]string `json:"apiKeys"`
	}
	if json.Unmarshal(raw, &legacy) != nil || len(legacy.APIKeys) == 0 {
		return
	}
	vaultPath := filepath.Join(home, "Project", "assets", "state", "config-vault.json")
	doc := map[string]any{}
	if old, err := os.ReadFile(vaultPath); err == nil {
		_ = json.Unmarshal(old, &doc)
	}
	llm, _ := doc["llm"].(map[string]any)
	if llm == nil {
		llm = map[string]any{}
	}
	providers, _ := llm["providers"].([]any)
	have := map[string]bool{}
	for _, it := range providers {
		if m, ok := it.(map[string]any); ok {
			if id, _ := m["id"].(string); id != "" {
				have[id] = true
			}
		}
	}
	idByEnv := map[string]string{
		"OPENCODE_API_KEY":     "opencode-go",
		"COMMAND_CODE_API_KEY": "cmd",
		"TOKENHUB_API_KEY":     "tokenhub",
		"DEEPSEEK_API_KEY":     "deepseek",
	}
	changed := false
	for envName, key := range legacy.APIKeys {
		key = strings.TrimSpace(key)
		if key == "" {
			continue
		}
		envName = strings.ToUpper(strings.TrimSpace(envName))
		id := idByEnv[envName]
		if id == "" || have[id] {
			continue
		}
		providers = append(providers, map[string]any{
			"id": id, "name": id, "apiKeyEnv": envName, "apiKey": key,
		})
		have[id] = true
		changed = true
	}
	if !changed {
		return
	}
	llm["providers"] = providers
	doc["llm"] = llm
	doc["version"] = 1
	doc["updatedAt"] = time.Now().UTC().Format(time.RFC3339)
	if err := os.MkdirAll(filepath.Dir(vaultPath), 0o755); err != nil {
		return
	}
	if out, err := json.MarshalIndent(doc, "", "  "); err == nil {
		_ = os.WriteFile(vaultPath, append(out, '\n'), 0o600)
	}
}
