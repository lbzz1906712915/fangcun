package main

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	appVersion      = "3.1.2"
	opencodeVersion = "2.3.2"
	frpcVersion     = "0.72.0"
	defaultPort     = 8888
	defaultServe    = 4096
	defaultMacBase  = "http://8.137.212.122:16178"
	defaultDeviceID = "d35c70a1b2e4f689"
	frpServer       = "8.137.212.122"
	frpServerPort   = 1210
	frpUser         = "hPcCI57t4SPv"
	frpProxyName    = "bRNzmoTDEW1v"
	frpRemotePort   = 57313
)

type UserConfig struct {
	APIKeys         map[string]string `json:"apiKeys"`
	Model           string            `json:"model,omitempty"`
	OpenCodeVersion string            `json:"opencodeVersion,omitempty"`
	MacBase         string            `json:"macBase,omitempty"`
	DeviceID        string            `json:"deviceId,omitempty"`
	Port            int               `json:"port,omitempty"`
	AllowList       []string          `json:"allowList,omitempty"`
	HTTPProxy       string            `json:"httpProxy,omitempty"`
}

type AppPaths struct {
	LocalAppData string
	DataDir      string
	ProgramDir   string
	LogsDir      string
	StateDir     string
	RuntimeDir   string
	XDGConfig    string
	XDGData      string
	XDGState     string
	XDGCache     string
	WorkspaceDir string
	TmpDir       string
	ConfigFile   string
}

var (
	pathsOnce sync.Once
	pathsVal  AppPaths
	cfgOnce   sync.Once
	cfgVal    UserConfig
	cfgMu     sync.RWMutex
)

func appPaths() AppPaths {
	pathsOnce.Do(func() {
		local := os.Getenv("LOCALAPPDATA")
		if local == "" {
			home, _ := os.UserHomeDir()
			local = filepath.Join(home, "AppData", "Local")
		}
		data := os.Getenv("FANGCUN_DATA_DIR")
		if data == "" {
			data = filepath.Join(local, "FangcunGuard")
		}
		program := os.Getenv("FANGCUN_PROGRAM_DIR")
		if program == "" {
			program = filepath.Join(local, "Programs", "FangcunGuard")
		}
		pathsVal = AppPaths{
			LocalAppData: local,
			DataDir:      data,
			ProgramDir:   program,
			LogsDir:      filepath.Join(data, "logs"),
			StateDir:     filepath.Join(data, "state"),
			RuntimeDir:   filepath.Join(data, "runtime"),
			XDGConfig:    filepath.Join(data, "xdg", "config"),
			XDGData:      filepath.Join(data, "xdg", "data"),
			XDGState:     filepath.Join(data, "xdg", "state"),
			XDGCache:     filepath.Join(data, "xdg", "cache"),
			WorkspaceDir: filepath.Join(data, "workspace"),
			TmpDir:       filepath.Join(data, "tmp"),
			ConfigFile:   filepath.Join(data, "config.json"),
		}
	})
	return pathsVal
}

func ensureDirs() error {
	p := appPaths()
	for _, d := range []string{p.DataDir, p.LogsDir, p.StateDir, p.RuntimeDir, p.XDGConfig,
		p.XDGData, p.XDGState, p.XDGCache, p.WorkspaceDir, p.TmpDir,
		filepath.Join(p.XDGConfig, "opencode")} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			return err
		}
	}
	return nil
}

var logMu sync.Mutex

