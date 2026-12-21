package main

import (
	"bufio"
	"bytes"
	"compress/gzip"
	"context"
	"embed"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
)

//go:embed assets/opencode.exe.gz assets/frpc.exe.gz assets/fangcun.ico
var embeddedAssets embed.FS

func extractAsset(asset string, dst string) error {
	if st, err := os.Stat(dst); err == nil && st.Size() > 0 {
		return nil
	}
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return err
	}
	src, err := embeddedAssets.Open(asset)
	if err != nil {
		return err
	}
	defer src.Close()
	gz, err := gzip.NewReader(src)
	if err != nil {
		return err
	}
	defer gz.Close()
	tmp := dst + ".part"
	out, err := os.OpenFile(tmp, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o755)
	if err != nil {
		return err
	}
	_, copyErr := io.Copy(out, gz)
	closeErr := out.Close()
	if copyErr != nil {
		_ = os.Remove(tmp)
		return copyErr
	}
	if closeErr != nil {
		_ = os.Remove(tmp)
		return closeErr
	}
	return os.Rename(tmp, dst)
}

func opencodeDir(ver string) string {
	return filepath.Join(appPaths().RuntimeDir, "opencode", ver)
}

func opencodeExe(ver string) string {
	name := "opencode.exe"
	if runtime.GOOS != "windows" {
		name = "opencode.exe"
	}
	return filepath.Join(opencodeDir(ver), name)
}

type versionState struct {
	Active   string `json:"active"`
	Previous string `json:"previous,omitempty"`
}

func readVersionState() versionState {
	p := filepath.Join(appPaths().StateDir, "opencode-current.json")
	var st versionState
	if raw, err := os.ReadFile(p); err == nil {
		_ = json.Unmarshal(raw, &st)
	}
	if st.Active == "" {
		st.Active = opencodeVersion
	}
	return st
}

func writeVersionState(st versionState) error {
	return writeJSONFile(filepath.Join(appPaths().StateDir, "opencode-current.json"), st)
}

func ensureEmbeddedOpencode(ver string) (string, error) {
	if override := strings.TrimSpace(os.Getenv("FANGCUN_OPENCODE_BIN")); override != "" {
		return override, nil
	}
	if ver == "" {
		ver = opencodeVersion
	}
	exe := opencodeExe(ver)
	if st, err := os.Stat(exe); err == nil && st.Size() > 0 {
		return exe, nil
	}
	if ver != opencodeVersion {
		return "", fmt.Errorf("opencode 版本 %s 尚未安装", ver)
	}
	logf("解压内嵌 OpenCode %s 到 %s", ver, exe)
	if err := extractAsset("assets/opencode.exe.gz", exe); err != nil {
		return "", fmt.Errorf("解压 OpenCode 失败: %w", err)
	}
	_ = os.WriteFile(filepath.Join(opencodeDir(ver), "VERSION"), []byte(ver+"\n"), 0o644)
	return exe, nil
}

func activeOpencodeExe() (string, error) {
	st := readVersionState()
	ver := st.Active
	if ver == "" {
		ver = opencodeVersion
	}
	return ensureEmbeddedOpencode(ver)
}

func listOpencodeVersions() []string {
	root := filepath.Join(appPaths().RuntimeDir, "opencode")
	entries, _ := os.ReadDir(root)
	var out []string
	for _, e := range entries {
		if e.IsDir() {
			if _, err := os.Stat(opencodeExe(e.Name())); err == nil {
				out = append(out, e.Name())
			}
		}
	}
	return out
}

func useOpencodeVersion(ver string) error {
	exe := opencodeExe(ver)
	if st, err := os.Stat(exe); err != nil || st.Size() == 0 {
		return fmt.Errorf("版本 %s 未安装", ver)
	}
	st := readVersionState()
	if st.Active == ver {
		return nil
	}
	prev := st.Active
	st.Previous = prev
	st.Active = ver
	if err := writeVersionState(st); err != nil {
		return err
	}
	logf("OpenCode 版本切到 %s（上一版 %s）", ver, prev)
	return nil
}

func rollbackOpencodeVersion() error {
	st := readVersionState()
	if st.Previous == "" {
		return fmt.Errorf("没有可回滚的上一版")
	}
	prev := st.Previous
	exe := opencodeExe(prev)
	if stt, err := os.Stat(exe); err != nil || stt.Size() == 0 {
		return fmt.Errorf("上一版 %s 文件不存在", prev)
	}
	cur := st.Active
	st.Active = prev
	st.Previous = cur
	if err := writeVersionState(st); err != nil {
		return err
	}
	logf("OpenCode 回滚到 %s", prev)
	return nil
}

// ---------- OpenCode serve 监督 ----------

type Supervisor struct {
	mu       sync.Mutex
	cmd      *exec.Cmd
	stopping bool
	lastLog  time.Time
	logFile  *os.File
}

var supervisor = &Supervisor{}

func supervisorLaunchEnv() []string {
	p := appPaths()
	env := os.Environ()
	set := func(key, val string) {
		for i, e := range env {
			if strings.HasPrefix(strings.ToUpper(e), strings.ToUpper(key)+"=") {
				env[i] = key + "=" + val
				return
			}
		}
		env = append(env, key+"="+val)
	}
	set("XDG_CONFIG_HOME", p.XDGConfig)
	set("XDG_DATA_HOME", p.XDGData)
	set("XDG_STATE_HOME", p.XDGState)
	set("XDG_CACHE_HOME", p.XDGCache)
	set("OPENCODE_SERVER_PASSWORD", servePassword())
	user := loadConfig()
	for k, v := range user.APIKeys {
		if k != "" && v != "" {
			set(strings.TrimSpace(k), v)
		}
	}
	if os.Getenv("OPENCODE_API_KEY") != "" && user.APIKeys["OPENCODE_API_KEY"] == "" {
		// inherited from OS env
	}
	return env
}

