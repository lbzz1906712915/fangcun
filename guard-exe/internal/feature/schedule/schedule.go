package schedule

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/catalog"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Trigger struct {
	Type        string `json:"type"` // interval | daily
	IntervalSec int    `json:"intervalSec,omitempty"`
	At          string `json:"at,omitempty"` // HH:MM local time
}

type Action struct {
	Kind       string            `json:"kind"` // builtin | http | exec | script
	Builtin    string            `json:"builtin,omitempty"`
	Method     string            `json:"method,omitempty"`
	URL        string            `json:"url,omitempty"`
	Headers    map[string]string `json:"headers,omitempty"`
	Body       string            `json:"body,omitempty"`
	Command    string            `json:"command,omitempty"`
	Args       []string          `json:"args,omitempty"`
	Env        map[string]string `json:"env,omitempty"`
	Dir        string            `json:"dir,omitempty"`
	Language   string            `json:"language,omitempty"` // reserved for goja
	Source     string            `json:"source,omitempty"`
	File       string            `json:"file,omitempty"`
	TimeoutSec int               `json:"timeoutSec,omitempty"`
}

type Job struct {
	ID          string  `json:"id"`
	Name        string  `json:"name"`
	Description string  `json:"description,omitempty"`
	Tag         string  `json:"tag,omitempty"`
	AI          bool    `json:"ai,omitempty"`
	Enabled     bool    `json:"enabled"`
	Trigger     Trigger `json:"trigger"`
	Action      Action  `json:"action"`
}

type RunRecord struct {
	At      int64   `json:"at"`
	Trigger string  `json:"trigger"`
	OK      bool    `json:"ok"`
	Seconds float64 `json:"seconds"`
	Result  string  `json:"result"`
}

type jobRuntime struct {
	LastRun     string      `json:"lastRun,omitempty"`
	LastRunAt   int64       `json:"lastRunAt,omitempty"`
	NextRun     string      `json:"nextRun,omitempty"`
	LastResult  string      `json:"lastResult,omitempty"`
	LastError   string      `json:"lastError,omitempty"`
	LastOK      bool        `json:"lastOk"`
	LastTrigger string      `json:"lastTrigger,omitempty"`
	Runs        []RunRecord `json:"runs,omitempty"`
}

type stateDoc struct {
	SchemaVersion int                    `json:"schemaVersion"`
	Jobs          map[string]*jobRuntime `json:"jobs"`
}

type BuiltinFunc func(ctx context.Context) (any, error)

// ScriptRunner is the reserved seam for the future goja runtime.
type ScriptRunner interface {
	Run(ctx context.Context, language, source string) (string, error)
}

type Service struct {
	store     *catalog.File[Job]
	statePath string
	mu        sync.Mutex
	runtime   map[string]*jobRuntime
	running   map[string]bool
	builtins  map[string]BuiltinFunc
	scripts   ScriptRunner
	port      int
	log       *kernel.Logger
	stopCh    chan struct{}
	started   bool
	client    *http.Client
}

