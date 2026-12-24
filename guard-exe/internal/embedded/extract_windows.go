//go:build windows

package embedded

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/kernel"
)

// Extract 把内嵌的 OpenCode、frpc 和 Agent 仓库快照解包到本地数据目录。
// 已有文件不覆盖：用户改过的 Agent 规则、技能和环境覆盖都能保留。
func Extract() error {
	paths := kernel.DefaultPaths()
	if err := paths.Ensure(); err != nil {
		return err
	}
	if err := extractGzip(OpenCodeGz(), filepath.Join(paths.RuntimeDir, "opencode", OpenCodeVersion, "opencode.exe")); err != nil {
		return fmt.Errorf("解包 OpenCode 失败: %w", err)
	}
	if err := extractGzip(FrpcGz(), filepath.Join(paths.RuntimeDir, "frpc", FrpcVersion, "frpc.exe")); err != nil {
		return fmt.Errorf("解包 frpc 失败: %w", err)
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return err
	}
	if err := extractAgentTar(filepath.Join(home, "Project", "agent")); err != nil {
		return fmt.Errorf("解包 Agent 仓库失败: %w", err)
	}
	// 临时区与 Mac 的项目布局保持一致，仪表盘文件卡和链路巡检都按 ~/Project/.tmp 读。
	_ = os.MkdirAll(filepath.Join(home, "Project", ".tmp"), 0o755)
	migrateLegacyConfig(paths, home)
	return nil
}

func extractGzip(gz []byte, dest string) error {
	if len(gz) == 0 {
		return nil
	}
	if st, err := os.Stat(dest); err == nil && !st.IsDir() && st.Size() > 0 {
		return nil
	}
	if err := os.MkdirAll(filepath.Dir(dest), 0o755); err != nil {
		return err
	}
	zr, err := gzip.NewReader(bytes.NewReader(gz))
	if err != nil {
		return err
	}
	defer zr.Close()
	tmp := dest + ".part"
	f, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return err
	}
	if _, err := io.Copy(f, zr); err != nil {
		_ = f.Close()
		_ = os.Remove(tmp)
		return err
	}
	if err := f.Close(); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	if err := os.Rename(tmp, dest); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

func safeJoin(root, name string) (string, error) {
	name = strings.TrimPrefix(name, "/")
	name = strings.TrimPrefix(name, `\`)
	clean := filepath.Clean(filepath.FromSlash(name))
	if clean == "." || clean == "" {
		return "", nil
	}
	if filepath.IsAbs(clean) || clean == ".." || strings.HasPrefix(clean, ".."+string(os.PathSeparator)) {
		return "", fmt.Errorf("归档里含越界路径: %s", name)
	}
	target := filepath.Join(root, clean)
	rel, err := filepath.Rel(root, target)
	if err != nil || rel == ".." || strings.HasPrefix(rel, ".."+string(os.PathSeparator)) {
		return "", fmt.Errorf("归档里含越界路径: %s", name)
	}
	return target, nil
}

func extractAgentTar(dest string) error {
	if len(AgentTarGz()) == 0 {
		return nil
	}
	zr, err := gzip.NewReader(bytes.NewReader(AgentTarGz()))
	if err != nil {
		return err
	}
	defer zr.Close()
	tr := tar.NewReader(zr)
	for {
		hdr, err := tr.Next()
		if err == io.EOF {
			return nil
		}
		if err != nil {
			return err
		}
		if hdr.Typeflag != tar.TypeReg && hdr.Typeflag != tar.TypeDir {
			continue
		}
		name := hdr.Name
		if strings.HasPrefix(name, "./") {
			name = name[2:]
		}
		if name == "" || name == "." || strings.HasPrefix(name, ".git/") || name == ".git" {
			continue
		}
		target, err := safeJoin(dest, name)
		if err != nil {
			return err
		}
		if target == "" {
			continue
		}
		if hdr.Typeflag == tar.TypeDir {
			if err := os.MkdirAll(target, 0o755); err != nil {
				return err
			}
			continue
		}
		if _, err := os.Stat(target); err == nil {
			continue // 已存在：保留用户编辑
		}
		if err := os.MkdirAll(filepath.Dir(target), 0o755); err != nil {
			return err
		}
		out, err := os.OpenFile(target, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o644)
		if err != nil {
			return err
		}
		_, cpErr := io.Copy(out, tr)
		closeErr := out.Close()
		if cpErr != nil {
			return cpErr
		}
		if closeErr != nil {
			return closeErr
		}
	}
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

var _ = errors.New