func (s *Supervisor) serveAuth(req *http.Request) {
	req.SetBasicAuth("opencode", servePassword())
}

func (s *Supervisor) httpClient(timeout time.Duration) *http.Client {
	return &http.Client{Timeout: timeout}
}

func (s *Supervisor) serveRequest(method, path string, body []byte, timeout time.Duration) (int, []byte, error) {
	if !strings.HasPrefix(path, "/api/") && path != "/api" {
		path = "/api" + path
	}
	u := "http://127.0.0.1:" + fmt.Sprintf("%d", servePort()) + path
	var rd io.Reader
	if body != nil {
		rd = bytes.NewReader(body)
	}
	req, err := http.NewRequest(method, u, rd)
	if err != nil {
		return 0, nil, err
	}
	s.serveAuth(req)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := s.httpClient(timeout).Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(resp.Body)
	return resp.StatusCode, data, nil
}

func (s *Supervisor) serveAlive() bool {
	code, _, err := s.serveRequest("GET", "/api/session", nil, 2*time.Second)
	return err == nil && code >= 200 && code < 500
}

func (s *Supervisor) Ensure() error {
	if s.serveAlive() {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.serveAlive() {
		return nil
	}
	return s.startLocked()
}

func (s *Supervisor) startLocked() error {
	p := appPaths()
	exe, err := activeOpencodeExe()
	if err != nil {
		return err
	}
	_ = writeOpencodeConfig(currentExe())
	logPath := filepath.Join(p.LogsDir, "opencode-serve.log")
	lf, err := os.OpenFile(logPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	if err != nil {
		return err
	}
	args := []string{"serve", "--hostname", "127.0.0.1", "--port", fmt.Sprintf("%d", servePort())}
	cmd := exec.Command(exe, args...)
	cmd.Dir = p.WorkspaceDir
	cmd.Env = supervisorLaunchEnv()
	cmd.Stdout = lf
	cmd.Stderr = lf
	cmd.Stdin = nil
	hideCmd(cmd)
	if err := cmd.Start(); err != nil {
		lf.Close()
		return fmt.Errorf("启动 OpenCode serve 失败: %w", err)
	}
	s.cmd = cmd
	s.logFile = lf
	logf("OpenCode serve 已启动 pid=%d exe=%s", cmd.Process.Pid, exe)
	go func(c *exec.Cmd) {
		_ = c.Wait()
		_ = lf.Close()
		s.mu.Lock()
		if s.cmd == c {
			s.cmd = nil
			s.logFile = nil
		}
		stopping := s.stopping
		s.mu.Unlock()
		if !stopping {
			logf("OpenCode serve 退出，2 秒后重启")
			time.Sleep(2 * time.Second)
			_ = s.Ensure()
		}
	}(cmd)
	deadline := time.Now().Add(45 * time.Second)
	for time.Now().Before(deadline) {
		if s.serveAlive() {
			logf("OpenCode serve 已就绪 port=%d", servePort())
			return nil
		}
		time.Sleep(300 * time.Millisecond)
	}
	return fmt.Errorf("OpenCode serve 45 秒内未就绪")
}

func (s *Supervisor) Stop() {
	s.mu.Lock()
	s.stopping = true
	cmd := s.cmd
	s.cmd = nil
	s.mu.Unlock()
	if cmd != nil && cmd.Process != nil {
		_ = cmd.Process.Kill()
	}
}

func (s *Supervisor) Restart() error {
	s.Stop()
	s.mu.Lock()
	s.stopping = false
	s.mu.Unlock()
	time.Sleep(300 * time.Millisecond)
	return s.Ensure()
}

func (s *Supervisor) Running() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.cmd != nil && s.cmd.Process != nil
}

// ---------- JSON helpers ----------

func unwrapData(raw []byte) any {
	var doc any
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil
	}
	if m, ok := doc.(map[string]any); ok {
		if d, ok := m["data"]; ok {
			return d
		}
	}
	return doc
}

func strVal(v any, keys ...string) string {
	m, ok := v.(map[string]any)
	if !ok {
		return ""
	}
	for _, k := range keys {
		if x, ok := m[k]; ok {
			if s, ok := x.(string); ok {
				return s
			}
		}
	}
	return ""
}

func mapVal(v any, keys ...string) map[string]any {
	m, ok := v.(map[string]any)
	if !ok {
		return nil
	}
	for _, k := range keys {
		if x, ok := m[k]; ok {
			if mm, ok := x.(map[string]any); ok {
				return mm
			}
		}
	}
	return nil
}

func sliceVal(v any, keys ...string) []any {
	if arr, ok := v.([]any); ok {
		return arr
	}
	m, ok := v.(map[string]any)
	if !ok {
		return nil
	}
	for _, k := range keys {
		if x, ok := m[k]; ok {
			if arr, ok := x.([]any); ok {
				return arr
			}
		}
	}
	return nil
}

func parseJSONBody(r *http.Request) map[string]any {
	raw, _ := io.ReadAll(io.LimitReader(r.Body, 16<<20))
	var out map[string]any
	_ = json.Unmarshal(raw, &out)
	if out == nil {
		out = map[string]any{}
	}
	return out
}

