package kernel

import (
	"os"
	"path/filepath"
	"strings"
)

// 各工具的缓存统一收在 <AI 根>/assets/cache：清单在 assets/cache/env（每行「环境变量=子目录」），
// 终端由 ~/.zshenv 读同一份。后端启动时把清单写进自己的进程环境，
// 之后拉起的每个进程（构建、环境自检、服务、排班）都继承，
// 否则各工具会把缓存散到 ~/Library/Caches、~/.cache、~/.gradle。

func AIRoot() string {
	for _, k := range []string{"FANGCUN_AI_ROOT", "GUARD_AI_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Project")
}

// AgentRoot 是 Agent 仓库根目录；技能、规则与环境声明表都以它为根。
func AgentRoot() string {
	for _, k := range []string{"FANGCUN_AGENT_ROOT", "GUARD_AGENT_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return filepath.Join(AIRoot(), "agent")
}

// StateRoot 是状态文件的默认目录；受管模块和测试可用 FANGCUN_STATE_DIR 改写到独立目录。
func StateRoot() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_STATE_DIR")); v != "" {
		return v
	}
	return filepath.Join(AIRoot(), "assets", "state")
}

func CacheRoot() string { return filepath.Join(AIRoot(), "assets", "cache") }

// CacheEnv 读清单返回 KEY=VALUE；清单缺失就返回空，行为与迁移前一致。
func CacheEnv() []string {
	root := CacheRoot()
	raw, err := os.ReadFile(filepath.Join(root, "env"))
	if err != nil {
		return nil
	}
	var out []string
	for _, line := range strings.Split(string(raw), "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		key, val, ok := strings.Cut(line, "=")
		key, val = strings.TrimSpace(key), strings.TrimSpace(val)
		if !ok || key == "" || val == "" {
			continue
		}
		if !filepath.IsAbs(val) {
			val = filepath.Join(root, filepath.FromSlash(val))
		}
		out = append(out, key+"="+val)
	}
	return out
}

// ApplyCacheEnv 把清单写进当前进程环境；已有同名变量一律以清单为准。
func ApplyCacheEnv() {
	for _, kv := range CacheEnv() {
		if k, v, ok := strings.Cut(kv, "="); ok {
			_ = os.Setenv(k, v)
		}
	}
}
