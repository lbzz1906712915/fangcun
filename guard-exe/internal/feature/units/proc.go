package units

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

// CommandResolver is called on every (re)start so a runtime environment update
// or config change takes effect without rebuilding the service.
type CommandResolver func() (exe string, args []string, env []string, dir string, err error)

type ProcSpec struct {
	ID           string
	Name         string
	Port         int
	HealthURL    string
	ProcessOnly  bool
	LogPath      string
	PIDFile      string
	RestartDelay time.Duration
	Command      CommandResolver
	Logger       *kernel.Logger
}

type ProcService struct {
	spec ProcSpec

	mu       sync.Mutex
	cancel   context.CancelFunc
	done     chan struct{}
	cmd      *exec.Cmd
	running  bool
	pid      int
	started  string
	lastErr  string
	detail   string
	stopping bool
}

func NewProcService(spec ProcSpec) *ProcService {
	if spec.RestartDelay <= 0 {
		spec.RestartDelay = 3 * time.Second
	}
	return &ProcService{spec: spec}
}

func (p *ProcService) ID() string   { return p.spec.ID }
func (p *ProcService) Name() string { return p.spec.Name }
func (p *ProcService) Port() int    { return p.spec.Port }

func (p *ProcService) Start() error {
	p.mu.Lock()
	if p.running {
		p.mu.Unlock()
		return nil
	}
	if p.spec.Command == nil {
		p.running = false
		p.lastErr = "未配置启动命令"
		p.mu.Unlock()
		return errors.New(p.lastErr)
	}
	if _, _, _, _, err := p.spec.Command(); err != nil {
		p.lastErr = err.Error()
		p.mu.Unlock()
		if p.spec.Logger != nil {
			p.spec.Logger.Printf("服务 %s 无法启动: %v", p.spec.ID, err)
		}
		return err
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	p.cancel = cancel
	p.done = done
	p.running = true
	p.stopping = false
	p.lastErr = ""
	p.mu.Unlock()
	go p.loop(ctx, done)
	return nil
}

func (p *ProcService) loop(ctx context.Context, done chan struct{}) {
	defer close(done)
	for {
		if ctx.Err() != nil {
			break
		}
		// 方寸后端重启时把 OpenCode/隧道留给新进程：先认领 pidfile 里仍存活且健康的进程。
		if pid := p.adoptExisting(); pid > 0 {
			if p.spec.Logger != nil {
				p.spec.Logger.Printf("服务 %s 接管已有进程 pid=%d", p.spec.ID, pid)
			}
			p.waitAdopted(ctx, pid)
			p.removePID(pid)
			p.mu.Lock()
			if p.pid == pid {
				p.pid = 0
				p.cmd = nil
				p.started = ""
			}
			p.mu.Unlock()
			if ctx.Err() != nil {
				break
			}
			p.setError(errors.New("接管进程已退出"))
			if !sleepCtx(ctx, p.spec.RestartDelay) {
				break
			}
			continue
		}
		exe, args, env, dir, err := p.spec.Command()
		if err != nil {
			p.setError(err)
			if !sleepCtx(ctx, p.spec.RestartDelay) {
				break
			}
			continue
		}
		cmd := exec.Command(exe, args...)
		platform.HideConsole(cmd)
		cmd.Dir = dir
		if len(env) > 0 {
			cmd.Env = append(os.Environ(), env...)
		}
		var lf *os.File
		if p.spec.LogPath != "" {
			_ = os.MkdirAll(filepath.Dir(p.spec.LogPath), 0o755)
			var lerr error
			lf, lerr = os.OpenFile(p.spec.LogPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
			if lerr == nil {
				cmd.Stdout = lf
				cmd.Stderr = lf
			}
		}
		if err := cmd.Start(); err != nil {
			if lf != nil {
				_ = lf.Close()
			}
			p.setError(fmt.Errorf("启动失败: %w", err))
			if !sleepCtx(ctx, p.spec.RestartDelay) {
				break
			}
			continue
		}
		pid := 0
		if cmd.Process != nil {
			pid = cmd.Process.Pid
		}
		p.mu.Lock()
		p.cmd = cmd
		p.pid = pid
		p.started = time.Now().Format(time.RFC3339)
		p.lastErr = ""
		p.detail = ""
		p.mu.Unlock()
		p.writePID(pid)
		if p.spec.Logger != nil {
			p.spec.Logger.Printf("服务 %s 已启动 pid=%d", p.spec.ID, pid)
		}
		err = cmd.Wait()
		p.removePID(pid)
		if lf != nil {
			_ = lf.Close()
		}
		p.mu.Lock()
		if p.cmd == cmd {
			p.cmd = nil
			p.pid = 0
		}
		p.mu.Unlock()
		if ctx.Err() != nil {
			break
		}
		if err != nil {
			p.setError(fmt.Errorf("进程退出: %w", err))
		} else {
			p.setError(errors.New("进程已退出"))
		}
		if !sleepCtx(ctx, p.spec.RestartDelay) {
			break
		}
	}
	p.mu.Lock()
	p.running = false
	p.pid = 0
	p.cmd = nil
	p.mu.Unlock()
}

func (p *ProcService) setError(err error) {
	p.mu.Lock()
	p.lastErr = err.Error()
	p.mu.Unlock()
	if p.spec.Logger != nil {
		p.spec.Logger.Printf("服务 %s: %v", p.spec.ID, err)
	}
}

func sleepCtx(ctx context.Context, d time.Duration) bool {
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-ctx.Done():
		return false
	case <-t.C:
		return true
	}
}

func (p *ProcService) Stop() error {
	p.mu.Lock()
	cancel := p.cancel
	cmd := p.cmd
	done := p.done
	pid := p.pid
	p.stopping = true
	p.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	if cmd != nil && cmd.Process != nil {
		_ = cmd.Process.Kill()
	} else if pid > 0 {
		if proc, err := os.FindProcess(pid); err == nil {
			_ = proc.Kill()
		}
	}
	if done != nil {
		select {
		case <-done:
		case <-time.After(5 * time.Second):
		}
	}
	return nil
}

func (p *ProcService) writePID(pid int) {
	if p.spec.PIDFile == "" || pid <= 0 {
		return
	}
	_ = os.MkdirAll(filepath.Dir(p.spec.PIDFile), 0o755)
	tmp := p.spec.PIDFile + ".tmp"
	if err := os.WriteFile(tmp, []byte(strconv.Itoa(pid)), 0o600); err == nil {
		_ = os.Rename(tmp, p.spec.PIDFile)
	}
}

func (p *ProcService) readPID() int {
	if p.spec.PIDFile == "" {
		return 0
	}
	raw, err := os.ReadFile(p.spec.PIDFile)
	if err != nil {
		return 0
	}
	pid, _ := strconv.Atoi(strings.TrimSpace(string(raw)))
	return pid
}

func (p *ProcService) removePID(pid int) {
	if p.spec.PIDFile == "" {
		return
	}
	if cur := p.readPID(); cur == 0 || cur == pid {
		_ = os.Remove(p.spec.PIDFile)
	}
}

func (p *ProcService) adoptExisting() int {
	pid := p.readPID()
	if pid <= 0 || !processAlive(pid) {
		return 0
	}
	if !p.probeHealthy() {
		return 0
	}
	p.mu.Lock()
	p.cmd = nil
	p.pid = pid
	p.running = true
	p.stopping = false
	p.lastErr = ""
	p.started = time.Now().Format(time.RFC3339)
	p.detail = "已接管运行中的进程"
	p.mu.Unlock()
	return pid
}

func (p *ProcService) waitAdopted(ctx context.Context, pid int) {
	t := time.NewTicker(500 * time.Millisecond)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			if !processAlive(pid) {
				return
			}
		}
	}
}