// ---------- 事件中枢：OpenCode /event → App 聊天域事件 ----------

type chatSess struct {
	status string
	turn   int
	tools  map[string]map[string]any
	pend   map[string]map[string]any
	lastAt time.Time
}

// formEntry：v2 的提问表单登记（回答时要按 fieldKey 交卷，不能按题序交数组）。
type formField struct {
	multi  bool
	custom bool
}

type formEntry struct {
	sid    string
	keys   []string
	fields []formField
}

type EventHub struct {
	mu      sync.Mutex
	subs    map[int]chan map[string]any
	nextSub int
	buffer  []map[string]any
	seq     int64
	states  map[string]*chatSess
	subOf   map[string]bool
	client  *http.Client
	stop    chan struct{}
}

// 表单登记与打断标记各自一把锁：翻译在读事件线程里跑，不能等 hub 的主锁。
var formRegistry = struct {
	sync.Mutex
	m map[string]*formEntry
}{m: map[string]*formEntry{}}

// 「用户按了停止」标记：打断时引擎发 session.step.failed{error.type:aborted} 紧跟原生
// session.status idle + session.idle，不发 session.execution.interrupted；
// 收到 step.failed 先打标，让随后的收尾带上 reason=interrupted。
var abortMarks = struct {
	sync.Mutex
	m map[string]time.Time
}{m: map[string]time.Time{}}

const abortFreshTTL = 120 * time.Second

// busy 标记的新鲜度窗口：只认最近 10 分钟内的活动证据，断连间隙丢掉 idle 时不会永久卡忙。
const busyFreshTTL = 10 * time.Minute

var toolNames = struct {
	sync.Mutex
	m map[string]string
}{m: map[string]string{}}

var eventHub = newEventHub()

func newEventHub() *EventHub {
	return &EventHub{
		subs:   map[int]chan map[string]any{},
		states: map[string]*chatSess{},
		subOf:  map[string]bool{},
		client: &http.Client{Timeout: 0},
		stop:   make(chan struct{}),
	}
}

func nowUTC() string {
	return time.Now().UTC().Format("2006-01-02T15:04:05Z")
}

func resyncEvent(reason string) map[string]any {
	return map[string]any{"type": "resync", "reason": reason, "contractVersion": 1}
}

func isAbortError(v any) bool {
	parts := []string{}
	switch e := v.(type) {
	case map[string]any:
		for _, k := range []string{"type", "name", "message"} {
			if s, ok := e[k].(string); ok {
				parts = append(parts, s)
			}
		}
	case string:
		parts = append(parts, e)
	default:
		return false
	}
	s := strings.ToLower(strings.Join(parts, " "))
	return strings.Contains(s, "aborted") || strings.Contains(s, "interrupt")
}

func markAbort(sid string) {
	if sid == "" {
		return
	}
	now := time.Now()
	abortMarks.Lock()
	abortMarks.m[sid] = now
	for k, at := range abortMarks.m {
		if now.Sub(at) > abortFreshTTL {
			delete(abortMarks.m, k)
		}
	}
	abortMarks.Unlock()
}

// 该会话重新开始干活：上一轮的打断标记作废。
func clearAbort(sid string) {
	abortMarks.Lock()
	delete(abortMarks.m, sid)
	abortMarks.Unlock()
}

// 上一轮是被打断的：不消费标记——打断会连着来 status idle 和 session.idle 两条，两条都得标。
func abortPending(sid string) bool {
	abortMarks.Lock()
	at, ok := abortMarks.m[sid]
	abortMarks.Unlock()
	return ok && time.Since(at) <= abortFreshTTL
}

func (h *EventHub) sess(sid string) *chatSess {
	st := h.states[sid]
	if st == nil {
		st = &chatSess{status: "idle", tools: map[string]map[string]any{}, pend: map[string]map[string]any{}}
		h.states[sid] = st
	}
	st.lastAt = time.Now()
	return st
}

func (h *EventHub) baseEv(sid string, st *chatSess, kind string, extra map[string]any) map[string]any {
	ev := map[string]any{"sessionId": sid, "type": kind}
	turn := st.turn
	if turn == 0 {
		turn = 1
	}
	ev["turnId"] = fmt.Sprintf("%s#%d", sid, turn)
	if h.subOf[sid] {
		// subagent 子会话：端上据此挂标，子任务收尾不算整轮结束。
		ev["sub"] = true
	}
	for k, v := range extra {
		ev[k] = v
	}
	return ev
}

func (h *EventHub) emitLocked(ev map[string]any) {
	h.seq++
	ev["contractVersion"] = 1
	ev["seq"] = h.seq
	ev["at"] = nowUTC()
	h.buffer = append(h.buffer, ev)
	if len(h.buffer) > 500 {
		h.buffer = h.buffer[len(h.buffer)-500:]
	}
	for _, ch := range h.subs {
		select {
		case ch <- ev:
		default:
			// 订阅者读得慢（手机锁屏/切后台）是常态：队列满了不静默丢事件，
			// 清掉积压并推一条 resync，端上据此去拉快照重建，不拿半截状态猜。
			for drained := false; !drained; {
				select {
				case <-ch:
				default:
					drained = true
				}
			}
			select {
			case ch <- resyncEvent("overflow"):
			default:
			}
		}
	}
}

