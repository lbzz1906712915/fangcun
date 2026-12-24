package kernel

import (
	"os"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
)

const (
	ServiceName = "fangcun-backend"
	DisplayName = "方寸"
)

// Version 默认是 Mac 后端版本；Windows 构建时用 ldflags -X 覆盖为独立版本号。
var Version = "0.1.13"

type Paths struct {
	DataDir      string
	StateDir     string
	LogsDir      string
	RuntimeDir   string
	UpdateDir    string
	AssetsDir    string
	ConfigFile   string
	LogFile      string
	Executable   string
	AppBundleDir string
}

func DefaultPaths() Paths {
	data := os.Getenv("FANGCUN_DATA_DIR")
	home, err := os.UserHomeDir()
	if err != nil {
		home = "."
	}
	if data == "" {
		switch runtime.GOOS {
		case "darwin":
			data = filepath.Join(home, "Library", "Application Support", "FangcunBackend")
		case "windows":
			local := strings.TrimSpace(os.Getenv("LOCALAPPDATA"))
			if local == "" {
				local = filepath.Join(home, "AppData", "Local")
			}
			// 沿用旧版 Windows 守护的数据目录，升级后会话、配置和已解包的运行时还能接着用。
			data = filepath.Join(local, "FangcunGuard")
		default:
			data = filepath.Join(home, ".fangcun-backend")
		}
	}
	exe, _ := os.Executable()
	if resolved, err := filepath.EvalSymlinks(exe); err == nil {
		exe = resolved
	}
	runtimeDir := filepath.Join(data, "runtime")
	if runtime.GOOS == "darwin" {
		// 运行时统一放在 Project/assets/runtime，不打进 App 包：包体小、更新不碰环境。
		aiRoot := strings.TrimSpace(os.Getenv("FANGCUN_AI_ROOT"))
		if aiRoot == "" {
			aiRoot = strings.TrimSpace(os.Getenv("GUARD_AI_ROOT"))
		}
		if aiRoot == "" {
			aiRoot = filepath.Join(home, "Project")
		}
		runtimeDir = filepath.Join(aiRoot, "assets", "runtime")
	}
	assetsDir := filepath.Join(data, "assets")
	appBundle := ""
	if runtime.GOOS == "darwin" && exe != "" {
		// App 包内静态资源：内容放进 方寸.app/Contents/Resources，App 更新不影响该目录。
		macosDir := filepath.Dir(exe)
		contents := filepath.Dir(macosDir)
		if filepath.Base(macosDir) == "MacOS" && filepath.Base(contents) == "Contents" {
			appBundle = filepath.Dir(contents)
			res := filepath.Join(contents, "Resources")
			assetsDir = filepath.Join(res, "assets")
		}
	}
	p := Paths{
		DataDir:      data,
		StateDir:     filepath.Join(data, "state"),
		LogsDir:      filepath.Join(data, "logs"),
		RuntimeDir:   runtimeDir,
		UpdateDir:    filepath.Join(data, "update"),
		AssetsDir:    assetsDir,
		ConfigFile:   filepath.Join(data, "config.json"),
		LogFile:      filepath.Join(data, "logs", "backend.log"),
		Executable:   exe,
		AppBundleDir: appBundle,
	}
	if v := os.Getenv("FANGCUN_STATE_DIR"); v != "" {
		p.StateDir = v
	}
	if v := os.Getenv("FANGCUN_LOG_FILE"); v != "" {
		p.LogFile = v
	}
	if v := os.Getenv("FANGCUN_RUNTIME_DIR"); v != "" {
		p.RuntimeDir = v
	}
	if v := os.Getenv("FANGCUN_ASSETS_DIR"); v != "" {
		p.AssetsDir = v
	}
	return p
}

func (p Paths) Ensure() error {
	dirs := []string{p.DataDir, p.StateDir, p.LogsDir, p.RuntimeDir, p.UpdateDir, p.AssetsDir, filepath.Dir(p.LogFile)}
	for _, dir := range dirs {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return err
		}
	}
	return nil
}

// Options are process-wide startup overrides collected from flags and environment.
type Options struct {
	Paths  Paths
	Port   int
	NoTray bool
}

func LoadOptions() Options {
	port := 8888
	for _, key := range []string{"FANGCUN_PORT", "GUARD_CONTROL_PORT"} {
		if v := os.Getenv(key); v != "" {
			if n, err := strconv.Atoi(v); err == nil && n > 0 && n < 65536 {
				port = n
			}
		}
	}
	noTray := os.Getenv("FANGCUN_NO_TRAY") == "1" || os.Getenv("FANGCUN_NO_TRAY") == "true"
	return Options{Paths: DefaultPaths(), Port: port, NoTray: noTray}
}
