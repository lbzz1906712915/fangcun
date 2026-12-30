//go:build windows

package envs

import (
	"fmt"
	"os"
	"path/filepath"
	"sort"
	"strings"

	"golang.org/x/sys/windows/registry"
)

func extraPathDirs() []string { return nil }

func shellEnvFileFor(runtimeDir string) string {
	return filepath.Join(runtimeDir, "env.ps1")
}

func writePlatformShellEnv(runtimeDir string, dirs []string, vars map[string]string) {
	_ = os.MkdirAll(runtimeDir, 0o755)
	// 1. 给当前用户/脚本 source 的文件
	var ps strings.Builder
	ps.WriteString("# 由方寸按当前运行时版本生成，请勿手改\n")
	keys := make([]string, 0, len(vars))
	for k := range vars {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	for _, k := range keys {
		if k == "PATH" {
			continue
		}
		ps.WriteString(fmt.Sprintf("$env:%s = '%s'\n", k, strings.ReplaceAll(vars[k], "'", "''")))
	}
	if len(dirs) > 0 {
		join := strings.Join(dirs, ";")
		ps.WriteString(fmt.Sprintf("$env:PATH = '%s' + ';' + $env:PATH\n", strings.ReplaceAll(join, "'", "''")))
	}
	_ = os.WriteFile(shellEnvFileFor(runtimeDir), []byte(ps.String()), 0o644)

	var cmd strings.Builder
	cmd.WriteString("@echo off\r\n")
	for _, k := range keys {
		if k == "PATH" {
			continue
		}
		cmd.WriteString(fmt.Sprintf("set \"%s=%s\"\r\n", k, vars[k]))
	}
	if len(dirs) > 0 {
		cmd.WriteString(fmt.Sprintf("set \"PATH=%s;%%PATH%%\"\r\n", strings.Join(dirs, ";")))
	}
	_ = os.WriteFile(filepath.Join(runtimeDir, "env.cmd"), []byte(cmd.String()), 0o644)

	// 2. 同步到当前用户的持久环境变量，让之后新开的 PowerShell / CMD 也能直接用
	//    （只管理受管运行时刻度：清掉旧的受管目录，再接入现在这一版）。
	syncUserEnvironment(runtimeDir, dirs, vars)
}

func syncUserEnvironment(runtimeDir string, dirs []string, vars map[string]string) {
	k, err := registry.OpenKey(registry.CURRENT_USER, `Environment`, registry.QUERY_VALUE|registry.SET_VALUE)
	if err != nil {
		return
	}
	defer k.Close()
	cur, typ, err := k.GetStringValue("Path")
	sep := ";"
	kept := make([]string, 0, len(dirs)+8)
	prefix := strings.ToLower(filepath.Clean(runtimeDir))
	for _, part := range strings.Split(cur, sep) {
		p := strings.TrimSpace(part)
		if p == "" {
			continue
		}
		if strings.HasPrefix(strings.ToLower(filepath.Clean(p)), prefix) {
			continue
		}
		kept = append(kept, p)
	}
	for i := len(dirs) - 1; i >= 0; i-- {
		kept = append([]string{dirs[i]}, kept...)
	}
	newPath := strings.Join(kept, sep)
	if cur != newPath {
		if typ == registry.EXPAND_SZ {
			_ = k.SetExpandStringValue("Path", newPath)
		} else {
			_ = k.SetStringValue("Path", newPath)
		}
	}
	for name, val := range vars {
		if name == "PATH" || strings.TrimSpace(val) == "" {
			continue
		}
		_ = k.SetStringValue(name, val)
	}
}

// platformBinOverride 给 Windows 下每个受管环境指定相对安装目录的可执行文件名；
// 实际安装位置仍以 provider 解包后找到的路径为准（见 finishInstall）。
func platformBinOverride(id, fallback string) string {
	switch id {
	case "android-sdk":
		return "platform-tools/adb.exe"
	case "frpc":
		return "frpc.exe"
	case "git":
		return "cmd/git.exe"
	case "go":
		return "bin/go.exe"
	case "gradle":
		return "bin/gradle.bat"
	case "jdk":
		return "bin/java.exe"
	case "node":
		return "node.exe"
	case "opencode":
		return "opencode.exe"
	case "python":
		return "python.exe"
	case "uv":
		return "uv.exe"
	}
	return fallback
}

func platformCommand(bin string, args ...string) (string, []string) {
	ext := strings.ToLower(filepath.Ext(bin))
	if ext == ".bat" || ext == ".cmd" {
		all := append([]string{"/c", bin}, args...)
		return "cmd.exe", all
	}
	return bin, args
}

func platformJavaHome(bin string) string {
	return filepath.Dir(filepath.Dir(bin))
}
