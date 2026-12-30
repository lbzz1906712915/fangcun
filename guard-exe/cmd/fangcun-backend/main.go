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
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"

	"fangcun-guard/internal/embedded"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/feature/updates"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/mcp"
	"fangcun-guard/internal/platform"
)

// liteEdition 在 Windows 上返回 true；FANGCUN_LITE=1 供本机回归检查精简路由集。
func liteEdition() bool {
	return runtime.GOOS == "windows" || os.Getenv("FANGCUN_LITE") == "1"
}

func main() {
	// 各工具缓存统一收进 assets/cache：先写进进程环境，之后拉起的进程都继承
	kernel.ApplyCacheEnv()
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

// checkUpdateOnStartup 启动后检查一次版本作为离线期间漏推的兜底；运行中由主机推送更新通知，不再定时轮询。
func checkUpdateOnStartup(ctx context.Context, updatesSvc *updates.Service, settingsSvc *settings.Service, logger *kernel.Logger) {
	timer := time.NewTimer(3 * time.Second)
	defer timer.Stop()
	select {
	case <-ctx.Done():
		return
	case <-timer.C:
	}
	if !settingsSvc.Get().AutoCheck {
		return
	}
	info := updatesSvc.Check(true)
	if avail, _ := info["updateAvailable"].(bool); avail {
		msg, _ := info["message"].(string)
		logger.Printf("启动检测到更新: %s", msg)
		platform.Notify("方寸更新", msg)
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
		Pair:       func() { _ = platform.OpenURL(apiBase + "/pair") },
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
