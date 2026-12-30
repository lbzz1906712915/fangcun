package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"runtime"
	"strconv"
	"sync"
	"sync/atomic"
	"syscall"
	"time"

	"fangcun-guard/internal/db"
	"fangcun-guard/internal/embedded"
	"fangcun-guard/internal/feature/aiadmin"
	"fangcun-guard/internal/feature/archive"
	"fangcun-guard/internal/feature/auth"
	"fangcun-guard/internal/feature/autostart"
	"fangcun-guard/internal/feature/bridge"
	"fangcun-guard/internal/feature/devices"
	"fangcun-guard/internal/feature/distill"
	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/feature/memory"
	"fangcun-guard/internal/feature/modules"
	"fangcun-guard/internal/feature/overview"
	"fangcun-guard/internal/feature/repos"
	"fangcun-guard/internal/feature/schedule"
	"fangcun-guard/internal/feature/sessiondigest"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/feature/skills"
	"fangcun-guard/internal/feature/systeminfo"
	"fangcun-guard/internal/feature/tools"
	"fangcun-guard/internal/feature/tunnel"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/feature/updates"
	"fangcun-guard/internal/feature/workspace"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

// runDaemonWithOptions 是守护后端的单一启动路径；Mac 全量与 Windows 精简版共用同一套装配，
// 差别只在 edition 开关与平台钩子里，不再按系统各写一份主流程。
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
	lite := liteEdition()
	windows := runtime.GOOS == "windows"
	var devicesSvc *devices.Service
	if !lite {
		devicesSvc, err = devices.New(filepath.Join(opts.Paths.StateDir, "devices.json"), bus)
		if err != nil {
			logger.Printf("加载设备登记表失败: %v", err)
			return 1
		}
	}
	var workspaceSvc *workspace.Service
	if !lite {
		workspaceSvc, err = workspace.New(filepath.Join(opts.Paths.StateDir, "workspace.json"), bus)
		if err != nil {
			logger.Printf("加载项目根目录失败: %v", err)
			return 1
		}
	}
	var reposSvc *repos.Service
	if !lite {
		reposSvc, err = repos.New(filepath.Join(opts.Paths.StateDir, "repos.json"), bus, logger)
		if err != nil {
			logger.Printf("加载仓库同步配置失败: %v", err)
			return 1
		}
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
	edition := "full"
	if lite {
		edition = "lite"
	}
	updatesSvc := updates.New(
		func() string { return settingsSvc.Get().UpdateBase },
		func() string { return settingsSvc.Get().UpdateProject },
		opts.Paths, logger,
	)
	var deviceCounter overview.DeviceCounter
	if devicesSvc != nil {
		deviceCounter = devicesSvc
	}
	overviewSvc := overview.New(opts.Port, deviceCounter)
	overviewSvc.SetBus(bus)
	if !windows {
		overviewSvc.SetPeerStore(filepath.Join(opts.Paths.StateDir, "peers.json"))
		overviewSvc.SetMetricsProvider(systeminfo.Metrics)
	}
	overviewSvc.SetAutoRelaunchProvider(func() bool { return settingsSvc.Get().AutoRelaunch })
	authSvc, err := auth.New(filepath.Join(opts.Paths.StateDir, "auth.json"), windows, bus, logger)
	if err != nil {
		logger.Printf("初始化鉴权失败: %v", err)
		return 1
	}
	overviewSvc.SetAuth(authSvc)
	if windows {
		authSvc.SetHostBase(func() string { return settingsSvc.Get().UpdateBase })
	} else {
		authSvc.SetKnownPeerLookup(overviewSvc.HasKnownPeer)
	}
	authSvc.SetSelfRoutes(func() []map[string]any {
		routes, _ := overviewSvc.SelfDevice()["routes"].([]map[string]any)
		return routes
	})
	if !windows {
		bus.Subscribe("auth.changed", func(ev kernel.Event) { overviewSvc.NotifyPeers("auth-sync") })
	}
	autostartSvc := autostart.New(opts.Paths, logger)

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	password, err := bridge.PrepareOpenCode(opts.Paths, lite)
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
	if !windows {
		tunnelSvc.SetNodeTokenLookup(authSvc.NodeTokenFor)
		tunnelSvc.SetPeerNodeSync(func(ip string) { overviewSvc.RewritePeerTunnelIP(ip) })
		updatesSvc.SetPeerBases(func(context.Context) ([]string, error) { return overviewSvc.PeerBases(), nil })
		updatesSvc.SetPeerTokenProvider(tunnelSvc.PeerTokenFor)
	}
	updatesSvc.SetPushPolicy(func() bool { return settingsSvc.Get().AutoCheck }, platform.Notify)
	overviewSvc.SetTunnelProvider(func() (string, int, bool) {
		cfg := settingsSvc.Get().Tunnel
		return cfg.ServerAddr, cfg.RemotePort, tunnelSvc.Status().Running
	})
	opencodeProc := newOpenCodeProc(opts, envsSvc, password, servePort, logger)
	bridgeSvc := bridge.New(opts.Paths, servePort, password, logger)
	bridgeSvc.SetEnsurer(func() error {
		return registry.Action("opencode-serve", "start")
	})
	registry.Register(tunnelSvc)
	registry.Register(opencodeProc)
	registry.Register(bridgeSvc)
	if !lite {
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
	if !lite {
		registry.Register(newMcpHubService())
	}
	overviewSvc.SetUnitsProvider(registry)

	var pullAgentIfStale func(reason string, maxAge time.Duration)
	if !windows {
		var agentPullMu sync.Mutex
		var lastAgentPull atomic.Int64
		pullAgentIfStale = func(reason string, maxAge time.Duration) {
			if reposSvc == nil {
				return
			}
			if now := time.Now().UnixNano(); now-lastAgentPull.Load() < int64(maxAge) {
				return
			}
			if !agentPullMu.TryLock() {
				return
			}
			defer agentPullMu.Unlock()
			lastAgentPull.Store(time.Now().UnixNano())
			cctx, cancel := context.WithTimeout(ctx, 20*time.Second)
			defer cancel()
			if _, err := reposSvc.SyncNow(cctx, "agent"); err != nil {
				logger.Printf("Agent 仓库同步失败[%s]: %v", reason, err)
			}
		}
		bus.Subscribe("repos.synced", func(ev kernel.Event) {
			payload, _ := ev.Payload.(map[string]any)
			if payload == nil {
				return
			}
			if id, _ := payload["id"].(string); id == "agent" {
				overviewSvc.NotifyPeers("agent-updated")
			}
		})
	}

	var archiveSvc *archive.Service
	var aiSvc *aiadmin.Service
	if !lite {
		dbSvc := db.New(logger)
		archiveSvc = archive.New(dbSvc)
		aiSvc = aiadmin.New(dbSvc)
		bridgeSvc.SetSessionDigest(archiveSvc.Digest)
		bridgeSvc.SetImportHooks(archiveSvc.ImportViews, archiveSvc.ImportHistory)
	} else {
		opencodeDB := filepath.Join(opts.Paths.DataDir, "xdg", "data", "opencode", "opencode.db")
		bridgeSvc.SetSessionDigest(func(id string, maxMessages, maxChars int) (map[string]any, error) {
			layout, err := sessiondigest.Layout(opencodeDB, id)
			if err != nil {
				return nil, err
			}
			if layout == "" {
				return nil, fmt.Errorf("会话不存在: %s", id)
			}
			return sessiondigest.Digest(opencodeDB, id, layout, maxMessages, maxChars)
		})
	}
	memSvc := memory.New("")
	if windows {
		memSvc.SetRemoteWriteBase(func() string { return settingsSvc.Get().UpdateBase })
	} else {
		memSvc.SetBeforeRead(func() { pullAgentIfStale("读取记忆", 30*time.Second) })
	}
	memSvc.SetDreamAI(bridgeSvc, distill.DefaultModels())
	var scheduleSvc *schedule.Service
	if !lite {
		scheduleSvc, err = schedule.New(
			filepath.Join(opts.Paths.StateDir, "schedule.json"),
			filepath.Join(opts.Paths.StateDir, "schedule-state.json"), logger,
		)
		if err != nil {
			logger.Printf("加载定时任务失败: %v", err)
			return 1
		}
		registerBuiltins(scheduleSvc, opts.Paths, opts.Port, tunnelSvc, registry, reposSvc, bridgeSvc, archiveSvc, memSvc, aiSvc, logger)
		registry.SetTaskProvider(scheduleSvc)
	}
	registry.SetRuntimeProvider(envsSvc)

	var toolsSvc *tools.Registry
	if !lite {
		toolsSvc = tools.New()
		registerTools(toolsSvc, settingsSvc, devicesSvc, workspaceSvc, envsSvc, scheduleSvc, updatesSvc, reposSvc)
	}
	skillSvc := skills.New(skills.DefaultRoot(), bridgeSvc.SkillCatalog)

	modulesSvc := modules.New(moduleDefs(moduleDeps{
		lite: lite, opts: opts,
		settingsSvc: settingsSvc, envsSvc: envsSvc, updatesSvc: updatesSvc,
		overviewSvc: overviewSvc, autostartSvc: autostartSvc, registry: registry,
		tunnelSvc: tunnelSvc, bridgeSvc: bridgeSvc, skillSvc: skillSvc, memSvc: memSvc,
		host: hostDeps{
			devicesSvc: devicesSvc, workspaceSvc: workspaceSvc, reposSvc: reposSvc,
			scheduleSvc: scheduleSvc, toolsSvc: toolsSvc, archiveSvc: archiveSvc, aiSvc: aiSvc,
		},
	}), edition, runtime.GOOS, bus)
	envsSvc.SetRuntimeGate(modulesSvc.RuntimeGate)
	pkgOpts := modules.PackageOptions{
		ModulesDir: opts.Paths.ModulesDir,
		UpdateDir:  opts.Paths.UpdateDir,
		LogsDir:    opts.Paths.LogsDir,
		StateDir:   opts.Paths.StateDir,
		DataDir:    opts.Paths.DataDir,
		RuntimeDir: opts.Paths.RuntimeDir,
		BaseURL:    func() string { return settingsSvc.Get().UpdateBase },
		Logger:     logger,
		InstallRuntime: func(id string) error {
			if !envsSvc.HasRuntime(id) {
				return nil
			}
			_, _, err := envsSvc.Update(id, "")
			return err
		},
		RemoveRuntime: func(id string) error {
			if !envsSvc.HasRuntime(id) {
				return nil
			}
			return envsSvc.Uninstall(id)
		},
		RuntimeBin: func(id string) (string, bool) {
			bin, _, ok := envsSvc.Resolve(id)
			return bin, ok
		},
		ControlPort: opts.Port,
	}
	if !windows {
		pkgOpts.LocalBaseURL = fmt.Sprintf("http://127.0.0.1:%d", opts.Port)
		pkgOpts.PeerBases = func(context.Context) ([]string, error) { return overviewSvc.PeerBases(), nil }
		pkgOpts.PeerToken = tunnelSvc.PeerTokenFor
	}
	modulesSvc.SetPackageOptions(pkgOpts)

	// 内置能力由模块表统一挂载，独立包进程就绪后按前缀反代接入同一网关。
	gw := gateway.New(kernel.ServiceName, kernel.Version, edition, bus, logger)
	modulesSvc.Mount(gw)
	overviewSvc.RegisterCore(gw)
	envsSvc.RegisterInternal(gw)
	registry.RegisterHTTP(gw)
	authSvc.Register(gw)
	var repoStop, schedStop restartStopper
	if reposSvc != nil {
		repoStop = reposSvc
	}
	if scheduleSvc != nil {
		schedStop = scheduleSvc
	}
	restartCtl := newRestartController(logger, repoStop, schedStop)
	restartCtl.SetBeforeExit(modulesSvc.Stop)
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
	ingressLn, err := listenTunnelIngress(opts.Port)
	if err != nil {
		logger.Printf("监听隧道鉴权入口失败: %v", err)
		return 1
	}
	tunnelSvc.SetIngressPort(ingressLn.Addr().(*net.TCPAddr).Port)
	apiLog := newAPILogWriter()
	srv := &http.Server{Handler: authSvc.Wrap(apiLog.wrap(gw), true, false), ReadHeaderTimeout: 10 * time.Second}
	tunnelSrv := &http.Server{Handler: authSvc.Wrap(gw, false, true), ReadHeaderTimeout: 10 * time.Second}
	restartCtl.setServer(srv)
	updatesSvc.SetRestart(restartCtl.Trigger)
	serveDone := make(chan error, 1)
	go func() {
		serveDone <- tunnelSrv.Serve(ingressLn)
	}()
	go func() { serveDone <- srv.Serve(ln) }()
	if !windows {
		go func() {
			cctx, cancel := context.WithTimeout(ctx, 20*time.Second)
			defer cancel()
			if changed, err := tunnelSvc.SyncFromPanel(cctx); err != nil {
				logger.Printf("88FRP 节点对齐失败: %v", err)
			} else if changed {
				logger.Printf("启动已对齐 88FRP 当前节点")
			}
		}()
		if reposSvc != nil {
			go func() {
				cctx, cancel := context.WithTimeout(ctx, 60*time.Second)
				defer cancel()
				if _, err := reposSvc.SyncNow(cctx, "agent"); err != nil {
					logger.Printf("启动拉取 Agent 仓库失败: %v", err)
				}
			}()
		}
	} else {
		prepareLiteClient(ctx, opts, envsSvc, logger)
	}
	registry.StartAll()
	if windows {
		startLiteClient(ctx, opts, envsSvc, settingsSvc, authSvc, overviewSvc, logger)
	}
	if scheduleSvc != nil {
		scheduleSvc.Start()
	}
	if reposSvc != nil {
		reposSvc.Start()
	}
	go checkUpdateOnStartup(ctx, updatesSvc, settingsSvc, logger)
	if !lite {
		go tunnelPatrolLoop(ctx, tunnelSvc, logger)
	}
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
	if reposSvc != nil {
		reposSvc.Stop()
	}
	if scheduleSvc != nil {
		scheduleSvc.Stop()
	}
	modulesSvc.Stop()
	registry.StopAll()
	sctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	_ = srv.Shutdown(sctx)
	_ = tunnelSrv.Shutdown(sctx)
	return 0
}

func newOpenCodeProc(opts kernel.Options, envsSvc *envs.Service, password string, servePort int, logger *kernel.Logger) *units.ProcService {
	return units.NewProcService(units.ProcSpec{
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
}

func tunnelPatrolLoop(ctx context.Context, svc *tunnel.Service, logger *kernel.Logger) {
	wait := 45 * time.Second
	for {
		timer := time.NewTimer(wait)
		select {
		case <-ctx.Done():
			timer.Stop()
			return
		case <-timer.C:
		}
		if st := svc.Status(); st.Running {
			res, err := svc.PatrolIfStale(ctx, 5*time.Minute)
			if err != nil {
				logger.Printf("隧道巡检失败: %v (%v)", err, res["message"])
			} else if fmt.Sprint(res["action"]) != "skipped" {
				logger.Printf("隧道巡检：%v", res["message"])
			}
		}
		wait = 30 * time.Minute
	}
}
