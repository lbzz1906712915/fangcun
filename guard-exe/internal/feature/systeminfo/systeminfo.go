package systeminfo

import (
	"context"
	"errors"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"regexp"
	"runtime"
	"sort"
	"strconv"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/platform"
)

type Service struct{}

func New() *Service { return &Service{} }

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/mac/overview", "Mac 指标快照（CPU/内存/磁盘/电量）", s.handleOverview)
	g.GET("/api/v1/mac/processes", "Mac 快照：高占用进程与运行程序清单", s.handleProcesses)
	g.POST("/api/v1/mac/processes/close", "关闭当前用户拥有的 Mac 进程", s.handleClose)
	g.GET("/api/v1/mac/volume", "读取 Mac 系统输出音量（0-100）与静音状态", s.handleVolumeGet)
	g.POST("/api/v1/mac/volume", "设置 Mac 系统输出音量", s.handleVolumeSet)
}

func run(timeout time.Duration, name string, args ...string) (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	cmd := exec.CommandContext(ctx, name, args...)
	platform.HideConsole(cmd)
	out, err := cmd.CombinedOutput()
	if ctx.Err() == context.DeadlineExceeded {
		return string(out), errors.New("timeout")
	}
	return string(out), err
}

func round1(v float64) float64 {
	return float64(int(v*10+0.5)) / 10
}

func procName(command, args string) string {
	text := args
	if strings.TrimSpace(text) == "" {
		text = command
	}
	appRe := regexp.MustCompile(`(?:^|/)([^/]+)\.app/Contents/`)
	if m := appRe.FindStringSubmatch(text); m != nil {
		return m[1]
	}
	if strings.Contains(text, "GradleDaemon") {
		return "Gradle Daemon"
	}
	if strings.Contains(text, "KotlinCompileDaemon") {
		return "Kotlin 编译器守护"
	}
	if strings.Contains(text, "opencode") {
		return "OpenCode"
	}
	fields := strings.Fields(text)
	if len(fields) > 0 {
		base := strings.Trim(fields[0], `"'`)
		if i := strings.LastIndex(base, "/"); i >= 0 {
			base = base[i+1:]
		}
		if (base == "python" || base == "python3" || base == "node" || base == "java") && len(fields) > 1 {
			for _, f := range fields[1:] {
				if !strings.HasPrefix(f, "-") {
					name := f
					if i := strings.LastIndex(name, "/"); i >= 0 {
						name = name[i+1:]
					}
					if i := strings.LastIndex(name, "."); i > 0 {
						name = name[:i]
					}
					if name != "" && name != "-c" {
						return name
					}
				}
			}
		}
		if base != "" {
			return base
		}
	}
	return "未知进程"
}

func currentUID() string { return strconv.Itoa(os.Getuid()) }

func (s *Service) Processes() []map[string]any {
	if runtime.GOOS != "darwin" {
		return []map[string]any{}
	}
	out, err := run(3*time.Second, "ps", "-axo", "pid=,uid=,pcpu=,pmem=,comm=,args=")
	if err != nil && strings.TrimSpace(out) == "" {
		return []map[string]any{}
	}
	own := os.Getpid()
	uid := currentUID()
	rows := make([]map[string]any, 0, 64)
	for _, line := range strings.Split(out, "\n") {
		fields := strings.Fields(strings.TrimSpace(line))
		if len(fields) < 5 {
			continue
		}
		pid, err1 := strconv.Atoi(fields[0])
		puid := fields[1]
		cpu, err2 := strconv.ParseFloat(fields[2], 64)
		mem, err3 := strconv.ParseFloat(fields[3], 64)
		if err1 != nil || err2 != nil || err3 != nil || pid <= 1 || pid == own {
			continue
		}
		if cpu < 1.0 && mem < 1.0 {
			continue
		}
		command := fields[4]
		args := command
		if len(fields) > 5 {
			idx := strings.Index(line, fields[4])
			if idx >= 0 {
				args = strings.TrimSpace(line[idx+len(fields[4]):])
			}
		}
		if len(args) > 180 {
			args = args[:180]
		}
		rows = append(rows, map[string]any{
			"pid": pid, "name": procName(command, args), "command": args,
			"cpuPercent": round1(cpu), "memoryPercent": round1(mem),
			"usagePercent": round1(min(100, max(0, cpu+mem))),
			"status":       "running", "closable": puid == uid && pid != own,
		})
	}
	sort.SliceStable(rows, func(i, j int) bool {
		ui, _ := rows[i]["usagePercent"].(float64)
		uj, _ := rows[j]["usagePercent"].(float64)
		return ui > uj
	})
	if len(rows) > 80 {
		rows = rows[:80]
	}
	return rows
}

