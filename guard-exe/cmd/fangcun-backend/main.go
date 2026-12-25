package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	"fangcun-guard/internal/db"
	"fangcun-guard/internal/embedded"
	"fangcun-guard/internal/feature/android"
	"fangcun-guard/internal/feature/apidocs"
	"fangcun-guard/internal/feature/archive"
	"fangcun-guard/internal/feature/assetgraph"
	"fangcun-guard/internal/feature/autostart"
	"fangcun-guard/internal/feature/bridge"
	"fangcun-guard/internal/feature/browser"
	"fangcun-guard/internal/feature/devices"
	"fangcun-guard/internal/feature/distill"
	"fangcun-guard/internal/feature/downloads"
	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/feature/files"
	"fangcun-guard/internal/feature/gitsync"
	"fangcun-guard/internal/feature/h5"
	"fangcun-guard/internal/feature/legacy"
	"fangcun-guard/internal/feature/logs"
	"fangcun-guard/internal/feature/manju"
	"fangcun-guard/internal/feature/memory"
	"fangcun-guard/internal/feature/model3d"
	"fangcun-guard/internal/feature/overview"
	"fangcun-guard/internal/feature/portal"
	"fangcun-guard/internal/feature/repos"
	"fangcun-guard/internal/feature/rules"
	"fangcun-guard/internal/feature/schedule"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/feature/skills"
	"fangcun-guard/internal/feature/systeminfo"
	"fangcun-guard/internal/feature/tools"
	"fangcun-guard/internal/feature/tunnel"
	"fangcun-guard/internal/feature/tunnelaccess"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/feature/updates"
	"fangcun-guard/internal/feature/vaultapi"
	"fangcun-guard/internal/feature/workspace"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/mcp"
	"fangcun-guard/internal/platform"
)

// liteEdition 在 Windows 上返回 true；FANGCUN_LITE=1 供本机回归检查精简路由集。
func liteEdition() bool {
	return runtime.GOOS == "windows" || os.Getenv("FANGCUN_LITE") == "1"
}

func main() {
	// AppKit 的 NSStatusItem 只能在实际主线程创建；Go 主协程不锁线程会被调度到工作线程。
	runtime.LockOSThread()
	args := os.Args[1:]
	if handled, code := windowsEarlyInstall(args); handled {
		os.Exit(code)
	}
	if len(args) > 0 {
		switch args[0] {
		case "daemon":
			os.Exit(runDaemon(args[1:]))
		case "run":
			os.Exit(runTrayParent(kernel.LoadOptions()))
		case "uninstall":
			os.Exit(windowsUninstall(args[1:]))
		case "mcp":
			if err := mcp.Serve(mcp.DefaultBase(), os.Stdin, os.Stdout); err != nil {
				fmt.Fprintln(os.Stderr, err)
				os.Exit(1)
			}
			return
		case "env-update":
			os.Exit(runEnvUpdate(args[1:]))
		case "version":
			fmt.Printf("fangcun-backend %s\n", kernel.Version)
			return
		}
	}
	opts := kernel.LoadOptions()
	fs := flag.NewFlagSet("fangcun-backend", flag.ExitOnError)
	noTray := fs.Bool("no-tray", false, "do not start the macOS menu bar tray (run daemon in foreground)")
	port := fs.Int("port", opts.Port, "HTTP control port")
	showVersion := fs.Bool("version", false, "print version and exit")
	_ = fs.Parse(args)
	if *showVersion {
		fmt.Printf("fangcun-backend %s\n", kernel.Version)
		return
	}
	opts.NoTray = opts.NoTray || *noTray
	opts.Port = *port
	if opts.NoTray {
		os.Exit(runDaemonWithOptions(opts))
	}
	os.Exit(runTrayParent(opts))
}

func runDaemon(args []string) int {
	opts := kernel.LoadOptions()
	fs := flag.NewFlagSet("fangcun-backend daemon", flag.ContinueOnError)
	port := fs.Int("port", opts.Port, "HTTP control port")
	_ = fs.Parse(args)
	opts.Port = *port
	opts.NoTray = true
	return runDaemonWithOptions(opts)
}