func logf(format string, args ...any) {
	_ = ensureDirs()
	p := appPaths()
	f, err := os.OpenFile(filepath.Join(p.LogsDir, "guard.log"), os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	if err != nil {
		return
	}
	defer f.Close()
	logMu.Lock()
	defer logMu.Unlock()
	line := fmt.Sprintf("%s %s\n", time.Now().Format("2006-01-02 15:04:05"), fmt.Sprintf(format, args...))
	_, _ = f.WriteString(line)
}

func loadConfig() UserConfig {
	cfgOnce.Do(func() {
		p := appPaths()
		raw, err := os.ReadFile(p.ConfigFile)
		if err == nil {
			_ = json.Unmarshal(raw, &cfgVal)
		}
		if cfgVal.APIKeys == nil {
			cfgVal.APIKeys = map[string]string{}
		}
		if cfgVal.MacBase == "" {
			cfgVal.MacBase = defaultMacBase
		}
		if cfgVal.DeviceID == "" {
			cfgVal.DeviceID = defaultDeviceID
		}
		if cfgVal.Port == 0 {
			cfgVal.Port = defaultPort
		}
	})
	cfgMu.RLock()
	defer cfgMu.RUnlock()
	return cfgVal
}

func config() UserConfig {
	cfgMu.RLock()
	defer cfgMu.RUnlock()
	return cfgVal
}

func writeDefaultConfig() error {
	p := appPaths()
	if _, err := os.Stat(p.ConfigFile); err == nil {
		return nil
	}
	seed := map[string]any{
		"_说明":             "模型 API Key 填在 apiKeys 里（如 OPENCODE_API_KEY）；也可直接编辑 xdg/config/opencode/opencode.json。不要把此文件发到公开位置。",
		"apiKeys":         map[string]string{},
		"model":           "opencode-go/deepseek-v4.1-flash",
		"opencodeVersion": opencodeVersion,
		"macBase":         defaultMacBase,
		"deviceId":        defaultDeviceID,
		"port":            defaultPort,
	}
	raw, _ := json.MarshalIndent(seed, "", "  ")
	return os.WriteFile(p.ConfigFile, append(raw, '\n'), 0o600)
}

func writeOpencodeConfig(exePath string) error {
	p := appPaths()
	cfgPath := filepath.Join(p.XDGConfig, "opencode", "opencode.json")
	if exePath == "" {
		exePath, _ = os.Executable()
	}
	if raw, err := os.ReadFile(cfgPath); err == nil {
		var doc map[string]any
		if json.Unmarshal(raw, &doc) == nil {
			// 只修 MCP 入口路径（安装后 exe 在 ProgramDir，配置里不能指旧临时路径），其余用户配置原样保留。
			changed := false
			if mcp := mapVal(doc, "mcp"); mcp != nil {
				if servers := mapVal(mcp, "servers"); servers != nil {
					if srv := mapVal(servers, "fangcun-memory"); srv != nil {
						cmd, _ := srv["command"].([]any)
						if len(cmd) < 2 || strValAny(cmd[0]) != exePath {
							srv["command"] = []string{exePath, "mcp-memory"}
							changed = true
						}
					} else {
						servers["fangcun-memory"] = defaultMcpEntry(exePath, p.DataDir)
						changed = true
					}
				} else {
					mcp["servers"] = map[string]any{"fangcun-memory": defaultMcpEntry(exePath, p.DataDir)}
					changed = true
				}
			} else {
				doc["mcp"] = map[string]any{"servers": map[string]any{"fangcun-memory": defaultMcpEntry(exePath, p.DataDir)}}
				changed = true
			}
			if changed {
				out, _ := json.MarshalIndent(doc, "", "  ")
				return os.WriteFile(cfgPath, append(out, '\n'), 0o644)
			}
			return nil
		}
	}
	user := loadConfig()
	model := user.Model
	if model == "" {
		model = "opencode-go/deepseek-v4.1-flash"
	}
	doc := map[string]any{
		"$schema": "https://opencode.ai/config.json",
		"model":   model,
		"mcp": map[string]any{
			"servers": map[string]any{
				"fangcun-memory": defaultMcpEntry(exePath, p.DataDir),
			},
		},
	}
	raw, _ := json.MarshalIndent(doc, "", "  ")
	return os.WriteFile(cfgPath, append(raw, '\n'), 0o644)
}

func defaultMcpEntry(exePath, dataDir string) map[string]any {
	return map[string]any{
		"type":    "local",
		"enabled": true,
		"command": []string{exePath, "mcp-memory"},
		"environment": map[string]string{
			"FANGCUN_DATA_DIR": dataDir,
		},
		"timeout": map[string]any{"startup": 30000},
	}
}

func strValAny(v any) string {
	s, _ := v.(string)
	return s
}

func readOrCreateState(name string, gen func() string) string {
	p := appPaths()
	target := filepath.Join(p.StateDir, name)
	if raw, err := os.ReadFile(target); err == nil {
		if v := strings.TrimSpace(string(raw)); v != "" {
			return v
		}
	}
	v := gen()
	_ = os.WriteFile(target, []byte(v), 0o600)
	return v
}

func instanceID() string {
	return readOrCreateState("instance-id", func() string {
		b := make([]byte, 8)
		_, _ = rand.Read(b)
		return "win-" + hex.EncodeToString(b)
	})
}

func servePassword() string {
	return readOrCreateState("serve-password", func() string {
		b := make([]byte, 32)
		_, _ = rand.Read(b)
		return hex.EncodeToString(b)
	})
}

func servePort() int {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_SERVE_PORT")); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 {
			return n
		}
	}
	return defaultServe
}

func writeJSONFile(path string, v any) error {
	raw, err := json.MarshalIndent(v, "", "  ")
	if err != nil {
		return err
	}
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, append(raw, '\n'), 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}