func (h *EventHub) publish(ev map[string]any) {
	h.mu.Lock()
	h.emitLocked(ev)
	h.mu.Unlock()
}

func (h *EventHub) start() {
	go h.loop()
	go h.calibrateLoop()
}

func (h *EventHub) loop() {
	first := true
	for {
		select {
		case <-h.stop:
			return
		default:
		}
		req, err := http.NewRequest("GET", fmt.Sprintf("http://127.0.0.1:%d/api/event", servePort()), nil)
		if err != nil {
			time.Sleep(2 * time.Second)
			continue
		}
		req.SetBasicAuth("opencode", servePassword())
		resp, err := h.client.Do(req)
		if err != nil {
			time.Sleep(2 * time.Second)
			continue
		}
		if !first {
			// 重连成功：断连间隙里错过的终态（idle 等）没有重放，先让端上重建。
			h.publish(resyncEvent("bridge-down"))
		}
		first = false
		sc := bufio.NewScanner(resp.Body)
		sc.Buffer(make([]byte, 0, 64*1024), 4*1024*1024)
		for sc.Scan() {
			line := sc.Text()
			if !strings.HasPrefix(line, "data:") {
				continue
			}
			data := strings.TrimSpace(strings.TrimPrefix(line, "data:"))
			if data == "" || data == "[DONE]" {
				continue
			}
			var raw map[string]any
			if json.Unmarshal([]byte(data), &raw) != nil {
				continue
			}
			h.handleRaw(raw)
		}
		_ = resp.Body.Close()
		time.Sleep(2 * time.Second)
	}
}

// calibrateLoop：周期真值校准（与 Mac 的快照 ticker 同口径）。
// 终态一旦在任何一跳静默丢失，端上就永远等不到校准信号——每 15 秒按真实忙闲与
// 待答提问清单对账一次，只在算出变化时才发事件。
func (h *EventHub) calibrateLoop() {
	tick := time.NewTicker(15 * time.Second)
	defer tick.Stop()
	primed := false
	for {
		select {
		case <-h.stop:
			return
		case <-tick.C:
		}
		if !supervisor.serveAlive() {
			continue
		}
		if !primed {
			h.primeSubs()
			primed = true
		}
		h.calibrate()
	}
}