func runDaemonWithOptions(opts kernel.Options) int {
	if err := opts.Paths.Ensure(); err != nil {
		log.Fatalf("创建数据目录失败: %v", err)
	}
	logger := kernel.NewLogger(opts.Paths.LogFile)
	if err := embedded.Extract(); err != nil {
		logger.Printf("准备内嵌资源失败: %v", err)
	}
	bus := kernel.NewBus()

	settingsSvc, err := settings.New(filepath.Join(opts.Paths.StateDir, "settings.json"))
	if err != nil {
		logger.Printf("加载设置失败: %v", err)
		return 1
	}
	devicesSvc, err := devices.New(filepath.Join(opts.Paths.StateDir, "devices.json"), bus)
	if err != nil {
		logger.Printf("加载设备登记表失败: %v", err)
		return 1
	}
	workspaceSvc, err := workspace.New(filepath.Join(opts.Paths.StateDir, "workspace.json"), bus)
	if err != nil {
		logger.Printf("加载项目根目录失败: %v", err)
		return 1
	}
	reposSvc, err := repos.New(filepath.Join(opts.Paths.StateDir, "repos.json"), bus, logger)
	if err != nil {
		logger.Printf("加载仓库同步配置失败: %v", err)
		return 1
	}
	envsSvc, err := envs.New(filepath.Join(opts.Paths.StateDir, "envs.json"), opts.Paths.RuntimeDir, opts.Paths.UpdateDir,
		func() string { return settingsSvc.Get().UpdateBase }, bus, logger)
	if err != nil {
		logger.Printf("加载环境登记表失败: %v", err)
		return 1
	}
	envs.SetResolver(func(id string) (string, bool) {
		bin, _, ok := envsSvc.Resolve(id)
		return bin, ok
	})
	updatesSvc := updates.New(
		func() string { return settingsSvc.Get().UpdateBase },
		func() string { return settingsSvc.Get().UpdateProject },
		opts.Paths, logger,
	)
	overviewSvc := overview.New(opts.Port, devicesSvc)
	overviewSvc.SetAutoRelaunchProvider(func() bool { return settingsSvc.Get().AutoRelaunch })
	autostartSvc := autostart.New(opts.Paths, logger)

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	password, err := bridge.PrepareOpenCode(opts.Paths)
	if err != nil {
		logger.Printf("准备 OpenCode 配置失败: %v", err)
		return 1
	}
	servePort := 4096
	if v := os.Getenv("FANGCUN_SERVE_PORT"); v != "" {
		if n, e := strconv.Atoi(v); e == nil && n > 0 {
			servePort = n
		}
	}
	registry := units.New(ctx.Done(), logger)
	tunnelSvc := tunnel.New(opts.Paths, settingsSvc, envsSvc, opts.Port, logger)
	overviewSvc.SetTunnelProvider(func() (string, int, bool) {
		cfg := settingsSvc.Get().Tunnel
		return cfg.ServerAddr, cfg.RemotePort, tunnelSvc.Status().Running
	})
	opencodeProc := units.NewProcService(units.ProcSpec{
		ID: "opencode-serve", Name: "OpenCode 引擎", Port: servePort,
		HealthURL:    fmt.Sprintf("http://127.0.0.1:%d/api/session", servePort),
		LogPath:      filepath.Join(opts.Paths.LogsDir, "opencode-serve.log"),
		PIDFile:      filepath.Join(opts.Paths.StateDir, "proc", "opencode-serve.pid"),
		RestartDelay: 3 * time.Second, Logger: logger,
		Command: func() (string, []string, []string, string, error) {
			exe, _, ok := envsSvc.Resolve("opencode")
			if !ok {
				return "", nil, nil, "", errors.New("OpenCode 环境包尚未安装，请在环境管理中下载安装")
			}
			envMap := bridge.OpenCodeEnv(opts.Paths, password)
			// AI 的终端命令继承 OpenCode 进程的环境：把受管运行时的当前 PATH 与
			// JAVA_HOME/ANDROID_HOME 等注入进去，升级后随 OpenCode 重启生效。
			for k, v := range envsSvc.RuntimeEnv() {
				envMap[k] = v
			}
			envList := make([]string, 0, len(envMap))
			for k, v := range envMap {
				envList = append(envList, k+"="+v)
			}
			dir := filepath.Join(opts.Paths.DataDir, "workspace")
			return exe, []string{"serve", "--hostname", "127.0.0.1", "--port", strconv.Itoa(servePort)}, envList, dir, nil
		},
	})
	bridgeSvc := bridge.New(opts.Paths, servePort, password, logger)
	bridgeSvc.SetEnsurer(func() error {
		return registry.Action("opencode-serve", "start")
	})
	registry.Register(tunnelSvc)
	registry.Register(opencodeProc)
	registry.Register(bridgeSvc)
	if !liteEdition() {
		registry.Register(newPostgresService(opts.Paths, envsSvc, logger))
	}
	// 运行时环境升级或回滚后，重启 OpenCode 引擎，让 AI 终端拿到新的 PATH/工具链；
	// 每次启动的环境由 envsSvc.RuntimeEnv() 现解析，不在进程里留旧版本目录。
	bus.Subscribe("envs.changed", func(ev kernel.Event) {
		payload, _ := ev.Payload.(map[string]any)
		if payload == nil {
			return
		}
		// PostgreSQL 由数据库服务自己接启停，换环境包不需要重启 OpenCode。
		if id, _ := payload["id"].(string); id == "postgresql" {
			return
		}
		if _, hasTo := payload["to"]; !hasTo {
			if _, hasFrom := payload["from"]; !hasFrom {
				return
			}
		}
		go func() {
			if err := registry.Action("opencode-serve", "restart"); err != nil {
				logger.Printf("环境变化后重启 OpenCode 失败: %v", err)
			}
		}()
	})
	if !liteEdition() {
		registry.Register(legacy.NewWebsearchService())
		registry.Register(newMcpHubService())
	}
	overviewSvc.SetUnitsProvider(registry)

	legacySvc := legacy.New()
	dbSvc := db.New(logger)
	archiveSvc := archive.New(dbSvc)
	memSvc := memory.New("")
	scheduleSvc, err := schedule.New(
		filepath.Join(opts.Paths.StateDir, "schedule.json"),
		filepath.Join(opts.Paths.StateDir, "schedule-state.json"), logger,
	)
	if err != nil {
		logger.Printf("加载定时任务失败: %v", err)
		return 1
	}
	registerBuiltins(scheduleSvc, opts.Paths, opts.Port, tunnelSvc, registry, reposSvc, bridgeSvc, archiveSvc, memSvc, logger)
	if liteEdition() {
		// Windows 不自动精炼记忆：跨端资产只在 Mac 落账，要精炼由用户手动触发。
		scheduleSvc.SetManualOnly("opencode_distill")
	}
	registry.SetTaskProvider(scheduleSvc)
	registry.SetRuntimeProvider(envsSvc)

	toolsSvc := tools.New()
	registerTools(toolsSvc, opts.Paths, settingsSvc, devicesSvc, workspaceSvc, envsSvc, scheduleSvc, updatesSvc, reposSvc)

	edition := "full"
	if liteEdition() {
		edition = "lite"
	}
	gw := gateway.New(kernel.ServiceName, kernel.Version, edition, bus, logger)
	// Windows 精简版只注册手机端聊天/Agent 资产/文件/环境/更新/隧道核心接口；
	// 其余 Mac 专属或控制台接口保留在 Mac 端，内部服务按需照常运行。
	settingsSvc.Register(gw)
	envsSvc.Register(gw)
	updatesSvc.Register(gw)
	overviewSvc.Register(gw)
	registry.RegisterHTTP(gw)
	if liteEdition() {
		tunnelSvc.RegisterHTTPLite(gw)
	} else {
		tunnelSvc.RegisterHTTP(gw)
	}
	bridgeSvc.Register(gw)
	rules.New(rules.DefaultRoot()).Register(gw)
	skillSvc := skills.New(skills.DefaultRoot(), bridgeSvc.SkillCatalog)
	fileSvc := files.New()
	if liteEdition() {
		skillSvc.RegisterRead(gw)
		fileSvc.RegisterLite(gw)
	} else {
		skillSvc.Register(gw)
		fileSvc.Register(gw)
	}
	autostartSvc.Register(gw)
	memSvc.Register(gw)
	memSvc.RegisterWrite(gw)
	if !liteEdition() {
		devicesSvc.Register(gw)
		workspaceSvc.Register(gw)
		reposSvc.Register(gw)
		scheduleSvc.RegisterHTTP(gw)
		toolsSvc.RegisterHTTP(gw)
		gitsync.New().Register(gw)
		android.New().Register(gw)
		archiveSvc.Register(gw)
		manju.New().Register(gw)
		accessStore := tunnelaccess.New()
		accessStore.Register(gw)
		browser.New().Register(gw)
		h5.New().Register(gw)
		model3d.New().Register(gw)
		portal.Register(gw)
		vaultapi.New().Register(gw)
		legacySvc.Register(gw)
		apiDocsSvc := apidocs.New(accessStore)
		apiDocsSvc.Register(gw)
		downloads.New(downloads.DefaultRoot(), func() (string, int) {
			cfg := settingsSvc.Get().Tunnel
			return cfg.ServerAddr, cfg.RemotePort
		}).Register(gw)
		assetgraph.New(memSvc, apiDocsSvc, registry.Units).Register(gw)
		systeminfo.New().Register(gw)
		logs.New(opts.Paths).Register(gw)
	}
	restartCtl := newRestartController(logger, reposSvc, scheduleSvc)
	gw.POST("/api/v1/restart", "重启方寸后端（排空后退出，由托盘拉起并接管 OpenCode 与隧道）", restartCtl.Handle)
	shutdownCh := make(chan struct{})
	var shutdownOnce sync.Once
	gw.POST("/api/v1/shutdown", "停止方寸服务（托盘退出时调用，一并停掉 OpenCode 与隧道）", func(w http.ResponseWriter, _ *http.Request) {
		gateway.WriteJSON(w, http.StatusAccepted, map[string]any{"ok": true, "stopping": true})
		shutdownOnce.Do(func() { close(shutdownCh) })
	})
	gw.AttachMeta()

	addr := fmt.Sprintf("0.0.0.0:%d", opts.Port)
	ln, err := net.Listen("tcp", addr)
	if err != nil {
		logger.Printf("监听 %s 失败: %v", addr, err)
		return 1
	}
	apiLog := newAPILogWriter()
	srv := &http.Server{Handler: apiLog.wrap(gw), ReadHeaderTimeout: 10 * time.Second}
	restartCtl.setServer(srv)
	updatesSvc.SetRestart(restartCtl.Trigger)
	serveDone := make(chan error, 1)
	go func() { serveDone <- srv.Serve(ln) }()
	registry.StartAll()
	scheduleSvc.Start()
	reposSvc.Start()
	go autoUpdateLoop(ctx, updatesSvc, settingsSvc, logger)
	logger.Printf("方寸 %s 已启动 port=%d data=%s", kernel.Version, opts.Port, opts.Paths.DataDir)

	select {
	case <-ctx.Done():
	case <-shutdownCh:
		logger.Printf("收到退出请求：停止 OpenCode 与隧道")
	case err := <-serveDone:
		if restartCtl.IsRestarting() {
			// 重启路径故意不回收 OpenCode/隧道；等 Trigger 排空后以 75 退出，
			// 否则 main 会跑进下面的 StopAll 把引擎一起带走。
			select {}
		}
		if err != nil && !errors.Is(err, http.ErrServerClosed) {
			logger.Printf("HTTP 服务退出: %v", err)
		}
	}
	reposSvc.Stop()
	scheduleSvc.Stop()
	registry.StopAll()
	sctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = srv.Shutdown(sctx)
	return 0
}

