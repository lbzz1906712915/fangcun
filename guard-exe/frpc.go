package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

func frpcConfigText() string {
	return fmt.Sprintf(`serverAddr = "%s"
serverPort = %d
user = "%s"
loginFailExit = false

transport.heartbeatInterval = 10
transport.heartbeatTimeout = 60

[[proxies]]
type = "tcp"
name = "%s"
localIP = "127.0.0.1"
localPort = %d
remotePort = %d
transport.useEncryption = true
transport.useCompression = true
`, frpServer, frpServerPort, frpUser, frpProxyName, config().Port, frpRemotePort)
}

type FrpcManager struct {
	mu       sync.Mutex
	cmd      *exec.Cmd
	stopping bool
}

var frpcMgr = &FrpcManager{}

func ensureFrpc() (string, error) {
	exe := filepath.Join(appPaths().RuntimeDir, "tunnel", frpcVersion, "netrelay.exe")
	if err := extractAsset("assets/frpc.exe.gz", exe); err != nil {
		return "", err
	}
	return exe, nil
}

func (m *FrpcManager) start() error {
	exe, err := ensureFrpc()
	if err != nil {
		return fmt.Errorf("解压隧道组件失败: %w", err)
	}
	cfg := filepath.Join(appPaths().StateDir, "tunnel.toml")
	if err := os.WriteFile(cfg, []byte(frpcConfigText()), 0o600); err != nil {
		return err
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.cmd != nil && m.cmd.Process != nil {
		return nil
	}
	logPath := filepath.Join(appPaths().LogsDir, "tunnel.log")
	lf, err := os.OpenFile(logPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	if err != nil {
		return err
	}
	cmd := exec.Command(exe, "-c", cfg)
	cmd.Stdout = lf
	cmd.Stderr = lf
	cmd.Env = append(os.Environ(), "NO_PROXY=*", "no_proxy=*")
	hideCmd(cmd)
	if err := cmd.Start(); err != nil {
		lf.Close()
		return fmt.Errorf("启动隧道组件失败: %w", err)
	}
	m.cmd = cmd
	logf("隧道组件已启动 pid=%d", cmd.Process.Pid)
	go func(c *exec.Cmd) {
		_ = c.Wait()
		_ = lf.Close()
		m.mu.Lock()
		if m.cmd == c {
			m.cmd = nil
		}
		stopping := m.stopping
		m.mu.Unlock()
		if !stopping {
			logf("隧道组件退出，2 秒后重启")
			time.Sleep(2 * time.Second)
			_ = m.start()
		}
	}(cmd)
	return nil
}

func (m *FrpcManager) stop() {
	m.mu.Lock()
	m.stopping = true
	cmd := m.cmd
	m.cmd = nil
	m.mu.Unlock()
	if cmd != nil && cmd.Process != nil {
		_ = cmd.Process.Kill()
	}
}

func (m *FrpcManager) running() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.cmd != nil && m.cmd.Process != nil
}

func frpcVersionInfo() string {
	return strings.TrimSpace(frpcVersion)
}