func (p *ProcService) probeHealthy() bool {
	if p.spec.HealthURL != "" {
		resp, err := (&http.Client{Timeout: time.Second}).Get(p.spec.HealthURL)
		if err != nil {
			return false
		}
		_ = resp.Body.Close()
		return resp.StatusCode < 500
	}
	if p.spec.Port > 0 {
		conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", p.spec.Port), time.Second)
		if err != nil {
			return false
		}
		_ = conn.Close()
	}
	return true
}

func (p *ProcService) Status() Status {
	p.mu.Lock()
	running := p.running && p.pid != 0
	pid := p.pid
	started := p.started
	lastErr := p.lastErr
	detail := p.detail
	p.mu.Unlock()
	st := Status{Running: running, PID: pid, StartedAt: started, LastError: lastErr, Detail: detail}
	if !running {
		st.State = "stopped"
		st.Healthy = false
		if lastErr != "" {
			st.State = "failed"
		}
		return st
	}
	st.State = "running"
	if p.spec.ProcessOnly {
		st.Healthy = true
		return st
	}
	if p.spec.HealthURL != "" {
		client := &http.Client{Timeout: 800 * time.Millisecond}
		resp, err := client.Get(p.spec.HealthURL)
		if err == nil {
			_ = resp.Body.Close()
			st.Healthy = resp.StatusCode < 500
		}
	} else if p.spec.Port > 0 {
		addr := fmt.Sprintf("127.0.0.1:%d", p.spec.Port)
		conn, err := net.DialTimeout("tcp", addr, 800*time.Millisecond)
		if err == nil {
			st.Healthy = true
			_ = conn.Close()
		}
	} else {
		st.Healthy = true
	}
	if !st.Healthy {
		st.Detail = "进程在跑但健康探测未通过"
	}
	return st
}

func envWith(extra map[string]string) []string {
	if len(extra) == 0 {
		return nil
	}
	out := make([]string, 0, len(extra))
	for k, v := range extra {
		out = append(out, k+"="+v)
	}
	return out
}

func mergeEnv(base []string, extra map[string]string) []string {
	out := append([]string(nil), base...)
	for k, v := range extra {
		replaced := false
		for i, kv := range out {
			if strings.HasPrefix(kv, k+"=") {
				out[i] = k + "=" + v
				replaced = true
				break
			}
		}
		if !replaced {
			out = append(out, k+"="+v)
		}
	}
	return out
}

var _ = runtime.GOOS
