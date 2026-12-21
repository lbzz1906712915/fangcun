package legacy

import (
	"os/exec"
	"strconv"
	"strings"
	"time"

	"fangcun-guard/internal/feature/units"
)

// WebsearchService 把旧的联网搜索上游（open-websearch node 守护进程）接回服务清单。
// 进程本身由 legacy.ensureWebsearch 按需拉起，这里只负责启停与探活口径统一。
type WebsearchService struct {
	svc *Service
}

func NewWebsearchService() *WebsearchService { return &WebsearchService{svc: New()} }

func (w *WebsearchService) ID() string   { return "websearch" }
func (w *WebsearchService) Name() string { return "联网搜索" }
func (w *WebsearchService) Port() int    { return websearchPort }
func (w *WebsearchService) Start() error { return w.svc.ensureWebsearch() }
func (w *WebsearchService) Stop() error  { return w.svc.stopWebsearch() }

func (w *WebsearchService) Status() units.Status {
	healthy := w.svc.websearchHealthy()
	pid := w.svc.websearchPID()
	if pid == 0 {
		pid = findWebsearchPID()
	}
	running := healthy || pid > 0
	st := units.Status{PID: pid, Running: running, Healthy: healthy, State: "stopped"}
	if running {
		st.State = "running"
	}
	if running && !healthy {
		st.Detail = "进程在跑但健康探测未通过"
	}
	return st
}

func findWebsearchPID() int {
	out, err := exec.Command("pgrep", "-f", "open-websearch.*serve.*--port.*18893").Output()
	if err != nil {
		return 0
	}
	for _, line := range strings.Split(strings.TrimSpace(string(out)), "\n") {
		if pid, err := strconv.Atoi(strings.TrimSpace(line)); err == nil && pid > 0 {
			return pid
		}
	}
	return 0
}

func (s *Service) websearchPID() int {
	s.wsMu.Lock()
	defer s.wsMu.Unlock()
	if s.wsCmd != nil && s.wsCmd.Process != nil {
		return s.wsCmd.Process.Pid
	}
	return 0
}

func (s *Service) stopWebsearch() error {
	s.wsMu.Lock()
	cmd := s.wsCmd
	s.wsCmd = nil
	s.wsMu.Unlock()
	if cmd != nil && cmd.Process != nil {
		_ = cmd.Process.Kill()
	}
	if pid := findWebsearchPID(); pid > 0 {
		if p, err := exec.Command("kill", strconv.Itoa(pid)).CombinedOutput(); err != nil {
			_ = p
		}
	}
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		if !s.websearchHealthy() && findWebsearchPID() == 0 {
			return nil
		}
		time.Sleep(150 * time.Millisecond)
	}
	return nil
}
