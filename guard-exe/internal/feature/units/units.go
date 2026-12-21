package units

import (
	"errors"
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Status struct {
	Running   bool   `json:"running"`
	Healthy   bool   `json:"healthy"`
	PID       int    `json:"pid,omitempty"`
	State     string `json:"state"`
	Detail    string `json:"detail,omitempty"`
	LastError string `json:"lastError,omitempty"`
	StartedAt string `json:"startedAt,omitempty"`
}

type Service interface {
	ID() string
	Name() string
	Port() int
	Start() error
	Stop() error
	Status() Status
}

type TaskInfo struct {
	ID          string
	Name        string
	Description string
	Enabled     bool
	Running     bool
	Healthy     bool
	NextRun     string
	LastRun     string
	LastResult  string
	Status      string
	Actions     []string
	Detail      map[string]any
}

type TaskProvider interface {
	Tasks() []TaskInfo
	TaskAction(id, action string, body map[string]any) (map[string]any, error)
}

type TaskDetailProvider interface {
	TaskDetail(id string) (runs []map[string]any, stats map[string]any, ok bool)
}

type RuntimeProvider interface {
	RuntimeUnits() []map[string]any
	RuntimeAct(id, action string, body map[string]any) (map[string]any, bool, error)
}

type Registry struct {
	mu      sync.RWMutex
	order   []string
	svcs    map[string]Service
	tasks   TaskProvider
	runtime RuntimeProvider
	ctxDone <-chan struct{}
	log     *kernel.Logger
}

func New(ctxDone <-chan struct{}, log *kernel.Logger) *Registry {
	return &Registry{svcs: map[string]Service{}, ctxDone: ctxDone, log: log}
}

func (r *Registry) Register(svc Service) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, exists := r.svcs[svc.ID()]; !exists {
		r.order = append(r.order, svc.ID())
	}
	r.svcs[svc.ID()] = svc
}

func (r *Registry) SetTaskProvider(tp TaskProvider) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.tasks = tp
}

func (r *Registry) SetRuntimeProvider(rp RuntimeProvider) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.runtime = rp
}

func (r *Registry) Get(id string) Service {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.svcs[id]
}

func (r *Registry) StartAll() {
	r.mu.RLock()
	order := append([]string(nil), r.order...)
	svcs := make(map[string]Service, len(r.svcs))
	for k, v := range r.svcs {
		svcs[k] = v
	}
	r.mu.RUnlock()
	for _, id := range order {
		if err := svcs[id].Start(); err != nil {
			r.log.Printf("服务 %s 启动失败: %v", id, err)
		}
	}
}

func (r *Registry) StopAll() {
	r.mu.RLock()
	order := append([]string(nil), r.order...)
	svcs := make(map[string]Service, len(r.svcs))
	for k, v := range r.svcs {
		svcs[k] = v
	}
	r.mu.RUnlock()
	for i := len(order) - 1; i >= 0; i-- {
		_ = svcs[order[i]].Stop()
	}
}

func (r *Registry) Action(id, action string) error {
	_, err := r.Act(id, action, nil)
	return err
}

func (r *Registry) Act(id, action string, body map[string]any) (map[string]any, error) {
	action = strings.ToLower(strings.TrimSpace(action))
	r.mu.RLock()
	svc := r.svcs[id]
	tasks := r.tasks
	runtime := r.runtime
	r.mu.RUnlock()
	if svc != nil {
		switch action {
		case "start":
			if err := svc.Start(); err != nil {
				return nil, err
			}
		case "stop":
			if err := svc.Stop(); err != nil {
				return nil, err
			}
		case "restart":
			_ = svc.Stop()
			if err := svc.Start(); err != nil {
				return nil, err
			}
		default:
			return nil, errors.New("未知动作: " + action)
		}
		return map[string]any{"id": id, "action": action}, nil
	}
	if tasks != nil {
		res, err := tasks.TaskAction(id, action, body)
		if err == nil {
			return res, nil
		}
		if !strings.Contains(err.Error(), "没有这个任务") && !strings.Contains(err.Error(), "no such") {
			return nil, err
		}
	}
	if runtime != nil {
		if res, found, err := runtime.RuntimeAct(id, action, body); found {
			return res, err
		}
	}
	if tasks != nil {
		return tasks.TaskAction(id, action, body)
	}
	return nil, errors.New("没有这个单元: " + id)
}

func (r *Registry) Stats() (total, running int) {
	for _, u := range r.serviceMaps() {
		if u["kind"] != "service" {
			continue
		}
		total++
		if v, _ := u["running"].(bool); v {
			running++
		}
	}
	return total, running
}

func (r *Registry) Snapshot() map[string]any {
	out := map[string]any{}
	for _, u := range r.serviceMaps() {
		if kind, _ := u["kind"].(string); kind != "service" {
			continue
		}
		id, _ := u["id"].(string)
		out[id] = u
	}
	return out
}