func registerBuiltins(scheduleSvc *schedule.Service, paths kernel.Paths, port int, tunnelSvc *tunnel.Service, registry *units.Registry, reposSvc *repos.Service, bridgeSvc *bridge.Service, archiveSvc *archive.Service, memSvc *memory.Service, logger *kernel.Logger) {
	scheduleSvc.RegisterBuiltin("cleanup.tmp", func(_ context.Context) (any, error) {
		removed := cleanupOld(filepath.Join(paths.DataDir, "tmp"), 24*time.Hour)
		removed += cleanupOld(paths.UpdateDir, 24*time.Hour)
		return fmt.Sprintf("删除 %d 项超期临时文件", removed), nil
	})
	scheduleSvc.RegisterBuiltin("tunnel.ensure", func(_ context.Context) (any, error) {
		st := tunnelSvc.Status()
		if st.Running {
			return "隧道运行中", nil
		}
		if err := tunnelSvc.Start(); err != nil {
			return nil, err
		}
		return "隧道已拉起", nil
	})
	scheduleSvc.RegisterBuiltin("opencode.ensure", func(_ context.Context) (any, error) {
		if err := registry.Action("opencode-serve", "start"); err != nil {
			return nil, err
		}
		return "OpenCode 已就绪", nil
	})
	scheduleSvc.RegisterBuiltin("nightly.run", func(ctx context.Context) (any, error) {
		notes := []string{}
		failed := false
		removed := cleanupOld(filepath.Join(paths.DataDir, "tmp"), 24*time.Hour)
		removed += cleanupOld(paths.UpdateDir, 24*time.Hour)
		if removed > 0 {
			notes = append(notes, fmt.Sprintf("清理临时文件 %d 项", removed))
		} else {
			notes = append(notes, "无超期临时文件")
		}
		if err := registry.Action("opencode-serve", "start"); err != nil {
			failed = true
			notes = append(notes, "OpenCode 启动失败："+err.Error())
		} else {
			notes = append(notes, "OpenCode 已就绪")
		}
		if st := tunnelSvc.Status(); st.Running {
			notes = append(notes, "隧道运行中")
		} else if err := tunnelSvc.Start(); err != nil {
			failed = true
			notes = append(notes, "隧道启动失败："+err.Error())
		} else {
			notes = append(notes, "隧道已拉起")
		}
		if res := tunnelSvc.Checkin("夜间链"); res["ok"] != true {
			failed = true
			notes = append(notes, "隧道签到失败："+fmt.Sprint(res["error"]))
		} else if res["signed"] == true {
			notes = append(notes, "隧道签到："+fmt.Sprint(res["message"]))
		} else {
			failed = true
			notes = append(notes, "隧道签到未签上："+fmt.Sprint(res["message"]))
		}
		summary := strings.Join(notes, " · ")
		if failed {
			return nil, errors.New(summary)
		}
		return summary, nil
	})
	scheduleSvc.RegisterBuiltin("repos.sync", func(ctx context.Context) (any, error) {
		if reposSvc == nil {
			return "仓库服务未启用", nil
		}
		notes := []string{}
		failed := false
		for _, v := range reposSvc.ListViews() {
			id, _ := v["id"].(string)
			if enabled, _ := v["enabled"].(bool); !enabled || id == "" {
				continue
			}
			if _, err := reposSvc.SyncNow(ctx, id); err != nil {
				failed = true
				notes = append(notes, "仓库 "+id+" 同步失败："+err.Error())
			} else {
				notes = append(notes, "仓库 "+id+" 已同步")
			}
		}
		if len(notes) == 0 {
			return "没有启用的仓库", nil
		}
		summary := strings.Join(notes, " · ")
		if failed {
			return nil, errors.New(summary)
		}
		return summary, nil
	})
	scheduleSvc.RegisterBuiltin("opencode.distill", func(ctx context.Context) (any, error) {
		room := memSvc.MakeRoom()
		logger.Printf("提炼前腾容量：%v", room["result"])
		skillBody := ""
		if raw, err := os.ReadFile(filepath.Join(distillAIRoot(), "agent", "assets", "skill", "opencode-session-distill", "SKILL.md")); err == nil {
			skillBody = distill.StripFrontmatter(string(raw))
		}
		engine := distill.New(&distillOps{archive: archiveSvc, memory: memSvc, bridge: bridgeSvc}, distill.Config{
			Port:      port,
			Models:    distill.DefaultModels(),
			SkillBody: skillBody,
			Logf:      logger.Printf,
		})
		ok, result := engine.RunOnce(ctx)
		if !ok {
			return result, errors.New(result)
		}
		return result, nil
	})
}

