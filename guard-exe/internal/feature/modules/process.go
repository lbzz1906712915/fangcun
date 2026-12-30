package modules

import (
	"crypto/rand"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httputil"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
	"fangcun-guard/internal/platform"
)

func (m *Manager) randomToken() string {
	b := make([]byte, 24)
	_, _ = rand.Read(b)
	return hex.EncodeToString(b)
}

func freePort() (int, error) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		return 0, err
	}
	port := ln.Addr().(*net.TCPAddr).Port
	_ = ln.Close()
	return port, nil
}

func (m *Manager) spawn(inst InstalledPackage, port int, token string, logFile io.Writer) (*exec.Cmd, chan error, error) {
	bin := filepath.Join(inst.Dir, filepath.FromSlash(inst.Entry))
	if st, err := os.Stat(bin); err != nil || st.IsDir() {
		return nil, nil, fmt.Errorf("找不到模块入口程序: %s", bin)
	}
	args := append([]string(nil), inst.Manifest.Args...)
	cmd := exec.Command(bin, args...)
	cmd.Dir = inst.Dir
	platform.HideConsole(cmd)
	prepareProcess(cmd)
	env := os.Environ()
	add := func(k, v string) {
		if strings.TrimSpace(v) != "" {
			env = append(env, k+"="+v)
		}
	}
	add("FANGCUN_MODULE_ID", inst.ID)
	add("FANGCUN_MODULE_PORT", fmt.Sprintf("%d", port))
	add("FANGCUN_MODULE_TOKEN", token)
	add("FANGCUN_MODULE_DIR", inst.Dir)
	add("FANGCUN_DATA_DIR", m.opts.DataDir)
	add("FANGCUN_STATE_DIR", m.opts.StateDir)
	add("FANGCUN_RUNTIME_DIR", m.opts.RuntimeDir)
	if m.opts.ControlPort > 0 {
		add("FANGCUN_BASE_URL", fmt.Sprintf("http://127.0.0.1:%d", m.opts.ControlPort))
	}
	if m.opts.RuntimeBin != nil {
		for id, key := range map[string]string{"node": "FANGCUN_NODE_BIN", "python": "FANGCUN_PYTHON_BIN"} {
			if p, ok := m.opts.RuntimeBin(id); ok && p != "" {
				add(key, p)
			}
		}
	}
	cmd.Env = env
	cmd.Stdout = logFile
	cmd.Stderr = logFile
	cmd.Stdin = nil
	if err := cmd.Start(); err != nil {
		return nil, nil, err
	}
	waitCh := make(chan error, 1)
	go func() { waitCh <- cmd.Wait() }()
	return cmd, waitCh, nil
}

func (m *Manager) healthy(port int, token, healthPath string) bool {
	client := &http.Client{Timeout: 2 * time.Second}
	req, err := http.NewRequest(http.MethodGet, fmt.Sprintf("http://127.0.0.1:%d%s", port, healthPath), nil)
	if err != nil {
		return false
	}
	req.Header.Set(modulekit.TokenHeader, token)
	resp, err := client.Do(req)
	if err != nil {
		return false
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 1024))
	return resp.StatusCode >= 200 && resp.StatusCode < 300
}

func (m *Manager) waitHealthy(inst InstalledPackage, port int, token string, waitCh chan error) error {
	deadline := time.Now().Add(15 * time.Second)
	hp := inst.Manifest.healthPath()
	for {
		if m.healthy(port, token, hp) {
			return nil
		}
		select {
		case err := <-waitCh:
			if err != nil {
				return fmt.Errorf("模块进程提前退出: %v", err)
			}
			return errors.New("模块进程提前退出")
		default:
		}
		if time.Now().After(deadline) {
			return fmt.Errorf("模块健康检查超时: %s", hp)
		}
		time.Sleep(150 * time.Millisecond)
	}
}

func (m *Manager) mountProxy(inst InstalledPackage, port int, token string, logFile *os.File) {
	prefixes := inst.Manifest.prefixes()
	if len(prefixes) == 0 {
		return
	}
	target := &url.URL{Scheme: "http", Host: fmt.Sprintf("127.0.0.1:%d", port)}
	proxy := httputil.NewSingleHostReverseProxy(target)
	base := proxy.Director
	proxy.Director = func(r *http.Request) {
		base(r)
		r.Header.Set(modulekit.TokenHeader, token)
		r.Host = target.Host
	}
	proxy.ErrorHandler = func(w http.ResponseWriter, _ *http.Request, err error) {
		gateway.WriteJSON(w, http.StatusBadGateway, map[string]any{
			"ok": false, "error": "module-unavailable", "message": "模块进程不可用：" + err.Error(),
		})
	}
	// 宿主网关已经写过一份 CORS 头，模块进程自己的那份不再重复落回响应。
	proxy.ModifyResponse = func(resp *http.Response) error {
		for _, h := range []string{"Access-Control-Allow-Origin", "Access-Control-Allow-Headers", "Access-Control-Allow-Methods"} {
			resp.Header.Del(h)
		}
		return nil
	}
	m.mu.Lock()
	gw := m.gw
	m.mu.Unlock()
	if gw == nil {
		return
	}
	view := gw.WithModule(inst.ID)
	for _, p := range prefixes {
		view.HandlePrefix(p, inst.Name+"（独立模块包）", proxy)
	}
}

func (m *Manager) logPath(id string) string {
	return filepath.Join(m.opts.LogsDir, "modules", id+".log")
}