func (r *Registry) serviceMaps() []map[string]any {
	r.mu.RLock()
	order := append([]string(nil), r.order...)
	svcs := make(map[string]Service, len(r.svcs))
	for k, v := range r.svcs {
		svcs[k] = v
	}
	tasks := r.tasks
	r.mu.RUnlock()
	out := make([]map[string]any, 0, len(order))
	for _, id := range order {
		svc := svcs[id]
		st := svc.Status()
		port := svc.Port()
		if id == "tunnel" && port == 0 {
			port = 10585
		}
		procName := ""
		switch id {
		case "tunnel":
			procName = "frpc"
		case "opencode-serve":
			procName = "opencode"
		case "bridge":
			procName = "bridge"
		case "websearch":
			procName = "node"
		case "mcp-hub":
			procName = "fangcun-backend"
		}
		running := st.Running || st.State == "running"
		status := "stopped"
		if running {
			status = "running"
		}
		hasLogs := id == "tunnel" || logFileExists(port)
		detail := map[string]any{
			"id": id, "name": svc.Name(), "port": port, "pid": st.PID, "process": procName,
			"running": running, "healthy": st.Healthy, "state": st.State,
			"hasLogs": hasLogs, "detail": st.Detail,
			"lastError": st.LastError, "startedAt": st.StartedAt,
		}
		actions := []string{"start", "stop", "restart"}
		if id == "opencode-serve" {
			actions = []string{"restart"}
		}
		unit := map[string]any{
			"id": svc.ID(), "name": svc.Name(), "kind": "service", "owner": "system",
			"status": status, "state": st.State, "running": running, "healthy": st.Healthy,
			"pid": st.PID, "port": port, "detail": detail, "lastError": st.LastError,
			"startedAt": st.StartedAt, "actions": actions, "slot": true,
		}
		out = append(out, unit)
	}
	if tasks != nil {
		for _, t := range tasks.Tasks() {
			actions := t.Actions
			if len(actions) == 0 {
				actions = []string{"enable", "disable", "run"}
			}
			unit := map[string]any{
				"id": t.ID, "name": t.Name, "kind": "task", "owner": "system",
				"description": t.Description, "status": t.Status, "state": t.Status,
				"running": t.Running, "healthy": t.Healthy, "enabled": t.Enabled,
				"nextRun": t.NextRun, "lastRun": t.LastRun, "lastResult": t.LastResult,
				"actions": actions, "detail": t.Detail, "removed": false, "hidden": false,
			}
			out = append(out, unit)
		}
	}
	if r.runtime != nil {
		out = append(out, r.runtime.RuntimeUnits()...)
	}
	return out
}

func logFileExists(port int) bool {
	if port <= 0 {
		return false
	}
	home, _ := os.UserHomeDir()
	aiRoot := strings.TrimSpace(os.Getenv("FANGCUN_AI_ROOT"))
	if aiRoot == "" {
		aiRoot = strings.TrimSpace(os.Getenv("GUARD_AI_ROOT"))
	}
	if aiRoot == "" {
		aiRoot = filepath.Join(home, "Project")
	}
	if info, err := os.Stat(filepath.Join(aiRoot, "assets", "state", "api-logs", fmt.Sprintf("%d.log", port))); err == nil {
		return info.Size() > 0
	}
	return false
}

func (r *Registry) Units() []map[string]any { return r.serviceMaps() }

func (r *Registry) UnitsByKind() []map[string]any {
	out := r.serviceMaps()
	sort.SliceStable(out, func(i, j int) bool {
		ki, _ := out[i]["kind"].(string)
		kj, _ := out[j]["kind"].(string)
		if ki != kj {
			return ki < kj
		}
		return false
	})
	return out
}

func (r *Registry) RegisterHTTP(g *gateway.Gateway) {
	g.GET("/api/v1/units", "服务与定时任务单元清单", r.handleList)
	g.GET("/api/v1/units/{id}", "读取单个单元", r.handleGet)
	g.POST("/api/v1/units/{id}/actions/{action}", "对单元执行 start/stop/restart/enable/disable/run", r.handleAction)
}

func runAtValue(v any) float64 {
	switch x := v.(type) {
	case float64:
		return x
	case int:
		return float64(x)
	case int64:
		return float64(x)
	}
	return 0
}

func (r *Registry) handleList(w http.ResponseWriter, req *http.Request) {
	kind := strings.TrimSpace(req.URL.Query().Get("kind"))
	wanted := map[string]bool{}
	for _, k := range strings.Split(kind, ",") {
		if k = strings.TrimSpace(k); k != "" {
			wanted[k] = true
		}
	}
	all := r.serviceMaps()
	out := make([]map[string]any, 0, len(all))
	for _, u := range all {
		if len(wanted) > 0 {
			ku, _ := u["kind"].(string)
			if !wanted[ku] {
				continue
			}
		}
		out = append(out, u)
	}
	sort.SliceStable(out, func(i, j int) bool {
		return out[i]["kind"].(string) < out[j]["kind"].(string)
	})
	gateway.OK(w, map[string]any{"units": out, "count": len(out)})
}

func (r *Registry) handleGet(w http.ResponseWriter, req *http.Request) {
	id := gateway.Param(req, "id")
	for _, u := range r.serviceMaps() {
		if u["id"] == id {
			r.mu.RLock()
			tasks := r.tasks
			r.mu.RUnlock()
			if kind, _ := u["kind"].(string); kind == "task" {
				if tp, ok := tasks.(TaskDetailProvider); ok {
					if runs, stats, found := tp.TaskDetail(id); found {
						u["runs"] = runs
						u["runStats"] = stats
					}
				}
			}
			gateway.OK(w, map[string]any{"unit": u})
			return
		}
	}
	gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个单元")
}

func (r *Registry) handleAction(w http.ResponseWriter, req *http.Request) {
	id := gateway.Param(req, "id")
	action := gateway.Param(req, "action")
	var body map[string]any
	_ = gateway.DecodeJSON(req, &body)
	res, err := r.Act(id, action, body)
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "action-failed", err.Error())
		return
	}
	if res == nil {
		res = map[string]any{}
	}
	res["id"] = id
	res["action"] = action
	gateway.OK(w, res)
}