func cleanupOld(dir string, age time.Duration) int {
	entries, err := os.ReadDir(dir)
	if err != nil {
		return 0
	}
	cutoff := time.Now().Add(-age)
	removed := 0
	for _, e := range entries {
		info, err := e.Info()
		if err != nil {
			continue
		}
		if info.ModTime().Before(cutoff) {
			_ = os.RemoveAll(filepath.Join(dir, e.Name()))
			removed++
		}
	}
	return removed
}

func registerTools(reg *tools.Registry, paths kernel.Paths, settingsSvc *settings.Service,
	devicesSvc *devices.Service, workspaceSvc *workspace.Service, envsSvc *envs.Service,
	scheduleSvc *schedule.Service, updatesSvc *updates.Service, reposSvc *repos.Service) {
	obj := func(props map[string]any, required ...string) map[string]any {
		return map[string]any{"type": "object", "properties": props, "required": required}
	}
	reg.Register(tools.Tool{ID: "backend_status", Name: "方寸状态", Description: "读取方寸版本、平台与协议信息",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"service": kernel.ServiceName, "name": kernel.DisplayName, "version": kernel.Version, "platform": runtime.GOOS}, nil
	})
	reg.Register(tools.Tool{ID: "envs_list", Name: "环境包清单", Description: "列出 OpenCode 等运行环境包及当前版本",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"envs": envsSvc.ListViews()}, nil
	})
	reg.Register(tools.Tool{ID: "envs_check", Name: "检查环境更新", Description: "检查指定环境包是否有新版本",
		InputSchema: obj(map[string]any{"id": map[string]any{"type": "string"}}, "id")}, func(_ context.Context, args map[string]any) (any, error) {
		id, _ := args["id"].(string)
		return envsSvc.Check(id)
	})
	reg.Register(tools.Tool{ID: "envs_update", Name: "更新环境包", Description: "下载校验并安装指定环境包的新版本",
		InputSchema: obj(map[string]any{"id": map[string]any{"type": "string"}, "version": map[string]any{"type": "string"}}, "id")}, func(_ context.Context, args map[string]any) (any, error) {
		id, _ := args["id"].(string)
		version, _ := args["version"].(string)
		res, _, err := envsSvc.Update(id, version)
		return res, err
	})
	reg.Register(tools.Tool{ID: "devices_list", Name: "设备登记表", Description: "列出设备身份登记表（令牌已脱敏）",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"devices": devicesSvc.ListViews()}, nil
	})
	reg.Register(tools.Tool{ID: "workspace_projects", Name: "项目列表", Description: "扫描项目根目录下可管理的工程",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"roots": workspaceSvc.Roots(), "projects": workspaceSvc.Scan()}, nil
	})
	reg.Register(tools.Tool{ID: "schedule_jobs", Name: "定时任务", Description: "列出定时任务及其最近执行结果",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"jobs": scheduleSvc.JobViews()}, nil
	})
	reg.Register(tools.Tool{ID: "schedule", Name: "定时任务", Description: "排班 · 执行记录", Source: "ui",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"jobs": scheduleSvc.JobViews()}, nil
	})
	reg.SetCounter("schedule", func() int {
		n := 0
		for _, job := range scheduleSvc.JobViews() {
			if enabled, _ := job["enabled"].(bool); enabled {
				n++
			}
		}
		return n
	})
	reg.Register(tools.Tool{ID: "update_check", Name: "检查方寸更新", Description: "检查方寸代码更新",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return updatesSvc.Check(true), nil
	})
	reg.Register(tools.Tool{ID: "settings_get", Name: "读取设置", Description: "读取方寸设置",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"settings": settingsSvc.Get()}, nil
	})
	reg.Register(tools.Tool{ID: "repos_list", Name: "仓库同步清单", Description: "列出已对接仓库的配置与同步状态",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"repos": reposSvc.ListViews()}, nil
	})
	reg.Register(tools.Tool{ID: "repos_sync", Name: "立即同步仓库", Description: "对指定仓库立即执行拉取、提交并推送",
		InputSchema: obj(map[string]any{"id": map[string]any{"type": "string"}}, "id")}, func(ctx context.Context, args map[string]any) (any, error) {
		id, _ := args["id"].(string)
		return reposSvc.SyncNow(ctx, id)
	})
	_ = paths
}

