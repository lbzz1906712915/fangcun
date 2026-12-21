package main

import (
	"os/exec"
	"strconv"
	"strings"

	"fangcun-guard/internal/feature/units"
)

// mcpHubService 对应旧守护的 mcp-hub 服务槽位：MCP 中枢由 OpenCode 按会话以 stdio 拉起
// （fangcun-backend mcp），守护只按命令行认领并报存活，不代拉也不代杀。
type mcpHubService struct{}

func newMcpHubService() *mcpHubService { return &mcpHubService{} }

func (m *mcpHubService) ID() string   { return "mcp-hub" }
func (m *mcpHubService) Name() string { return "MCP 中枢" }
func (m *mcpHubService) Port() int    { return 0 }
func (m *mcpHubService) Start() error { return nil }
func (m *mcpHubService) Stop() error  { return nil }

func (m *mcpHubService) Status() units.Status {
	pid := findMcpHubPID()
	st := units.Status{PID: pid, Running: pid > 0, Healthy: pid > 0, State: "stopped"}
	if pid > 0 {
		st.State = "running"
	}
	return st
}

func findMcpHubPID() int {
	for _, pattern := range []string{`fangcun-backend mcp`, `scripts/mcp_hub\.py`} {
		out, err := exec.Command("pgrep", "-f", pattern).Output()
		if err != nil {
			continue
		}
		for _, line := range strings.Split(strings.TrimSpace(string(out)), "\n") {
			if pid, err := strconv.Atoi(strings.TrimSpace(line)); err == nil && pid > 0 {
				return pid
			}
		}
	}
	return 0
}