var idRe = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]*$`)
var atRe = regexp.MustCompile(`^([01][0-9]|2[0-3]):[0-5][0-9]$`)

func validate(j Job) error {
	if !idRe.MatchString(j.ID) {
		return errors.New("任务 id 只能包含字母、数字、点、下划线和短横线")
	}
	if strings.TrimSpace(j.Name) == "" {
		return errors.New("任务 name 不能为空")
	}
	switch j.Trigger.Type {
	case "interval":
		if j.Trigger.IntervalSec < 5 {
			return errors.New("intervalSec 不能小于 5")
		}
	case "daily":
		if !atRe.MatchString(j.Trigger.At) {
			return errors.New("daily 触发 at 必须是 HH:MM")
		}
	default:
		return errors.New("trigger.type 只支持 interval 或 daily")
	}
	switch j.Action.Kind {
	case "builtin":
		if strings.TrimSpace(j.Action.Builtin) == "" {
			return errors.New("builtin 动作缺少 builtin 名称")
		}
	case "http":
		if !strings.HasPrefix(j.Action.URL, "http://") && !strings.HasPrefix(j.Action.URL, "https://") {
			return errors.New("http 动作的 url 必须是 http(s) 地址")
		}
	case "exec":
		if strings.TrimSpace(j.Action.Command) == "" {
			return errors.New("exec 动作缺少 command")
		}
	case "script":
		if strings.TrimSpace(j.Action.Source) == "" && strings.TrimSpace(j.Action.File) == "" {
			return errors.New("script 动作需要 source 或 file")
		}
	default:
		return errors.New("action.kind 只支持 builtin/http/exec/script")
	}
	return nil
}

func New(jobsPath, statePath string, log *kernel.Logger) (*Service, error) {
	seed := []Job{
		{ID: "nightly", Name: "夜间固定链", Tag: "运维",
			Description: "依次清理临时文件、确保服务与隧道在线并同步仓库；任何一步失败都不拦后面的步骤。",
			Enabled:     true, Trigger: Trigger{Type: "daily", At: "04:00"},
			Action: Action{Kind: "builtin", Builtin: "nightly.run", TimeoutSec: 300}},
		{ID: "opencode_distill", Name: "记忆精炼", Tag: "记忆", AI: true,
			Description: "把 OpenCode 会话提炼成长期记忆，核对后删除已提炼的会话。",
			Enabled:     true, Trigger: Trigger{Type: "daily", At: "03:00"},
			Action: Action{Kind: "builtin", Builtin: "opencode.distill", TimeoutSec: 2400}},
		{ID: "android_keepalive", Name: "连接保活", Tag: "运维",
			Description: "检查设备与隧道是否在线，掉线自动拉起隧道并重连。",
			Enabled:     true, Trigger: Trigger{Type: "interval", IntervalSec: 5400},
			Action: Action{Kind: "builtin", Builtin: "android.keepalive", TimeoutSec: 120}},
	}
	store, err := catalog.Open(jobsPath, 1, seed, func(j Job) string { return j.ID }, validate)
	if err != nil {
		return nil, err
	}
	s := &Service{
		store: store, statePath: statePath, runtime: map[string]*jobRuntime{},
		running: map[string]bool{}, builtins: map[string]BuiltinFunc{},
		log: log, stopCh: make(chan struct{}),
		client: &http.Client{},
	}
	_ = kernel.ReadJSON(statePath, &stateDoc{})
	var doc stateDoc
	if err := kernel.ReadJSON(statePath, &doc); err == nil && doc.Jobs != nil {
		for k, v := range doc.Jobs {
			s.runtime[k] = v
		}
	}
	return s, nil
}

func (s *Service) RegisterBuiltin(name string, fn BuiltinFunc) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.builtins[name] = fn
}

func (s *Service) SetScriptRunner(r ScriptRunner) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.scripts = r
}

func (s *Service) Start() {
	s.mu.Lock()
	if s.started {
		s.mu.Unlock()
		return
	}
	s.started = true
	s.mu.Unlock()
	go s.loop()
}

func (s *Service) Stop() {
	s.mu.Lock()
	if s.started {
		close(s.stopCh)
		s.started = false
	}
	s.mu.Unlock()
}

func (s *Service) loop() {
	t := time.NewTicker(time.Second)
	defer t.Stop()
	for {
		select {
		case <-s.stopCh:
			return
		case now := <-t.C:
			s.tick(now)
		}
	}
}

func (s *Service) tick(now time.Time) {
	jobs := s.store.List()
	for _, job := range jobs {
		if !job.Enabled {
			continue
		}
		s.mu.Lock()
		rt := s.runtime[job.ID]
		if rt == nil || rt.NextRun == "" {
			if rt == nil {
				rt = &jobRuntime{}
				s.runtime[job.ID] = rt
			}
			rt.NextRun = nextRun(job.Trigger, now).Format(time.RFC3339)
			s.mu.Unlock()
			continue
		}
		if s.running[job.ID] {
			s.mu.Unlock()
			continue
		}
		due := rt.NextRun == ""
		if !due {
			if next, err := time.Parse(time.RFC3339, rt.NextRun); err == nil && !now.Before(next) {
				due = true
			}
		}
		if !due {
			s.mu.Unlock()
			continue
		}
		s.running[job.ID] = true
		s.mu.Unlock()
		go s.runJob(job, "schedule")
	}
}

func nextRun(tr Trigger, from time.Time) time.Time {
	if tr.Type == "interval" {
		return from.Add(time.Duration(tr.IntervalSec) * time.Second)
	}
	parts := strings.Split(tr.At, ":")
	var h, m int
	_, _ = fmt.Sscanf(parts[0]+" "+parts[1], "%d %d", &h, &m)
	next := time.Date(from.Year(), from.Month(), from.Day(), h, m, 0, 0, from.Location())
	if !next.After(from) {
		next = next.AddDate(0, 0, 1)
	}
	return next
}

func (s *Service) runJob(job Job, trigger string) {
	started := time.Now()
	timeout := job.Action.TimeoutSec
	if timeout <= 0 {
		timeout = 60
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeout)*time.Second)
	defer cancel()
	res, err := s.execute(ctx, job.Action)
	now := time.Now()
	seconds := float64(int(now.Sub(started).Seconds()*10+0.5)) / 10
	lastResult := summarize(res)
	if err != nil {
		lastResult = "失败: " + err.Error()
	}
	if len([]rune(lastResult)) > 200 {
		lastResult = string([]rune(lastResult)[:200])
	}
	s.mu.Lock()
	rt := s.runtime[job.ID]
	if rt == nil {
		rt = &jobRuntime{}
		s.runtime[job.ID] = rt
	}
	rt.LastRun = now.Format(time.RFC3339)
	rt.LastRunAt = now.UnixMilli()
	rt.LastTrigger = trigger
	rt.LastResult = lastResult
	rt.LastOK = err == nil
	if err != nil {
		rt.LastError = err.Error()
	} else {
		rt.LastError = ""
	}
	rec := RunRecord{At: now.UnixMilli(), Trigger: trigger, OK: err == nil, Seconds: seconds, Result: lastResult}
	rt.Runs = append([]RunRecord{rec}, rt.Runs...)
	if len(rt.Runs) > 20 {
		rt.Runs = rt.Runs[:20]
	}
	if trigger == "schedule" || job.Trigger.Type == "interval" {
		rt.NextRun = nextRun(job.Trigger, now).Format(time.RFC3339)
	} else if rt.NextRun == "" {
		rt.NextRun = nextRun(job.Trigger, now).Format(time.RFC3339)
	}
	delete(s.running, job.ID)
	s.mu.Unlock()
	if err != nil {
		s.log.Printf("定时任务 %s 失败: %v", job.ID, err)
	} else {
		s.log.Printf("定时任务 %s 完成: %s", job.ID, summarize(res))
	}
	s.saveState()
}

func summarize(v any) string {
	if v == nil {
		return "ok"
	}
	if s, ok := v.(string); ok {
		return s
	}
	raw, err := json.Marshal(v)
	if err != nil {
		return fmt.Sprint(v)
	}
	str := string(raw)
	if len(str) > 400 {
		str = str[:400] + "…"
	}
	return str
}

func (s *Service) execute(ctx context.Context, act Action) (any, error) {
	switch act.Kind {
	case "builtin":
		s.mu.Lock()
		fn := s.builtins[act.Builtin]
		s.mu.Unlock()
		if fn == nil {
			return nil, fmt.Errorf("内置动作 %q 未注册", act.Builtin)
		}
		return fn(ctx)
	case "http":
		method := strings.ToUpper(strings.TrimSpace(act.Method))
		if method == "" {
			method = http.MethodGet
		}
		req, err := http.NewRequestWithContext(ctx, method, act.URL, strings.NewReader(act.Body))
		if err != nil {
			return nil, err
		}
		for k, v := range act.Headers {
			req.Header.Set(k, v)
		}
		resp, err := s.client.Do(req)
		if err != nil {
			return nil, err
		}
		defer resp.Body.Close()
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
		if resp.StatusCode >= 400 {
			return nil, fmt.Errorf("HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(raw)))
		}
		return map[string]any{"status": resp.StatusCode, "body": string(raw)}, nil
	case "exec":
		cmd := execCommand(ctx, act.Command, act.Args...)
		if act.Dir != "" {
			cmd.Dir = act.Dir
		}
		if len(act.Env) > 0 {
			env := os.Environ()
			for k, v := range act.Env {
				env = append(env, k+"="+v)
			}
			cmd.Env = env
		}
		var out bytes.Buffer
		cmd.Stdout = &out
		cmd.Stderr = &out
		err := cmd.Run()
		text := strings.TrimSpace(out.String())
		if len(text) > 2000 {
			text = text[:2000]
		}
		if err != nil {
			return nil, fmt.Errorf("%v: %s", err, text)
		}
		return map[string]any{"output": text}, nil
	case "script":
		s.mu.Lock()
		runner := s.scripts
		s.mu.Unlock()
		if runner == nil {
			return nil, errors.New("脚本运行时尚未接入（预留接口）；当前可用 builtin/http/exec")
		}
		source := act.Source
		if strings.TrimSpace(source) == "" {
			raw, err := os.ReadFile(filepath.Clean(act.File))
			if err != nil {
				return nil, err
			}
			source = string(raw)
		}
		out, err := runner.Run(ctx, act.Language, source)
		return map[string]any{"output": out}, err
	default:
		return nil, fmt.Errorf("未知动作类型 %s", act.Kind)
	}
}

func (s *Service) saveState() {
	s.mu.Lock()
	doc := stateDoc{SchemaVersion: 1, Jobs: map[string]*jobRuntime{}}
	for k, v := range s.runtime {
		cp := *v
		doc.Jobs[k] = &cp
	}
	s.mu.Unlock()
	if err := kernel.WriteJSONAtomic(s.statePath, doc, 0o600); err != nil {
		s.log.Printf("保存任务状态失败: %v", err)
	}
}

func (s *Service) view(job Job) map[string]any {
	s.mu.Lock()
	rt := s.runtime[job.ID]
	var lastRun, nextRunStr, lastResult string
	if rt != nil {
		lastRun, nextRunStr, lastResult = rt.LastRun, rt.NextRun, rt.LastResult
	}
	running := s.running[job.ID]
	s.mu.Unlock()
	if nextRunStr == "" && job.Enabled {
		nextRunStr = nextRun(job.Trigger, time.Now()).Format(time.RFC3339)
	}
	return map[string]any{
		"id": job.ID, "name": job.Name, "description": job.Description,
		"enabled": job.Enabled, "trigger": job.Trigger, "action": job.Action,
		"running": running, "lastRun": lastRun, "nextRun": nextRunStr, "lastResult": lastResult,
	}
}

func (s *Service) RegisterHTTP(g *gateway.Gateway) {
	g.GET("/api/v1/schedule/jobs", "定时任务清单", s.handleList)
	g.GET("/v1/schedule/tasks", "定时任务排班清单", func(w http.ResponseWriter, _ *http.Request) {
		out := s.JobViews()
		gateway.WriteJSON(w, http.StatusOK, map[string]any{
			"ok": true, "tasks": out, "serverTime": time.Now().Format("2006-01-02T15:04:05"),
			"timeZone": time.Local.String(),
		})
	})
	g.POST("/api/v1/schedule/jobs", "新增或修改定时任务", s.handleUpsert)
	g.DELETE("/api/v1/schedule/jobs/{id}", "删除定时任务", s.handleDelete)
	g.POST("/api/v1/schedule/jobs/{id}/run", "立即执行定时任务", s.handleRun)
	g.POST("/api/v1/schedule/jobs/{id}/enable", "启用定时任务", s.handleEnable(true))
	g.POST("/api/v1/schedule/jobs/{id}/disable", "停用定时任务", s.handleEnable(false))
}

func (s *Service) JobViews() []map[string]any {
	jobs := s.store.List()
	out := make([]map[string]any, 0, len(jobs))
	for _, j := range jobs {
		out = append(out, s.view(j))
	}
	return out
}

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	out := s.JobViews()
	gateway.OK(w, map[string]any{"jobs": out, "count": len(out)})
}

func (s *Service) handleUpsert(w http.ResponseWriter, r *http.Request) {
	var job Job
	if err := gateway.DecodeJSON(r, &job); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if err := s.store.Upsert(job); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-job", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"job": s.view(job)})
}

func (s *Service) handleDelete(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	removed, err := s.store.Delete(id)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
		return
	}
	if !removed {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个任务")
		return
	}
	s.mu.Lock()
	delete(s.runtime, id)
	s.mu.Unlock()
	s.saveState()
	gateway.OK(w, map[string]any{"id": id})
}

func (s *Service) handleRun(w http.ResponseWriter, r *http.Request) {
	job, ok := s.store.Get(gateway.Param(r, "id"))
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个任务")
		return
	}
	seconds, err := s.runNow(job)
	if err != nil {
		gateway.Fail(w, http.StatusBadGateway, "job-failed", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"id": job.ID, "ran": job.ID, "seconds": seconds, "task": s.taskMap(job.ID)})
}

func (s *Service) runNow(job Job) (float64, error) {
	s.mu.Lock()
	if s.running[job.ID] {
		s.mu.Unlock()
		return 0, errors.New("任务正在运行")
	}
	s.running[job.ID] = true
	s.mu.Unlock()
	started := time.Now()
	s.runJob(job, "manual")
	seconds := float64(int(time.Since(started).Seconds()*10+0.5)) / 10
	return seconds, nil
}

func (s *Service) handleEnable(enabled bool) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		job, ok := s.store.Get(gateway.Param(r, "id"))
		if !ok {
			gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个任务")
			return
		}
		job.Enabled = enabled
		if err := s.store.Upsert(job); err != nil {
			gateway.Fail(w, http.StatusBadRequest, "invalid-job", err.Error())
			return
		}
		gateway.OK(w, map[string]any{"id": job.ID, "enabled": enabled, "job": s.view(job)})
	}
}

func (s *Service) taskMap(id string) map[string]any {
	job, ok := s.store.Get(id)
	if !ok {
		return nil
	}
	s.mu.Lock()
	rt := s.runtime[job.ID]
	var lastResult, lastTrigger, nextRunStr string
	var lastRunAt int64
	lastOK := false
	if rt != nil {
		lastResult, lastTrigger, nextRunStr = rt.LastResult, rt.LastTrigger, rt.NextRun
		lastRunAt = rt.LastRunAt
		if lastRunAt == 0 && rt.LastRun != "" {
			if t, err := time.Parse(time.RFC3339, rt.LastRun); err == nil {
				lastRunAt = t.UnixMilli()
			}
		}
		if lastRunAt > 0 {
			lastOK = rt.LastOK
		}
		// 老 Python 守护的运行流水是 Reversed? 直接应收录旧字段；目录兼容旧状态文件。
	}
	s.mu.Unlock()
	if nextRunStr == "" && job.Enabled {
		nextRunStr = nextRun(job.Trigger, time.Now()).Format(time.RFC3339)
	}
	var nextRunAt any = nil
	if job.Enabled && nextRunStr != "" {
		if t, err := time.Parse(time.RFC3339, nextRunStr); err == nil {
			nextRunAt = t.UnixMilli()
		} else if t, err := time.Parse(time.RFC3339Nano, nextRunStr); err == nil {
			nextRunAt = t.UnixMilli()
		}
	}
	timeStr := ""
	var everySeconds any = nil
	scheduleLabel := ""
	if job.Trigger.Type == "interval" {
		everySeconds = job.Trigger.IntervalSec
		scheduleLabel = fmt.Sprintf("每 %d 秒", job.Trigger.IntervalSec)
		if job.Trigger.IntervalSec >= 60 && job.Trigger.IntervalSec%60 == 0 {
			scheduleLabel = fmt.Sprintf("每 %d 分钟", job.Trigger.IntervalSec/60)
		}
	} else {
		timeStr = job.Trigger.At
		scheduleLabel = "每天 " + job.Trigger.At
	}
	tag := job.Tag
	if tag == "" {
		tag = "系统"
	}
	return map[string]any{
		"id": job.ID, "name": job.Name, "enabled": job.Enabled,
		"tag": tag, "purpose": job.Description, "description": job.Description,
		"ai": job.AI, "time": timeStr, "scheduleLabel": scheduleLabel,
		"everySeconds": everySeconds, "nextRunAt": nextRunAt, "lastRunAt": lastRunAt,
		"lastOk": lastOK, "lastResult": lastResult, "lastTrigger": lastTrigger,
		"retireDate": nil, "removed": false, "hidden": false,
	}
}

// Tasks exposes schedule jobs to the unified units page.
func (s *Service) Tasks() []units.TaskInfo {
	jobs := s.store.List()
	out := make([]units.TaskInfo, 0, len(jobs))
	for _, job := range jobs {
		s.mu.Lock()
		rt := s.runtime[job.ID]
		running := s.running[job.ID]
		var lastRun, nextRunStr, lastResult string
		lastOK := true
		if rt != nil {
			lastRun, nextRunStr, lastResult, lastOK = rt.LastRun, rt.NextRun, rt.LastResult, rt.LastOK
		}
		s.mu.Unlock()
		if nextRunStr == "" && job.Enabled {
			nextRunStr = nextRun(job.Trigger, time.Now()).Format(time.RFC3339)
		}
		status := "enabled"
		if running {
			status = "running"
		} else if !job.Enabled {
			status = "disabled"
		} else if rt != nil && rt.LastError != "" {
			status = "failed"
		}
		out = append(out, units.TaskInfo{
			ID: job.ID, Name: job.Name, Description: job.Description,
			Enabled: job.Enabled, Running: running, Healthy: lastOK,
			NextRun: nextRunStr, LastRun: lastRun, LastResult: lastResult,
			Status: status, Actions: []string{"enable", "disable", "run", "set-time", "remove", "restore"},
			Detail: s.taskMap(job.ID),
		})
	}
	return out
}

func (s *Service) TaskDetail(id string) ([]map[string]any, map[string]any, bool) {
	if _, ok := s.store.Get(id); !ok {
		return nil, nil, false
	}
	s.mu.Lock()
	rt := s.runtime[id]
	var runs []RunRecord
	if rt != nil {
		runs = append(runs, rt.Runs...)
	}
	s.mu.Unlock()
	out := make([]map[string]any, 0, len(runs))
	okCount := 0
	for _, r := range runs {
		if r.OK {
			okCount++
		}
		out = append(out, map[string]any{
			"at": r.At, "trigger": r.Trigger, "ok": r.OK, "seconds": r.Seconds, "result": r.Result,
		})
	}
	return out, map[string]any{"kept": len(out), "ok": okCount, "fail": len(out) - okCount}, true
}

func (s *Service) TaskAction(id, action string, body map[string]any) (map[string]any, error) {
	job, ok := s.store.Get(id)
	if !ok {
		return nil, errors.New("没有这个任务: " + id)
	}
	if body == nil {
		body = map[string]any{}
	}
	switch action {
	case "enable", "disable":
		job.Enabled = action == "enable"
		if err := s.store.Upsert(job); err != nil {
			return nil, err
		}
		return map[string]any{"ok": true, "id": job.ID, "enabled": job.Enabled, "task": s.taskMap(job.ID)}, nil
	case "run":
		seconds, err := s.runNow(job)
		if err != nil {
			return nil, err
		}
		return map[string]any{"ok": true, "id": job.ID, "ran": job.ID, "seconds": seconds, "task": s.taskMap(job.ID)}, nil
	case "set-time":
		value, _ := body["time"].(string)
		if !atRe.MatchString(strings.TrimSpace(value)) {
			return nil, errors.New("time 必须是 HH:MM（24 小时制）")
		}
		job.Trigger.Type = "daily"
		job.Trigger.At = strings.TrimSpace(value)
		job.Trigger.IntervalSec = 0
		if err := s.store.Upsert(job); err != nil {
			return nil, err
		}
		s.mu.Lock()
		if rt := s.runtime[job.ID]; rt != nil {
			rt.NextRun = nextRun(job.Trigger, time.Now()).Format(time.RFC3339)
		}
		s.mu.Unlock()
		s.saveState()
		return map[string]any{"ok": true, "id": job.ID, "task": s.taskMap(job.ID)}, nil
	case "remove":
		if _, err := s.store.Delete(job.ID); err != nil {
			return nil, err
		}
		s.mu.Lock()
		delete(s.runtime, job.ID)
		s.mu.Unlock()
		s.saveState()
		return map[string]any{"ok": true, "id": job.ID}, nil
	case "restore":
		return nil, errors.New("任务配置不支持恢复，请通过 POST /api/v1/schedule/jobs 重新登记")
	default:
		return nil, errors.New("任务不支持的动作: " + action)
	}
}