func autoUpdateLoop(ctx context.Context, updatesSvc *updates.Service, settingsSvc *settings.Service, logger *kernel.Logger) {
	ticker := time.NewTicker(time.Minute)
	defer ticker.Stop()
	var last time.Time
	for {
		select {
		case <-ctx.Done():
			return
		case now := <-ticker.C:
			st := settingsSvc.Get()
			if !st.AutoCheck {
				continue
			}
			interval := time.Duration(st.CheckInterval) * time.Minute
			if interval <= 0 {
				interval = time.Hour
			}
			if !last.IsZero() && now.Sub(last) < interval {
				continue
			}
			last = now
			info := updatesSvc.Check(true)
			if avail, _ := info["updateAvailable"].(bool); avail {
				msg, _ := info["message"].(string)
				logger.Printf("自动检测到更新: %s", msg)
				platform.Notify("方寸更新", msg)
			}
		}
	}
}

// ---------- tray parent process ----------

type childRunner struct {
	mu       sync.Mutex
	cmd      *exec.Cmd
	quitting bool
	log      *kernel.Logger
	paths    kernel.Paths
	port     int

	repairMu       sync.Mutex
	repairSig      string
	repairAt       time.Time
	healthKills    int
	lastHealthKill time.Time
}

func (c *childRunner) loop(exe string, port int) {
	c.mu.Lock()
	c.port = port
	c.mu.Unlock()
	backoff := 800 * time.Millisecond
	rapidFails := 0
	for {
		c.mu.Lock()
		if c.quitting {
			c.mu.Unlock()
			return
		}
		cmd := exec.Command(exe, "daemon", "--port", strconv.Itoa(port))
		platform.HideConsole(cmd)
		cmd.Env = os.Environ()
		cmd.Stdout = os.Stdout
		cmd.Stderr = os.Stderr
		cmd.Stdin = nil
		if err := cmd.Start(); err != nil {
			c.mu.Unlock()
			c.log.Printf("后台进程启动失败: %v", err)
			rapidFails++
			if rapidFails >= 3 {
				c.reportRepairAsync(port, []string{fmt.Sprintf("后台进程反复启动失败：%v", err)})
			}
			time.Sleep(backoff)
			continue
		}
		startedAt := time.Now()
		pending := readPending(c.paths)
		c.cmd = cmd
		c.mu.Unlock()
		watchCtx, watchCancel := context.WithCancel(context.Background())
		go c.watchChild(watchCtx, cmd, port)

		waitCh := make(chan error, 1)
		go func() { waitCh <- cmd.Wait() }()
		var err error
		rolledBack := false
		if pending != nil {
			ready, exitErr, exited := waitChildReady(port, waitCh, 20*time.Second)
			switch {
			case exited:
				err = exitErr
				c.log.Printf("新版启动失败（%v），回滚旧版", err)
				if rbErr := rollbackPending(c.paths, pending); rbErr != nil {
					c.log.Printf("回滚旧版失败: %v", rbErr)
				} else {
					rolledBack = true
				}
			case ready:
				c.log.Printf("新版启动成功（%s -> %s），确认更新", pending.FromVersion, pending.ToVersion)
				confirmPending(c.paths, pending)
				err = <-waitCh
			default:
				c.log.Printf("新版探活超时，强制结束并回滚旧版")
				_ = cmd.Process.Kill()
				err = <-waitCh
				if rbErr := rollbackPending(c.paths, pending); rbErr != nil {
					c.log.Printf("回滚旧版失败: %v", rbErr)
				} else {
					rolledBack = true
				}
			}
		} else {
			err = <-waitCh
		}
		watchCancel()
		c.mu.Lock()
		c.cmd = nil
		quitting := c.quitting
		c.mu.Unlock()
		if quitting {
			return
		}
		isRestart := cmd.ProcessState != nil && cmd.ProcessState.ExitCode() == exitRestart
		switch {
		case rolledBack:
			c.log.Printf("后台进程已回滚到旧版，稍后重启")
		case isRestart:
			c.log.Printf("后台进程收到重启请求，稍后重新拉起")
		case err != nil:
			c.log.Printf("后台进程退出: %v，稍后重启", err)
		default:
			c.log.Printf("后台进程退出（热更新或正常停止），稍后拉起新版本")
		}
		if time.Since(startedAt) < 3*time.Second && !isRestart && !rolledBack {
			rapidFails++
			if rapidFails >= 3 {
				c.reportRepairAsync(port, []string{fmt.Sprintf("后台进程反复异常退出：%v", err)})
			}
			backoff *= 2
			if backoff > 10*time.Second {
				backoff = 10 * time.Second
			}
		} else {
			if time.Since(startedAt) >= 3*time.Second {
				rapidFails = 0
			}
			backoff = 800 * time.Millisecond
		}
		time.Sleep(backoff)
	}
}

