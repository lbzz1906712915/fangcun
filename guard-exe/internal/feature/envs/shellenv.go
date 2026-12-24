package envs

import (
	"os"
	"path/filepath"
	"sort"
	"strings"
)

// 固定顺序让生成的 env.sh 与注入的 PATH 稳定可读；后来新增的运行时按 id 排在后面。
var runtimeOrder = []string{"android-sdk", "frpc", "go", "gradle", "jdk", "node", "opencode", "postgresql", "python", "uv"}

// runtimePathDirs 返回各受管运行时当前版本的 bin 目录与派生变量（JAVA_HOME 等），
// 统一按 envs.json 当前版本现解析，升级或回滚后自动指向新目录。
func (s *Service) runtimePathDirs() ([]string, map[string]string) {
	vars := map[string]string{}
	var dirs []string
	seen := map[string]bool{}
	addDir := func(dir string) {
		if dir == "" || seen[dir] {
			return
		}
		seen[dir] = true
		dirs = append(dirs, dir)
	}
	byID := map[string]Runtime{}
	for _, rt := range s.store.List() {
		byID[rt.ID] = rt
	}
	ids := make([]string, 0, len(byID))
	for _, id := range runtimeOrder {
		if _, ok := byID[id]; ok {
			ids = append(ids, id)
			delete(byID, id)
		}
	}
	rest := make([]string, 0, len(byID))
	for id := range byID {
		rest = append(rest, id)
	}
	sort.Strings(rest)
	ids = append(ids, rest...)

	for _, id := range ids {
		bin, _, ok := s.Resolve(id)
		if !ok {
			continue
		}
		addDir(filepath.Dir(bin))
		switch id {
		case "jdk":
			vars["JAVA_HOME"] = filepath.Dir(filepath.Dir(bin))
		case "android-sdk":
			root := filepath.Dir(filepath.Dir(bin))
			vars["ANDROID_HOME"] = root
			vars["ANDROID_SDK_ROOT"] = root
			ct := filepath.Join(root, "cmdline-tools", "latest", "bin")
			if st, err := os.Stat(ct); err == nil && st.IsDir() {
				addDir(ct)
			}
		case "go":
			vars["GOROOT"] = filepath.Dir(filepath.Dir(bin))
		}
	}
	return dirs, vars
}

// RuntimeEnv 返回给 AI/子进程注入的受管运行时环境；PATH 前面是当前版本目录，
// 后面保留系统常见工具目录与继承的 PATH，不写系统级环境。
func (s *Service) RuntimeEnv() map[string]string {
	dirs, vars := s.runtimePathDirs()
	parts := append([]string{}, dirs...)
	parts = append(parts, extraPathDirs()...)
	if existing := os.Getenv("PATH"); existing != "" {
		parts = append(parts, strings.Split(existing, string(os.PathListSeparator))...)
	}
	seen := map[string]bool{}
	uniq := make([]string, 0, len(parts))
	for _, p := range parts {
		if p == "" || seen[p] {
			continue
		}
		seen[p] = true
		uniq = append(uniq, p)
	}
	vars["PATH"] = strings.Join(uniq, string(os.PathListSeparator))
	return vars
}

// ShellEnvFile 是给登录 shell source 的脚本路径（固定放在运行时根目录）。
func (s *Service) ShellEnvFile() string {
	return shellEnvFileFor(s.runtimeDir)
}

// WriteShellEnv 把当前版本写进平台对应的环境脚本：Mac/Linux 写 env.sh，Windows 写 env.ps1/env.cmd。
func (s *Service) WriteShellEnv() {
	dirs, vars := s.runtimePathDirs()
	writePlatformShellEnv(s.runtimeDir, dirs, vars)
}
