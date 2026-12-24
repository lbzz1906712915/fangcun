//go:build !windows

package envs

import (
	"os"
	"path/filepath"
	"sort"
	"strings"
)

func extraPathDirs() []string {
	return []string{"/opt/homebrew/bin", "/opt/homebrew/sbin", "/usr/local/bin"}
}

func shellQuote(v string) string {
	return "'" + strings.ReplaceAll(v, "'", `'\''`) + "'"
}

func shellEnvFileFor(runtimeDir string) string {
	return filepath.Join(runtimeDir, "env.sh")
}

func writePlatformShellEnv(runtimeDir string, dirs []string, vars map[string]string) {
	var b strings.Builder
	b.WriteString("# 由方寸守护按当前运行时版本生成，请勿手改；环境升级或回滚后自动刷新\n")
	keys := make([]string, 0, len(vars))
	for k := range vars {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	for _, k := range keys {
		b.WriteString("export " + k + "=" + shellQuote(vars[k]) + "\n")
	}
	if len(dirs) > 0 {
		b.WriteString("export PATH=" + shellQuote(strings.Join(dirs, string(os.PathListSeparator))) + `:"$PATH"` + "\n")
	}
	target := shellEnvFileFor(runtimeDir)
	tmp := target + ".part"
	if err := os.WriteFile(tmp, []byte(b.String()), 0o644); err != nil {
		return
	}
	_ = os.Rename(tmp, target)
}

func platformBinOverride(id, fallback string) string { return fallback }

func platformCommand(bin string, args ...string) (string, []string) {
	return bin, args
}

func platformJavaHome(bin string) string {
	return filepath.Dir(filepath.Dir(bin))
}