func (c *childRunner) stop() {
	c.mu.Lock()
	if c.quitting {
		c.mu.Unlock()
		return
	}
	c.quitting = true
	cmd := c.cmd
	c.mu.Unlock()
	if cmd == nil || cmd.Process == nil {
		return
	}
	// 先让后端走正常信号清理（会停掉 OpenCode 与隧道），超时才强杀；
	// Windows 没有可投递的优雅终止信号，直接结束子进程（引擎由下次启动按 pidfile 接管）。
	if runtime.GOOS == "windows" {
		// 先请求子进程自己停掉 OpenCode/隧道并退出，再兜底强杀。
		port := c.port
		if port > 0 {
			client := &http.Client{Timeout: 2 * time.Second}
			req, err := http.NewRequest(http.MethodPost, fmt.Sprintf("http://127.0.0.1:%d/api/v1/shutdown", port), strings.NewReader("{}"))
			if err == nil {
				req.Header.Set("Content-Type", "application/json")
				if resp, err := client.Do(req); err == nil {
					_ = resp.Body.Close()
				}
			}
			time.Sleep(600 * time.Millisecond)
		}
		platform.StopProcess(cmd.Process)
		return
	}
	_ = cmd.Process.Signal(syscall.SIGTERM)
	deadline := time.Now().Add(5 * time.Second)
	for time.Now().Before(deadline) {
		if err := cmd.Process.Signal(syscall.Signal(0)); err != nil {
			return
		}
		time.Sleep(100 * time.Millisecond)
	}
	_ = cmd.Process.Kill()
}