func (m *Manager) startPackage(inst InstalledPackage) error {
	port, err := freePort()
	if err != nil {
		return fmt.Errorf("分配模块端口失败: %w", err)
	}
	token := m.randomToken()
	if err := os.MkdirAll(filepath.Dir(m.logPath(inst.ID)), 0o755); err != nil {
		return err
	}
	logFile, err := os.OpenFile(m.logPath(inst.ID), os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	if err != nil {
		return err
	}
	cmd, waitCh, err := m.spawn(inst, port, token, logFile)
	if err != nil {
		_ = logFile.Close()
		return err
	}
	if err := m.waitHealthy(inst, port, token, waitCh); err != nil {
		stopProcess(cmd)
		_ = logFile.Close()
		return err
	}
	proc := &managedProc{
		cmd: cmd, port: port, token: token, prefixes: inst.Manifest.prefixes(),
		logFile: logFile, stopCh: make(chan struct{}), doneCh: make(chan struct{}),
	}
	m.mountProxy(inst, port, token, logFile)
	m.mu.Lock()
	if m.stopped {
		m.mu.Unlock()
		stopProcess(cmd)
		_ = logFile.Close()
		return errors.New("后端正在退出")
	}
	m.procs[inst.ID] = proc
	delete(m.lastErr, inst.ID)
	m.mu.Unlock()
	go m.supervise(inst, proc, waitCh)
	return nil
}

func (m *Manager) supervise(inst InstalledPackage, proc *managedProc, waitCh chan error) {
	defer close(proc.doneCh)
	backoff := 2 * time.Second
	for {
		ticker := time.NewTicker(15 * time.Second)
		failedHealth := 0
		exited := false
		for !exited {
			select {
			case <-proc.stopCh:
				// 等进程真正退出再返回，避免 Windows 上模块 exe 的文件句柄还没释放就开始换目录。
				select {
				case <-waitCh:
				case <-time.After(5 * time.Second):
				}
				ticker.Stop()
				return
			case err := <-waitCh:
				exited = true
				m.logf("模块 %s 进程退出: %v", inst.ID, err)
			case <-ticker.C:
				if m.healthy(proc.port, proc.token, inst.Manifest.healthPath()) {
					failedHealth = 0
					continue
				}
				failedHealth++
				if failedHealth >= 2 {
					m.logf("模块 %s 健康检查连续失败，重启进程", inst.ID)
					proc.mu.Lock()
					cmd := proc.cmd
					proc.mu.Unlock()
					stopProcess(cmd)
				}
			}
		}
		ticker.Stop()
		select {
		case <-proc.stopCh:
			return
		default:
		}
		for {
			select {
			case <-proc.stopCh:
				return
			case <-time.After(backoff):
			}
			cmd, nextWait, err := m.spawn(inst, proc.port, proc.token, proc.logFile)
			if err != nil {
				m.logf("模块 %s 重启失败: %v", inst.ID, err)
				if backoff < 30*time.Second {
					backoff *= 2
				}
				continue
			}
			proc.mu.Lock()
			proc.cmd = cmd
			proc.mu.Unlock()
			if err := m.waitHealthy(inst, proc.port, proc.token, nextWait); err != nil {
				m.logf("模块 %s 重启后未就绪: %v", inst.ID, err)
				stopProcess(cmd)
				if backoff < 30*time.Second {
					backoff *= 2
				}
				continue
			}
			waitCh = nextWait
			backoff = 2 * time.Second
			m.logf("模块 %s 已重新拉起", inst.ID)
			break
		}
	}
}

func (m *Manager) stopRunning(id string) {
	m.mu.Lock()
	proc := m.procs[id]
	if proc == nil {
		m.mu.Unlock()
		return
	}
	delete(m.procs, id)
	gw := m.gw
	m.mu.Unlock()
	if gw != nil {
		for _, p := range proc.prefixes {
			gw.RemovePrefix(p)
		}
	}
	proc.mu.Lock()
	if !proc.stopped {
		proc.stopped = true
		close(proc.stopCh)
	}
	cmd := proc.cmd
	proc.mu.Unlock()
	stopProcess(cmd)
	select {
	case <-proc.doneCh:
	case <-time.After(5 * time.Second):
	}
	_ = proc.logFile.Close()
}

func (m *Manager) ensureRunning(id string) {
	m.mu.Lock()
	if m.stopped || m.procs[id] != nil || m.starting[id] || m.installing[id] {
		m.mu.Unlock()
		return
	}
	inst, ok := m.registry[id]
	if !ok {
		m.mu.Unlock()
		return
	}
	m.starting[id] = true
	m.mu.Unlock()
	err := m.startPackage(inst)
	m.mu.Lock()
	delete(m.starting, id)
	if err != nil {
		m.lastErr[id] = err.Error()
		m.logf("模块 %s 启动失败: %v", id, err)
	} else {
		delete(m.lastErr, id)
	}
	m.mu.Unlock()
}

func (m *Manager) StartInstalled() {
	m.mu.Lock()
	m.stopped = false
	ids := make([]string, 0, len(m.registry))
	for id := range m.registry {
		ids = append(ids, id)
	}
	m.mu.Unlock()
	for _, id := range ids {
		go m.ensureRunning(id)
	}
	// 启动时同步一次索引作为离线兜底；之后的更新只由主机推送触发，不再定时轮询。
	go func() {
		if err := m.RefreshIndex(0, 20*time.Second); err != nil {
			m.logf("启动同步模块索引失败: %v", err)
		}
	}()
}

func (m *Manager) StopAll() {
	m.mu.Lock()
	if m.stopped {
		m.mu.Unlock()
		return
	}
	m.stopped = true
	ids := make([]string, 0, len(m.procs))
	for id := range m.procs {
		ids = append(ids, id)
	}
	m.mu.Unlock()
	for _, id := range ids {
		m.stopRunning(id)
	}
}