func (s *Service) handleProcesses(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{
		"processes": s.Processes(), "apps": []any{},
		"updatedAt": time.Now().UTC().Format(time.RFC3339),
	})
}

func (s *Service) handleClose(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, 400, "bad-request", "pid 必须是整数")
		return
	}
	pidf, ok := body["pid"].(float64)
	if !ok || pidf <= 1 || int(pidf) == os.Getpid() {
		gateway.Fail(w, 400, "bad-request", "pid 必须是整数")
		return
	}
	pid := int(pidf)
	out, _ := run(3*time.Second, "ps", "-o", "uid=", "-p", strconv.Itoa(pid))
	if strings.TrimSpace(out) != currentUID() {
		gateway.WriteJSON(w, 403, map[string]any{"ok": false, "error": "forbidden", "message": "只能关闭当前用户拥有的进程", "pid": pid})
		return
	}
	if err := closeProcess(pid); err != nil {
		gateway.WriteJSON(w, 400, map[string]any{"ok": false, "error": "close-failed", "message": "关闭失败：" + err.Error(), "pid": pid})
		return
	}
	gateway.OK(w, map[string]any{"message": "已发送关闭信号", "pid": pid})
}

func (s *Service) readVolume() (int, bool, error) {
	if runtime.GOOS != "darwin" {
		return 0, false, errors.New("本机读不到系统音量（当前平台没有等价能力）")
	}
	out, err := run(3*time.Second, "osascript", "-e",
		`return ((output volume of (get volume settings)) as string) & "," & ((output muted of (get volume settings)) as string)`)
	if err != nil {
		return 0, false, errors.New("读取系统音量失败")
	}
	parts := strings.Split(strings.TrimSpace(out), ",")
	if len(parts) < 2 {
		return 0, false, errors.New("读取系统音量失败")
	}
	v, err := strconv.Atoi(strings.TrimSpace(parts[0]))
	if err != nil {
		return 0, false, errors.New("读取系统音量失败")
	}
	return v, strings.TrimSpace(strings.ToLower(parts[1])) == "true", nil
}

func (s *Service) handleVolumeGet(w http.ResponseWriter, _ *http.Request) {
	v, muted, err := s.readVolume()
	if err != nil {
		gateway.WriteJSON(w, 502, map[string]any{"ok": false, "error": "volume-unavailable", "message": err.Error()})
		return
	}
	gateway.OK(w, map[string]any{"volume": v, "muted": muted})
}

func (s *Service) handleVolumeSet(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, 400, "bad-request", "请求体需为 {\"volume\": 0-100}")
		return
	}
	vf, ok := body["volume"].(float64)
	if !ok {
		gateway.Fail(w, 400, "bad-request", "请求体需为 {\"volume\": 0-100}")
		return
	}
	level := int(vf + 0.5)
	if level < 0 {
		level = 0
	}
	if level > 100 {
		level = 100
	}
	args := []string{"-e", fmt.Sprintf("set volume output volume %d", level)}
	if mv, has := body["muted"]; has {
		b, ok := mv.(bool)
		if !ok {
			gateway.Fail(w, 400, "bad-request", "muted 只能是 true/false")
			return
		}
		val := "false"
		if b {
			val = "true"
		}
		args = append(args, "-e", "set volume output muted "+val)
	}
	if runtime.GOOS != "darwin" {
		gateway.WriteJSON(w, 400, map[string]any{"ok": false, "error": "unsupported-action", "message": "当前平台不支持设置系统音量"})
		return
	}
	if _, err := run(3*time.Second, "osascript", args...); err != nil {
		gateway.WriteJSON(w, 502, map[string]any{"ok": false, "error": "volume-set-failed", "message": "设置音量失败"})
		return
	}
	v, muted, err := s.readVolume()
	if err != nil {
		gateway.OK(w, map[string]any{"volume": level, "muted": false})
		return
	}
	gateway.OK(w, map[string]any{"volume": v, "muted": muted})
}