func runTrayParent(opts kernel.Options) int {
	if err := opts.Paths.Ensure(); err != nil {
		log.Fatalf("创建数据目录失败: %v", err)
	}
	logger := kernel.NewLogger(opts.Paths.LogFile)
	if err := embedded.Extract(); err != nil {
		logger.Printf("准备内嵌资源失败: %v", err)
	}
	statusURL := fmt.Sprintf("http://127.0.0.1:%d/api/v1/snapshot", opts.Port)
	if resp, err := (&http.Client{Timeout: 500 * time.Millisecond}).Get(statusURL); err == nil {
		_ = resp.Body.Close()
		if resp.StatusCode == http.StatusOK {
			logger.Printf("已有方寸实例在监听 %d，本次启动退出", opts.Port)
			return 0
		}
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	runner := &childRunner{log: logger, paths: opts.Paths}
	go runner.loop(opts.Paths.Executable, opts.Port)

	apiBase := fmt.Sprintf("http://127.0.0.1:%d", opts.Port)
	tray := platform.NewTray()
	cb := platform.TrayCallbacks{
		OpenStatus: func() { _ = platform.OpenURL(apiBase + "/") },
		OpenLogs:   func() { _ = platform.OpenDir(opts.Paths.LogsDir) },
		CheckUpdate: func() {
			go func() {
				title := "方寸 · 检查更新"
				info, err := parentRequest(http.MethodGet, apiBase+"/api/v1/update", nil)
				if err != nil {
					platform.ShowAlert(title, "检查更新失败："+err.Error())
					return
				}
				msg, _ := info["message"].(string)
				avail, _ := info["updateAvailable"].(bool)
				if !avail {
					if msg == "" {
						msg = fmt.Sprintf("已是最新版本 %s", kernel.Version)
					}
					platform.ShowAlert(title, msg)
					return
				}
				if !platform.Confirm(title, msg+"\n\n现在下载并热更新吗？方寸会自动重启，运行环境不受影响。") {
					return
				}
				res, err := parentRequest(http.MethodPost, apiBase+"/api/v1/update/apply", bytes.NewReader([]byte("{}")))
				if err != nil {
					platform.ShowAlert(title, "更新失败："+err.Error())
					return
				}
				text, _ := res["message"].(string)
				if text == "" {
					text = "更新已开始"
				}
				platform.ShowAlert(title, text)
			}()
		},
		Quit: func() {
			runner.stop()
			stop()
			tray.Stop()
		},
	}
	go func() {
		<-ctx.Done()
		runner.stop()
		tray.Stop()
	}()
	_ = tray.Run(ctx, nil, "方寸 · 运行中", cb)
	runner.stop()
	stop()
	return 0
}

func parentRequest(method, url string, body io.Reader) (map[string]any, error) {
	req, err := http.NewRequest(method, url, body)
	if err != nil {
		return nil, err
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := (&http.Client{Timeout: 30 * time.Second}).Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	var out map[string]any
	if err := json.Unmarshal(raw, &out); err != nil {
		return nil, fmt.Errorf("HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(raw)))
	}
	if ok, _ := out["ok"].(bool); !ok && resp.StatusCode >= 400 {
		if msg, _ := out["message"].(string); msg != "" {
			return nil, errors.New(msg)
		}
		return nil, fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return out, nil
}