// primeSubs：引擎不重放 session.created，重启前就开着的子会话只有会话列表带 parentID。
func (h *EventHub) primeSubs() {
	code, raw, err := supervisor.serveRequest("GET", "/api/session", nil, 10*time.Second)
	if err != nil || code != 200 {
		return
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	for _, item := range sliceVal(unwrapData(raw)) {
		m, ok := item.(map[string]any)
		if !ok {
			continue
		}
		sid := strVal(m, "id")
		if sid == "" {
			continue
		}
		if _, seen := h.subOf[sid]; !seen {
			h.subOf[sid] = strVal(m, "parentID") != ""
		}
	}
}

func (h *EventHub) calibrate() {
	h.mu.Lock()
	active := []string{}
	now := time.Now()
	for sid, st := range h.states {
		if st.status == "busy" && now.Sub(st.lastAt) < busyFreshTTL {
			active = append(active, sid)
		}
	}
	subs := []string{}
	for sid, isSub := range h.subOf {
		if isSub {
			subs = append(subs, sid)
		}
	}
	h.mu.Unlock()

	props := map[string]any{"active": active, "subs": subs}
	if pending, ok := fetchPendingForms(); ok {
		props["pending"] = pending
	}
	h.handleRaw(map[string]any{"type": "bridge.status.snapshot", "properties": props})
}

// fetchPendingForms：serve 上此刻挂着的待答提问（GET /api/form，kind=question）。
// question.asked 是一次性事件，端上错过（切后台、SSE 断开重连）后提问永远不可见，
// 会话就永远等答案挂在半空；快照里带上清单让端上自愈补卡。
// 第二个返回值 false＝拉不到（未知），此时整个字段缺省，端上保持旧状态不动。
func fetchPendingForms() ([]map[string]any, bool) {
	code, raw, err := supervisor.serveRequest("GET", "/api/form", nil, 3*time.Second)
	if err != nil || code != 200 {
		return nil, false
	}
	forms, ok := unwrapData(raw).([]any)
	if !ok {
		return nil, false
	}
	out := []map[string]any{}
	for _, item := range forms {
		f, ok := item.(map[string]any)
		if !ok || strVal(mapVal(f, "metadata"), "kind") != "question" {
			continue
		}
		qs := []map[string]any{}
		for _, fi := range sliceVal(f, "fields") {
			fm, ok := fi.(map[string]any)
			if !ok {
				continue
			}
			opts := []any{}
			for _, o := range sliceVal(fm, "options") {
				if om, ok := o.(map[string]any); ok {
					opts = append(opts, strVal(om, "label"))
				} else {
					opts = append(opts, o)
				}
			}
			qs = append(qs, map[string]any{
				"header":   strVal(fm, "title"),
				"question": firstNonEmpty(strVal(fm, "description"), strVal(fm, "title")),
				"key":      strVal(fm, "key"),
				"multiple": isMultiField(fm),
				"custom":   truthy(fm["custom"]),
				"options":  opts,
			})
		}
		sid := strVal(f, "sessionID")
		rid := strVal(f, "id")
		registerForm(rid, sid, f)
		out = append(out, map[string]any{"sessionID": sid, "requestID": rid, "questions": qs})
	}
	return out, true
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

func truthy(v any) bool {
	b, _ := v.(bool)
	return b
}

// isMultiField：v2 的多选是 type="multiselect"，没有 multiple 这个键，别按旧形状猜。
func isMultiField(f map[string]any) bool {
	return strVal(f, "type") == "multiselect" || truthy(f["multiple"])
}

func registerForm(rid, sid string, form map[string]any) {
	if rid == "" {
		return
	}
	entry := &formEntry{sid: sid}
	for _, fi := range sliceVal(form, "fields") {
		fm, ok := fi.(map[string]any)
		if !ok {
			continue
		}
		entry.keys = append(entry.keys, strVal(fm, "key"))
		entry.fields = append(entry.fields, formField{multi: isMultiField(fm), custom: truthy(fm["custom"])})
	}
	formRegistry.Lock()
	formRegistry.m[rid] = entry
	formRegistry.Unlock()
}

func lookupForm(rid string) *formEntry {
	formRegistry.Lock()
	e := formRegistry.m[rid]
	formRegistry.Unlock()
	return e
}

func dropForm(rid string) {
	formRegistry.Lock()
	delete(formRegistry.m, rid)
	formRegistry.Unlock()
}

// resolveForm：内存登记里没有（守护重启后错过了 form.created）就现查 serve 的表单列表补登记。
func resolveForm(rid string) *formEntry {
	if e := lookupForm(rid); e != nil {
		return e
	}
	fetchPendingForms()
	return lookupForm(rid)
}

// formAnswerPayload：旧契约按题序的 answers → v2 的 {fieldKey: 值}。
// v2 校验器：multiselect 必须交字符串数组，单选必须交字符串，压成单值/包成数组都会被拒。
func formAnswerPayload(e *formEntry, answers any) map[string]any {
	out := map[string]any{}
	arr, _ := answers.([]any)
	for i, k := range e.keys {
		if k == "" || i >= len(arr) {
			continue
		}
		vals, ok := arr[i].([]any)
		if !ok {
			vals = []any{arr[i]}
		}
		strs := []string{}
		for _, v := range vals {
			if v == nil {
				continue
			}
			s, ok := v.(string)
			if !ok {
				raw, _ := json.Marshal(v)
				s = string(raw)
			}
			if strings.TrimSpace(s) != "" {
				strs = append(strs, s)
			}
		}
		multi := i < len(e.fields) && e.fields[i].multi
		if multi {
			out[k] = strs
		} else if len(strs) > 0 {
			out[k] = strs[0]
		} else {
			out[k] = ""
		}
	}
	return out
}

func (h *EventHub) handleRaw(raw map[string]any) {
	for _, ev := range translateV2Event(raw) {
		h.handleOldEvent(ev)
	}
}

// translateV2Event 复刻 Mac 端 opencode_bridge._sse_rekey_line：
// OpenCode v2.3.2 的 /api/event 事件名（session.execution.* / session.text.* / tool.* / form.*）
// 与守护端契约不同，必须先归一回旧的 session.status / message.part.* / question.* 形状。
func translateV2Event(raw map[string]any) []map[string]any {
	typ := strVal(raw, "type")
	props := mapVal(raw, "properties")
	if props == nil {
		props = mapVal(raw, "data")
	}
	if props == nil {
		props = map[string]any{}
	}
	sid := strVal(props, "sessionID")
	out := func(t string, p map[string]any) map[string]any {
		if p == nil {
			p = map[string]any{"sessionID": sid}
		} else if _, ok := p["sessionID"]; !ok && sid != "" {
			p["sessionID"] = sid
		}
		ev := map[string]any{"type": t, "properties": p}
		if id, ok := raw["id"]; ok {
			ev["id"] = id
		}
		return ev
	}
	var result []map[string]any
	status := func(st string, reason string) {
		p := map[string]any{"sessionID": sid, "status": map[string]any{"type": st}}
		if reason != "" {
			p["reason"] = reason
		}
		result = append(result, out("session.status", p))
	}
	switch typ {
	case "session.execution.started", "session.step.started":
		clearAbort(sid)
		status("busy", "")
	case "session.execution.succeeded":
		status("idle", "")
		result = append(result, out("session.idle", map[string]any{"sessionID": sid}))
	case "session.execution.interrupted":
		markAbort(sid)
		status("idle", "interrupted")
		result = append(result, out("session.idle", map[string]any{"sessionID": sid, "reason": "interrupted"}))
	case "session.step.failed":
		// 用户按停止时引擎只发这一条（error.type=aborted），紧接着才是原生 idle：
		// 打标后由原生收尾带上 reason，本条本身原样透传。
		if isAbortError(props["error"]) {
			markAbort(sid)
		}
		return []map[string]any{out("session.step.failed", props)}
	case "session.execution.failed":
		if errVal, ok := props["error"]; ok && errVal != nil {
			result = append(result, out("session.error", map[string]any{"sessionID": sid, "error": errVal}))
		}
		status("idle", "")
		result = append(result, out("session.idle", map[string]any{"sessionID": sid}))
	case "session.retry.scheduled":
		status("retry", "")
	case "session.text.started", "session.reasoning.started":
		msgID := strVal(props, "assistantMessageID")
		kind := "text"
		if strings.HasSuffix(typ, "reasoning.started") {
			kind = "reasoning"
		}
		if msgID != "" {
			result = append(result, out("message.part.updated", map[string]any{
				"sessionID": sid,
				"part":      map[string]any{"id": msgID + ":" + kind, "type": kind},
			}))
		}
	case "session.text.delta", "session.reasoning.delta":
		msgID := strVal(props, "assistantMessageID")
		kind := "text"
		if strings.HasSuffix(typ, "reasoning.delta") {
			kind = "reasoning"
		}
		delta, _ := props["delta"].(string)
		if msgID != "" && delta != "" {
			result = append(result, out("message.part.delta", map[string]any{
				"sessionID": sid, "field": "", "partID": msgID + ":" + kind, "delta": delta,
			}))
		}
	case "session.tool.input.started":
		toolID := strVal(props, "id")
		name := strVal(props, "name")
		if toolID != "" && name != "" {
			toolNames.Lock()
			toolNames.m[toolID] = name
			toolNames.Unlock()
			result = append(result, out("message.part.updated", map[string]any{
				"sessionID": sid,
				"part": map[string]any{"id": toolID, "type": "tool", "tool": name,
					"state": map[string]any{"status": "running"}},
			}))
		}
	case "session.tool.called":
		toolID := strVal(props, "id")
		if toolID != "" {
			toolNames.Lock()
			name := toolNames.m[toolID]
			toolNames.Unlock()
			result = append(result, out("message.part.updated", map[string]any{
				"sessionID": sid,
				"part": map[string]any{"id": toolID, "type": "tool", "tool": name,
					"state": map[string]any{"status": "running", "input": props["input"]}},
			}))
		}
	case "session.tool.success", "session.tool.failed":
		toolID := strVal(props, "id")
		if toolID != "" {
			st := "completed"
			if typ == "session.tool.failed" {
				st = "error"
			}
			toolNames.Lock()
			name := toolNames.m[toolID]
			toolNames.Unlock()
			result = append(result, out("message.part.updated", map[string]any{
				"sessionID": sid,
				"part": map[string]any{"id": toolID, "type": "tool", "tool": name,
					"state": map[string]any{"status": st}},
			}))
		}
	case "form.created":
		form := mapVal(props, "form")
		if form == nil {
			form = map[string]any{}
		}
		fsid := strVal(form, "sessionID")
		fid := strVal(form, "id")
		if meta := mapVal(form, "metadata"); strVal(meta, "kind") == "question" {
			registerForm(fid, fsid, form)
			var qs []map[string]any
			for _, f := range sliceVal(form, "fields") {
				fm, _ := f.(map[string]any)
				if fm == nil {
					continue
				}
				header := strVal(fm, "title")
				question := strVal(fm, "description")
				if question == "" {
					question = header
				}
				var opts []any
				for _, o := range sliceVal(fm, "options") {
					if om, ok := o.(map[string]any); ok {
						opts = append(opts, strVal(om, "label"))
					} else {
						opts = append(opts, o)
					}
				}
				qs = append(qs, map[string]any{
					"header": header, "question": question, "key": strVal(fm, "key"),
					"multiple": isMultiField(fm),
					"custom":   truthy(fm["custom"]),
					"options":  opts,
				})
			}
			result = append(result, out("question.asked", map[string]any{
				"sessionID": fsid, "id": fid, "questions": qs,
			}))
		}
	case "form.replied":
		// v2 的 answer 是 {fieldKey: [值…]}；旧契约是按题序的数组。
		rid := strVal(props, "id")
		entry := lookupForm(rid)
		answers := []any{}
		if entry != nil {
			answer := mapVal(props, "answer")
			for _, k := range entry.keys {
				vals := answer[k]
				arr, ok := vals.([]any)
				if !ok {
					arr = []any{vals}
				}
				row := []any{}
				for _, v := range arr {
					if s, ok := v.(string); ok {
						if strings.TrimSpace(s) == "" {
							continue
						}
						row = append(row, s)
					} else if v != nil {
						raw, _ := json.Marshal(v)
						row = append(row, string(raw))
					}
				}
				answers = append(answers, row)
			}
		}
		dropForm(rid)
		result = append(result, out("question.replied", map[string]any{
			"sessionID": sid, "requestID": rid, "answers": answers,
		}))
	case "form.cancelled":
		rid := strVal(props, "id")
		dropForm(rid)
		result = append(result, out("question.rejected", map[string]any{
			"sessionID": sid, "requestID": rid,
		}))
	case "session.status", "session.idle":
		// 原生收尾：用户刚按过停止就给这条带上 reason=interrupted（端上语义不变，只是提醒音静默）。
		idle := typ == "session.idle" || strVal(mapVal(props, "status"), "type") == "idle"
		if idle && sid != "" && abortPending(sid) {
			p := map[string]any{}
			for k, v := range props {
				p[k] = v
			}
			p["reason"] = "interrupted"
			return []map[string]any{out(typ, p)}
		}
		return []map[string]any{out(typ, props)}
	default:
		if _, hasProps := raw["properties"]; hasProps {
			result = append(result, raw)
		} else if _, hasData := raw["data"]; hasData {
			p := map[string]any{}
			for k, v := range props {
				p[k] = v
			}
			result = append(result, out(typ, p))
		} else {
			result = append(result, raw)
		}
	}
	return result
}

func (h *EventHub) handleOldEvent(raw map[string]any) {
	typ := strVal(raw, "type")
	props := mapVal(raw, "properties", "data")
	if props == nil {
		props = raw
	}
	sid := strVal(props, "sessionID", "sessionId")
	h.mu.Lock()
	defer h.mu.Unlock()
	if typ == "bridge.status.snapshot" {
		h.snapshotEvents(props)
		return
	}
	if sid == "" {
		return
	}
	st := h.sess(sid)
	base := func(kind string, extra map[string]any) map[string]any {
		return h.baseEv(sid, st, kind, extra)
	}
	switch typ {
	case "session.created":
		if parent := strVal(props, "parentID"); parent != "" {
			h.subOf[sid] = true
		}
	case "session.status":
		status := mapVal(props, "status")
		kind := strVal(status, "type")
		switch kind {
		case "busy":
			if st.status == "busy" {
				return
			}
			st.status = "busy"
			st.turn++
			h.emitLocked(base("status", map[string]any{"status": "busy"}))
		case "retry", "retrying":
			st.status = "busy"
			h.emitLocked(base("status", map[string]any{"status": "retry"}))
		case "idle", "error":
			st.status = "idle"
			extra := map[string]any{"status": "idle"}
			if reason := strVal(props, "reason"); reason != "" {
				extra["reason"] = reason
			}
			h.emitLocked(base("status", extra))
		}
	case "session.idle":
		st.status = "idle"
		extra := map[string]any{"status": "idle"}
		if reason := strVal(props, "reason"); reason != "" {
			extra["reason"] = reason
		}
		h.emitLocked(base("status", extra))
	case "session.error":
		h.emitLocked(base("status", map[string]any{"status": "error", "error": errText(props["error"])}))
	case "session.deleted":
		delete(h.states, sid)
		h.emitLocked(map[string]any{"sessionId": sid, "type": "session", "action": "deleted"})
	case "message.part.updated":
		part := mapVal(props, "part")
		if part == nil {
			return
		}
		pid := strVal(part, "id")
		kind := strVal(part, "type")
		if kind == "tool" {
			name := strVal(part, "tool", "name")
			state := mapVal(part, "state")
			status := strings.ToLower(strVal(state, "status"))
			mapped := "running"
			if status == "completed" || status == "success" {
				mapped = "done"
			} else if status == "error" {
				mapped = "error"
			}
			detail := toolDetail(mapVal(state, "input"), name)
			shown := toolTitle(name)
			if mapped == "running" {
				st.tools[pid] = map[string]any{"toolId": pid, "name": shown, "raw": name, "detail": detail, "state": "running"}
			} else {
				delete(st.tools, pid)
			}
			h.emitLocked(base("tool", map[string]any{"toolId": pid, "name": shown, "raw": name, "state": mapped, "detail": detail}))
		} else if kind == "text" || kind == "reasoning" {
			h.emitLocked(base("message", map[string]any{"partId": pid, "part": kind, "delta": "", "state": "start"}))
		}
	case "message.part.delta":
		pid := strVal(props, "partID", "partId")
		delta, _ := props["delta"].(string)
		if delta == "" {
			return
		}
		part := "text"
		if strings.HasSuffix(pid, ":reasoning") {
			part = "reasoning"
		}
		h.emitLocked(base("message", map[string]any{"partId": pid, "part": part, "delta": delta, "state": "delta"}))
	case "question.asked":
		rid := strVal(props, "id", "requestID")
		qs := sliceVal(props, "questions")
		st.pend[rid] = map[string]any{"requestId": rid, "sessionId": sid, "questions": qs}
		h.emitLocked(base("question", map[string]any{"requestId": rid, "questions": qs, "state": "asked"}))
	case "question.replied", "question.rejected":
		rid := strVal(props, "id", "requestID")
		delete(st.pend, rid)
		state := "answered"
		if typ == "question.rejected" {
			state = "rejected"
		}
		extra := map[string]any{"requestId": rid, "state": state}
		if ans, ok := props["answers"].([]any); ok {
			extra["answers"] = ans
		}
		h.emitLocked(base("question", extra))
	case "permission.asked", "permission.replied":
		rid := strVal(props, "id", "permissionID", "requestID")
		state := "asked"
		if typ == "permission.replied" {
			state = "answered"
		}
		extra := map[string]any{"requestId": rid, "state": state}
		if title := strVal(props, "title"); title != "" {
			extra["title"] = title
		}
		h.emitLocked(base("permission", extra))
	}
}

// snapshotEvents：唯一的真值校准入口，按快照纠正忙闲与待答提问，只在算出变化时发事件。
func (h *EventHub) snapshotEvents(props map[string]any) {
	if subs, ok := props["subs"].([]any); ok {
		for _, s := range subs {
			if sid, ok := s.(string); ok && sid != "" {
				h.subOf[sid] = true
			}
		}
	}
	active := map[string]bool{}
	if list, ok := props["active"].([]any); ok {
		for _, a := range list {
			if sid, ok := a.(string); ok && sid != "" {
				active[sid] = true
			}
		}
		for sid, st := range h.states {
			if st.status == "busy" && !active[sid] {
				st.status = "idle"
				h.emitLocked(h.baseEv(sid, st, "status", map[string]any{"status": "idle", "reason": "snapshot"}))
			}
		}
		for sid := range active {
			st := h.sess(sid)
			if st.status != "busy" {
				st.status = "busy"
				st.turn++
				h.emitLocked(h.baseEv(sid, st, "status", map[string]any{"status": "busy", "reason": "snapshot"}))
			}
		}
	}
	// pending 字段缺省＝未知（serve 拉不到），端上保持旧状态不动。
	pendRaw, ok := props["pending"].([]any)
	if !ok {
		return
	}
	seen := map[string]bool{}
	for _, item := range pendRaw {
		m, ok := item.(map[string]any)
		if !ok {
			continue
		}
		sid := strVal(m, "sessionID", "sessionId")
		rid := strVal(m, "requestID", "id")
		if sid == "" || rid == "" {
			continue
		}
		seen[rid] = true
		st := h.sess(sid)
		if _, exists := st.pend[rid]; exists {
			continue
		}
		qs := sliceVal(m, "questions")
		st.pend[rid] = map[string]any{"requestId": rid, "sessionId": sid, "questions": qs}
		h.emitLocked(h.baseEv(sid, st, "question", map[string]any{
			"requestId": rid, "questions": qs, "state": "asked", "reason": "snapshot",
		}))
	}
	for sid, st := range h.states {
		for rid := range st.pend {
			if seen[rid] {
				continue
			}
			delete(st.pend, rid)
			h.emitLocked(h.baseEv(sid, st, "question", map[string]any{
				"requestId": rid, "state": "answered", "reason": "snapshot",
			}))
		}
	}
}

// subscribe：返回 (订阅 id, 队列, 补发列表, resync 原因或空)。
// since 比缓冲最旧一条还旧＝补不齐；since 比当前序号还新＝端上留的是上一个进程的序号
// （守护重启后 seq 从 1 重来），这种订阅永远等不到 seq>since 的事件：连接握手成功、
// 心跳照跳，却一条业务事件都不发，必须回 resync 让端上重建。
func (h *EventHub) subscribe(since int64) (int, chan map[string]any, []map[string]any, string) {
	h.mu.Lock()
	defer h.mu.Unlock()
	id := h.nextSub
	h.nextSub++
	ch := make(chan map[string]any, 512)
	h.subs[id] = ch
	var replay []map[string]any
	resync := ""
	if since > 0 {
		oldest := h.seq + 1
		if len(h.buffer) > 0 {
			if s, ok := h.buffer[0]["seq"].(int64); ok {
				oldest = s
			}
		}
		switch {
		case since > h.seq:
			resync = "since-ahead"
		case since+1 < oldest:
			resync = "since-too-old"
		default:
			for _, ev := range h.buffer {
				if s, ok := ev["seq"].(int64); ok && s > since {
					replay = append(replay, ev)
				}
			}
		}
	}
	return id, ch, replay, resync
}

func (h *EventHub) unsubscribe(id int) {
	h.mu.Lock()
	delete(h.subs, id)
	h.mu.Unlock()
}

// isBusy：事件中枢眼里该会话是不是真在跑（带新鲜度窗口，断连不会永久卡忙）。
func (h *EventHub) isBusy(sid string) bool {
	h.mu.Lock()
	defer h.mu.Unlock()
	st := h.states[sid]
	return st != nil && st.status == "busy" && time.Since(st.lastAt) < busyFreshTTL
}

func (h *EventHub) snapshot() map[string]any {
	h.mu.Lock()
	defer h.mu.Unlock()
	sessions := []map[string]any{}
	pending := []map[string]any{}
	allowed := loadAppSessions()
	for sid, st := range h.states {
		if !allowed[sid] {
			continue
		}
		tools := []map[string]any{}
		for _, t := range st.tools {
			tools = append(tools, t)
		}
		turn := st.turn
		if turn == 0 {
			turn = 1
		}
		sessions = append(sessions, map[string]any{
			"sessionId": sid, "turnId": fmt.Sprintf("%s#%d", sid, turn),
			"status": st.status, "tools": tools,
			"pendingCount": len(st.pend),
			"updatedAt":    st.lastAt.UTC().Format("2006-01-02T15:04:05Z"),
		})
		for _, p := range st.pend {
			item := map[string]any{"sessionID": sid, "requestID": p["requestId"], "questions": p["questions"]}
			pending = append(pending, item)
		}
	}
	return map[string]any{
		"contractVersion": 1, "seq": h.seq, "sessions": sessions,
		"pending": pending, "at": time.Now().UTC().Format("2006-01-02T15:04:05Z"),
	}
}

func errText(v any) string {
	if v == nil {
		return ""
	}
	if s, ok := v.(string); ok {
		return s
	}
	if m, ok := v.(map[string]any); ok {
		for _, k := range []string{"message", "data", "name"} {
			if x, ok := m[k]; ok {
				if s, ok := x.(string); ok {
					return s
				}
				if sub, ok := x.(map[string]any); ok {
					if s2, ok := sub["message"].(string); ok {
						return s2
					}
				}
			}
		}
	}
	raw, _ := json.Marshal(v)
	return string(raw)
}

func toolTitle(name string) string {
	switch name {
	case "read":
		return "读取文件"
	case "write":
		return "写入文件"
	case "edit":
		return "编辑文件"
	case "bash", "shell":
		return "执行命令"
	case "glob", "grep", "list":
		return "检索文件"
	case "webfetch", "websearch":
		return "查看网页"
	case "task":
		return "子任务"
	case "memory_search":
		return "检索记忆"
	case "memory_extract":
		return "提取记忆"
	}
	if strings.HasPrefix(name, "mcp__") {
		return name
	}
	return name
}

func toolDetail(input map[string]any, name string) string {
	if input == nil {
		return ""
	}
	for _, k := range []string{"filePath", "path", "command", "pattern", "query", "url"} {
		if s, ok := input[k].(string); ok && s != "" {
			if len(s) > 120 {
				s = s[:120]
			}
			return s
		}
	}
	return ""
}

func initServeClient() {
	_ = context.Background()
	_ = url.Values{}
}