// Metrics returns Mac 监控指标（无法确认口径的字段为 nil）。
func Metrics() map[string]any {
	out := map[string]any{
		"cpuPercent": nil, "temperatureC": nil, "memoryPercent": nil,
		"batteryPercent": nil, "diskPercent": nil, "uptimeSeconds": nil,
	}
	if runtime.GOOS != "darwin" {
		return out
	}
	if outText, err := run(3*time.Second, "top", "-l", "1", "-n", "0"); err == nil {
		re := regexp.MustCompile(`CPU usage:\s*([0-9.]+)% user,\s*([0-9.]+)% sys`)
		if m := re.FindStringSubmatch(outText); m != nil {
			u, _ := strconv.ParseFloat(m[1], 64)
			sy, _ := strconv.ParseFloat(m[2], 64)
			out["cpuPercent"] = round1(u + sy)
		}
	}
	if outText, err := run(3*time.Second, "pmset", "-g", "batt"); err == nil {
		re := regexp.MustCompile(`(\d+)%`)
		if m := re.FindStringSubmatch(outText); m != nil {
			if n, err := strconv.Atoi(m[1]); err == nil {
				out["batteryPercent"] = n
			}
		}
	}
	if vm, err := run(3*time.Second, "vm_stat"); err == nil {
		if totalRaw, err := run(3*time.Second, "sysctl", "-n", "hw.memsize"); err == nil {
			total, _ := strconv.ParseInt(strings.TrimSpace(totalRaw), 10, 64)
			pageRe := regexp.MustCompile(`page size of (\d+) bytes`)
			page := int64(4096)
			if m := pageRe.FindStringSubmatch(vm); m != nil {
				if n, err := strconv.ParseInt(m[1], 10, 64); err == nil {
					page = n
				}
			}
			pageCountRe := regexp.MustCompile(`(?m)^([^:]+):\s+(\d+)\.`)
			usedPages := int64(0)
			for _, m := range pageCountRe.FindAllStringSubmatch(vm, -1) {
				k := strings.TrimSpace(m[1])
				if k == "Pages active" || k == "Pages wired down" || k == "Pages occupied by compressor" {
					n, _ := strconv.ParseInt(m[2], 10, 64)
					usedPages += n
				}
			}
			if total > 0 {
				out["memoryPercent"] = round1(float64(usedPages*page) / float64(total) * 100)
			}
		}
	}
	if used, ok := diskUsagePercent(); ok {
		out["diskPercent"] = round1(used)
	}
	if boot, err := run(2*time.Second, "sysctl", "-n", "kern.boottime"); err == nil {
		re := regexp.MustCompile(`sec\s*=\s*(\d+)`)
		if m := re.FindStringSubmatch(boot); m != nil {
			sec, _ := strconv.ParseInt(m[1], 10, 64)
			if sec > 0 && time.Now().Unix() >= sec {
				out["uptimeSeconds"] = time.Now().Unix() - sec
			}
		}
	}
	return out
}

func (s *Service) handleOverview(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, map[string]any{
		"units":         []any{},
		"servicesOrder": []any{},
		"devices": []any{map[string]any{
			"key": "mac", "name": "我的 Mac", "deviceId": "mac", "metrics": Metrics(),
		}},
	})
}
