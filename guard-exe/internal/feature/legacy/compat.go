package legacy

import (
	"bufio"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

// RegisterCompat 补齐旧 Python 契约里剩下的管理面/工具面接口：
// 纯本地动作用 Go 直接实现，依赖旧 Python 侧车（成像、漫剧 runner、Android 构建、
// OpenCode 会话库、记忆写入）的动作统一经常驻 Python worker 调旧 guard 模块，行为与旧版一致。

const compatWorkerScript = `
import sys, os, json

if os.environ.get('GUARD_AI_ROOT'):
    sys.path.insert(0, os.path.join(os.environ['GUARD_AI_ROOT'], 'Core'))
    sys.path.insert(0, os.environ['GUARD_AI_ROOT'])

def handle(req):
    action = req.get('action')
    if action == 'tools.dispatch':
        from guard import tools
        method = req.get('method')
        path = req.get('path')
        query = req.get('query') or {}
        body = req.get('body')
        try:
            op, payload, warnings = tools.dispatch(method, path, query, body)
            return {'ok': True, 'operation': op, 'payload': payload, 'warnings': warnings or []}
        except tools.ToolError as e:
            err = {'code': e.code, 'message': e.message, 'retryable': bool(e.retryable)}
            if getattr(e, 'details', None) is not None:
                err['details'] = e.details
            return {'ok': False, 'error': err, 'status': e.status or 400}
    if action == 'manju':
        from guard import manju
        op = req.get('op')
        a = req.get('args') or {}
        try:
            if op == 'follows':
                res = manju.follows()
            elif op == 'discover':
                res = manju.discover(limit=a.get('limit', 18), cursor=a.get('cursor', ''), status=a.get('status', 'creation_status_1'))
            elif op == 'ranking':
                res = manju.ranking()
            elif op == 'releases':
                res = manju.releases(a.get('date', ''))
            elif op == 'search':
                res = manju.search(a.get('q', ''), a.get('cursor', ''))
            elif op == 'follow':
                res = manju.follow(a.get('body') or {})
            elif op == 'unfollow':
                res = manju.unfollow(a.get('body') or {})
            elif op == 'ack':
                res = manju.ack(a.get('body') or {})
            elif op == 'ack_all':
                res = manju.ack_all()
            elif op == 'covers':
                res = manju.covers(a.get('ids') or [])
            elif op == 'check':
                res = manju.check()
            else:
                return {'ok': False, 'error': 'not-found', 'message': 'unknown manju op', 'status': 404}
            return {'ok': True, 'payload': res}
        except manju.ManjuError as e:
            return {'ok': False, 'manju': True, 'error': e.code, 'message': e.message,
                    'status': getattr(e, 'status', 502) or 502, 'extra': getattr(e, 'extra', {}) or {}}
    if action == 'scan':
        from guard import config
        from guard.ports import scan as _scan
        op = req.get('op')
        a = req.get('args') or {}
        try:
            if op == 'status':
                try:
                    engine = _scan.engine_status()
                    payload = {'ok': True,
                               'available': bool(engine.get('available')) or _scan.RUNNER.is_file(),
                               'modes': list(_scan.MODES),
                               'modeLabels': dict(_scan.MODE_LABELS),
                               'defaultMode': _scan.DEFAULT_MODE,
                               'aliases': dict(_scan.ALIASES),
                               'outputDir': str(config.SCAN_OUTPUT_DIR),
                               'runner': str(_scan.RUNNER),
                               'engine': engine,
                               'path': 'camscanner' if engine.get('available') else 'local'}
                except Exception as exc:
                    payload = {'ok': True, 'available': False, 'reason': str(exc)}
                return {'ok': True, 'payload': payload}
            if op == 'enhance':
                info = _scan.process_upload(
                    a.get('path', ''),
                    mode=a.get('mode', _scan.DEFAULT_MODE),
                    auto_crop=bool(a.get('autoCrop', True)),
                    grow=a.get('grow', 0),
                    keep_source=bool(a.get('keepSource', False)))
                if a.get('move'):
                    final = _scan.move(info['output'])
                    info['output'] = str(final)
                info['ok'] = True
                return {'ok': True, 'payload': info}
            if op == 'pdf':
                images = a.get('images') or []
                if not isinstance(images, list) or not images:
                    return {'ok': False, 'error': 'bad-request', 'message': 'images 要给出至少一张图的路径', 'status': 400}
                info = _scan.to_pdf([str(x) for x in images], name=a.get('name', ''),
                                    keep_images=bool(a.get('keepImages', True)))
                info['ok'] = True
                return {'ok': True, 'payload': info}
            return {'ok': False, 'error': 'not-found', 'message': 'unknown scan op', 'status': 404}
        except _scan.ScanError as e:
            return {'ok': False, 'error': 'scan_' + e.kind, 'message': e.detail,
                    'retryable': e.kind == 'timeout',
                    'status': 504 if e.kind == 'timeout' else 500}
        except Exception as e:
            return {'ok': False, 'error': 'scan_failed', 'message': str(e), 'retryable': False, 'status': 500}
    if action == 'distill':
        from guard import archive, dream, memory, opencode_sessions
        op = req.get('op')
        a = req.get('args') or {}
        try:
            if op == 'sessions':
                res = opencode_sessions.list_sessions()
            elif op == 'locks':
                res = sorted(opencode_sessions.locked_sessions())
            elif op == 'delete':
                res = opencode_sessions.delete_session(a.get('sessionId'))
            elif op == 'ledger':
                res = archive.ledger_get()
            elif op == 'ledger_prune':
                res = archive.ledger_prune(live_keys=a.get('liveKeys') or [])
            elif op == 'updated_on':
                res = memory.updated_on()
            elif op == 'make_room':
                res = dream.make_room()
            else:
                return {'ok': False, 'error': 'unknown distill op: ' + str(op), 'status': 404}
            return {'ok': True, 'payload': res}
        except Exception as e:
            return {'ok': False, 'error': str(e), 'status': 500}
    return {'ok': False, 'error': 'not-found', 'message': 'unknown compat action', 'status': 404}

real_out = sys.stdout
for line in sys.stdin:
    line = line.strip()
    if not line:
        continue
    try:
        req = json.loads(line)
    except Exception:
        continue
    # 旧模块偶尔往 stdout 打日志，别污染 JSON 行协议
    sys.stdout = sys.stderr
    try:
        out = handle(req)
    except Exception as exc:
        out = {'ok': False, 'error': {'code': 'INTERNAL_ERROR', 'message': str(exc), 'retryable': False}, 'status': 500}
    finally:
        sys.stdout = real_out
    real_out.write(json.dumps(out, ensure_ascii=False) + '\n')
    real_out.flush()
`

type pyWorker struct {
	key    string
	aiRoot string
	mu     sync.Mutex
	cmd    *exec.Cmd
	stdin  io.WriteCloser
	reader *bufio.Reader
}

func (s *Service) workerFor(key string) *pyWorker {
	s.workersMu.Lock()
	defer s.workersMu.Unlock()
	if s.pyWorkers == nil {
		s.pyWorkers = map[string]*pyWorker{}
	}
	w := s.pyWorkers[key]
	if w == nil {
		w = &pyWorker{key: key, aiRoot: s.aiRoot}
		s.pyWorkers[key] = w
	}
	return w
}

func findCompatPython(aiRoot string) string {
	for _, k := range []string{"FANGCUN_PYTHON", "GUARD_PYTHON"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	cands := []string{
		filepath.Join(aiRoot, "Core", ".venv", "bin", "python"),
		filepath.Join(aiRoot, "Core", ".venv", "bin", "python3"),
	}
	if runtimeRoot := filepath.Join(aiRoot, "assets", "runtime", "python"); runtimeRoot != "" {
		if entries, err := os.ReadDir(runtimeRoot); err == nil {
			for _, e := range entries {
				if !e.IsDir() {
					continue
				}
				for _, name := range []string{"python3.14", "python3.13", "python3.12", "python3"} {
					p := filepath.Join(runtimeRoot, e.Name(), "bin", name)
					if _, statErr := os.Stat(p); statErr == nil {
						cands = append(cands, p)
					}
				}
			}
		}
	}
	for _, c := range cands {
		if st, err := os.Stat(c); err == nil && !st.IsDir() {
			return c
		}
	}
	if p, err := exec.LookPath("python3"); err == nil {
		return p
	}
	return "python3"
}

func envWith(overrides map[string]string) []string {
	merged := map[string]string{}
	for _, kv := range os.Environ() {
		if i := strings.IndexByte(kv, '='); i > 0 {
			merged[kv[:i]] = kv[i+1:]
		}
	}
	for k, v := range overrides {
		merged[k] = v
	}
	out := make([]string, 0, len(merged))
	for k, v := range merged {
		out = append(out, k+"="+v)
	}
	sort.Strings(out)
	return out
}

func (s *Service) workerEnv(python string) []string {
	dataDir := kernel.DefaultPaths().DataDir
	opencodeDB := filepath.Join(dataDir, "xdg", "data", "opencode", "opencode.db")
	pyPath := filepath.Join(s.aiRoot, "Core") + string(os.PathListSeparator) + s.aiRoot
	if old := strings.TrimSpace(os.Getenv("PYTHONPATH")); old != "" {
		pyPath = pyPath + string(os.PathListSeparator) + old
	}
	return envWith(map[string]string{
		"GUARD_AI_ROOT":          s.aiRoot,
		"PYTHONPATH":             pyPath,
		"GUARD_OPENCODE_DB_FILE": opencodeDB,
	})
}

func (w *pyWorker) ensure() error {
	if w.cmd != nil {
		return nil
	}
	python := findCompatPython(w.aiRoot)
	cmd := exec.Command(python, "-u", "-c", compatWorkerScript)
	cmd.Env = (&Service{aiRoot: w.aiRoot}).workerEnv(python)
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		_ = stdin.Close()
		return err
	}
	cmd.Stderr = io.Discard
	if err := cmd.Start(); err != nil {
		_ = stdin.Close()
		return err
	}
	w.cmd = cmd
	w.stdin = stdin
	w.reader = bufio.NewReaderSize(stdout, 1<<20)
	return nil
}

func (w *pyWorker) kill() {
	if w.cmd != nil {
		if w.stdin != nil {
			_ = w.stdin.Close()
		}
		if w.cmd.Process != nil {
			_ = w.cmd.Process.Kill()
		}
		_ = w.cmd.Wait()
	}
	w.cmd = nil
	w.stdin = nil
	w.reader = nil
}

func (w *pyWorker) call(req map[string]any, timeout time.Duration) (map[string]any, error) {
	w.mu.Lock()
	defer w.mu.Unlock()
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		if err := w.ensure(); err != nil {
			lastErr = err
			continue
		}
		raw, _ := json.Marshal(req)
		raw = append(raw, '\n')
		if _, err := w.stdin.Write(raw); err != nil {
			lastErr = err
			w.kill()
			continue
		}
		type result struct {
			line []byte
			err  error
		}
		ch := make(chan result, 1)
		reader := w.reader
		go func() {
			line, err := reader.ReadBytes('\n')
			ch <- result{line, err}
		}()
		timer := time.NewTimer(timeout)
		select {
		case r := <-ch:
			timer.Stop()
			if r.err != nil {
				lastErr = r.err
				w.kill()
				continue
			}
			var out map[string]any
			if err := json.Unmarshal(r.line, &out); err != nil {
				lastErr = fmt.Errorf("兼容侧车回包无法解析: %w", err)
				w.kill()
				continue
			}
			return out, nil
		case <-timer.C:
			w.kill()
			return nil, fmt.Errorf("兼容侧车处理超时（%s）", timeout)
		}
	}
	if lastErr == nil {
		lastErr = errors.New("兼容侧车不可用")
	}
	return nil, lastErr
}

func (s *Service) sidecar(key string, req map[string]any, timeout time.Duration) (map[string]any, error) {
	w := s.workerFor(key)
	// pyWorker.ensure 需要 aiRoot；workerFor 创建时已带上。
	return w.call(req, timeout)
}

// DistillCall 调旧 Python 模块的机械动作（会话库、台账、记忆计数、腾容量）。
func (s *Service) DistillCall(op string, args map[string]any, timeout time.Duration) (any, error) {
	out, err := s.sidecar("distill", map[string]any{"action": "distill", "op": op, "args": args}, timeout)
	if err != nil {
		return nil, err
	}
	if ok, _ := out["ok"].(bool); ok {
		return out["payload"], nil
	}
	if msg, _ := out["error"].(string); msg != "" {
		return nil, errors.New(msg)
	}
	return nil, errors.New("兼容侧车处理失败")
}

// ---------- 兼容路由 ----------

func (s *Service) RegisterCompat(g *gateway.Gateway) {
	s.registerToolCompat(g)
	s.registerScanCompat(g)
	s.registerManjuCompat(g)
	s.registerAPKs(g)
}

func (s *Service) registerToolCompat(g *gateway.Gateway) {
	g.GET("/v1/bili", "B 站视频内容提取（元数据 + 字幕/语音转写正文）", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "GET", "/v1/bili", "bili", 20*time.Minute)
	})
	g.POST("/v1/memory/write", "记忆写入唯一入口（查重与校验内置）", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "POST", "/v1/memory/write", "memory", 60*time.Second)
	})
	g.GET("/v1/memory", "长期记忆只读检索（kind=index/search/doc）", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "GET", "/v1/memory", "memory", 60*time.Second)
	})
	g.GET("/v1/archive/digest", "会话干净正文（过滤注入段，分角色）", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "GET", "/v1/archive/digest", "archive", 120*time.Second)
	})
	g.GET("/v1/archive/ledger", "提炼台账（sessionId→处理时间）", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "GET", "/v1/archive/ledger", "archive", 30*time.Second)
	})
	g.POST("/v1/archive/ledger", "写/删提炼台账条目", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "POST", "/v1/archive/ledger", "archive", 30*time.Second)
	})
	g.GET("/v1/opencode/sessions", "列 OpenCode 全部会话（v1/v2 双布局）", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "GET", "/v1/opencode/sessions", "opencode", 60*time.Second)
	})
	g.GET("/v1/opencode/session/digest", "读 OpenCode 单会话干净正文", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "GET", "/v1/opencode/session/digest", "opencode", 120*time.Second)
	})
	g.POST("/v1/android/pair", "无线调试配对并连接", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "POST", "/v1/android/pair", "android", 90*time.Second)
	})
	g.POST("/v1/android/reconnect", "无线调试自动重连", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "POST", "/v1/android/reconnect", "android", 120*time.Second)
	})
	g.POST("/v1/android/build", "构建并安装 Android APK", func(w http.ResponseWriter, r *http.Request) {
		s.proxyToolsDispatch(w, r, "POST", "/v1/android/build", "android", 12*time.Minute)
	})
}

func compatRequestID(r *http.Request) string {
	if v := strings.TrimSpace(r.Header.Get("X-Request-Id")); v != "" {
		return v
	}
	return fmt.Sprintf("guard-%d", time.Now().UnixMilli())
}

var envelopeReserved = map[string]bool{
	"schemaVersion": true, "ok": true, "requestId": true, "operation": true, "service": true,
	"fetchedAt": true, "data": true, "warnings": true, "error": true,
}

func writeCompatEnvelope(w http.ResponseWriter, r *http.Request, status int, operation string, payload any, warnings any) {
	env := map[string]any{
		"schemaVersion": "1.1",
		"ok":            true,
		"requestId":     compatRequestID(r),
		"operation":     operation,
		"service":       "guard",
		"fetchedAt":     time.Now().UTC().Format("2006-01-02T15:04:05.000Z"),
		"data":          payload,
		"warnings":      warnings,
		"error":         nil,
	}
	if env["warnings"] == nil {
		env["warnings"] = []any{}
	}
	if pm, ok := payload.(map[string]any); ok {
		for k, v := range pm {
			if !envelopeReserved[k] {
				env[k] = v
			}
		}
	}
	gateway.WriteJSON(w, status, env)
}

func writeCompatError(w http.ResponseWriter, r *http.Request, status int, code, message string, retryable bool, details any) {
	errObj := map[string]any{"code": code, "message": message, "retryable": retryable}
	if details != nil {
		errObj["details"] = details
	}
	if status <= 0 {
		status = 400
	}
	gateway.WriteJSON(w, status, map[string]any{
		"schemaVersion": "1.1",
		"ok":            false,
		"requestId":     compatRequestID(r),
		"operation":     "",
		"service":       "guard",
		"fetchedAt":     time.Now().UTC().Format("2006-01-02T15:04:05.000Z"),
		"data":          nil,
		"warnings":      []any{},
		"error":         errObj,
	})
}

func (s *Service) proxyToolsDispatch(w http.ResponseWriter, r *http.Request, method, path, key string, timeout time.Duration) {
	query := map[string]any{}
	for k, vals := range r.URL.Query() {
		query[k] = vals
	}
	var body any
	if method == http.MethodPost {
		raw, err := io.ReadAll(io.LimitReader(r.Body, 8<<20))
		if err != nil {
			writeCompatError(w, r, 400, "INVALID_ARGUMENT", "读取请求体失败", false, nil)
			return
		}
		if len(strings.TrimSpace(string(raw))) == 0 {
			body = map[string]any{}
		} else if err := json.Unmarshal(raw, &body); err != nil {
			writeCompatError(w, r, 400, "INVALID_ARGUMENT", "请求体要是一段 JSON", false, nil)
			return
		}
	}
	out, err := s.sidecar(key, map[string]any{
		"action": "tools.dispatch", "method": method, "path": path, "query": query, "body": body,
	}, timeout)
	if err != nil {
		writeCompatError(w, r, 503, "COMPAT_UNAVAILABLE", err.Error(), true, nil)
		return
	}
	if okv, _ := out["ok"].(bool); okv {
		op, _ := out["operation"].(string)
		writeCompatEnvelope(w, r, http.StatusOK, op, out["payload"], out["warnings"])
		return
	}
	status := int(numLike(out["status"], 400))
	code, msg, retryable, details := "INTERNAL_ERROR", "兼容侧车失败", false, any(nil)
	switch e := out["error"].(type) {
	case map[string]any:
		code, _ = e["code"].(string)
		msg, _ = e["message"].(string)
		retryable, _ = e["retryable"].(bool)
		details = e["details"]
	case string:
		code = e
		msg, _ = out["message"].(string)
	}
	if code == "" {
		code = "INTERNAL_ERROR"
	}
	if msg == "" {
		msg = code
	}
	writeCompatError(w, r, status, code, msg, retryable, details)
}

func numLike(v any, def int) int {
	switch x := v.(type) {
	case float64:
		return int(x)
	case int:
		return x
	case string:
		if n, err := strconv.Atoi(x); err == nil {
			return n
		}
	}
	return def
}

func intQuery(r *http.Request, key string, def, low, high int) int {
	n := def
	if raw := strings.TrimSpace(r.URL.Query().Get(key)); raw != "" {
		if v, err := strconv.Atoi(raw); err == nil {
			n = v
		}
	}
	if n < low {
		n = low
	}
	if n > high {
		n = high
	}
	return n
}

// ---------- 扫描增强（复用旧 Python 成像侧车） ----------

func (s *Service) registerScanCompat(g *gateway.Gateway) {
	g.GET("/api/v1/scan/status", "扫描增强能力自述", func(w http.ResponseWriter, r *http.Request) {
		out, err := s.sidecar("scan", map[string]any{"action": "scan", "op": "status"}, 30*time.Second)
		if err != nil {
			gateway.OK(w, map[string]any{"available": false, "reason": err.Error()})
			return
		}
		if payload, ok := out["payload"].(map[string]any); ok {
			payload["ok"] = true
			gateway.WriteJSON(w, http.StatusOK, payload)
			return
		}
		gateway.OK(w, map[string]any{"available": false, "reason": "扫描能力不可用"})
	})
	g.POST("/api/v1/scan/enhance", "一张原图 → 成品扫描图（EXIF 摆正 + 定四角 + 透视校正 + 增强）", func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
			gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON，带上 path（.tmp 里的图）")
			return
		}
		if p, _ := body["path"].(string); strings.TrimSpace(p) == "" {
			gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON，带上 path（.tmp 里的图）")
			return
		}
		out, err := s.sidecar("scan", map[string]any{"action": "scan", "op": "enhance", "args": body}, 4*time.Minute)
		writeScanResult(w, out, err)
	})
	g.POST("/api/v1/scan/pdf", "多张成品图 → 一个多页 A4 PDF", func(w http.ResponseWriter, r *http.Request) {
		var body map[string]any
		if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
			gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON，带上 images（图片路径数组）")
			return
		}
		images, _ := body["images"].([]any)
		if len(images) == 0 {
			gateway.Fail(w, http.StatusBadRequest, "bad-request", "images 要给出至少一张图的路径")
			return
		}
		out, err := s.sidecar("scan", map[string]any{"action": "scan", "op": "pdf", "args": body}, 4*time.Minute)
		writeScanResult(w, out, err)
	})
}

func writeScanResult(w http.ResponseWriter, out map[string]any, err error) {
	if err != nil {
		gateway.WriteJSON(w, http.StatusBadGateway, map[string]any{"ok": false, "error": "scan_unavailable", "message": err.Error(), "retryable": true})
		return
	}
	if okv, _ := out["ok"].(bool); okv {
		if payload, ok := out["payload"].(map[string]any); ok {
			payload["ok"] = true
			gateway.WriteJSON(w, http.StatusOK, payload)
			return
		}
		gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true})
		return
	}
	body := map[string]any{
		"ok":        false,
		"error":     strOr(out["error"], "scan_failed"),
		"message":   strOr(out["message"], "扫描处理失败"),
		"retryable": out["retryable"] == true,
	}
	gateway.WriteJSON(w, numLike(out["status"], 500), body)
}

func strOr(v any, def string) string {
	if s, ok := v.(string); ok && s != "" {
		return s
	}
	return def
}

// ---------- 漫剧追更（复用旧 Python manju 模块 + Node runner） ----------

func (s *Service) manjuCall(w http.ResponseWriter, r *http.Request, op string, args map[string]any, timeout time.Duration) {
	out, err := s.sidecar("manju", map[string]any{"action": "manju", "op": op, "args": args}, timeout)
	if err != nil {
		gateway.WriteJSON(w, http.StatusBadGateway, map[string]any{"ok": false, "error": "manju_unavailable", "message": err.Error()})
		return
	}
	if okv, _ := out["ok"].(bool); okv {
		payload, ok := out["payload"].(map[string]any)
		if !ok {
			payload = map[string]any{"ok": true, "data": out["payload"]}
		}
		gateway.WriteJSON(w, http.StatusOK, payload)
		return
	}
	body := map[string]any{
		"ok":      false,
		"error":   strOr(out["error"], "manju_failed"),
		"message": strOr(out["message"], "漫剧接口失败"),
	}
	if extra, ok := out["extra"].(map[string]any); ok {
		for k, v := range extra {
			if _, exists := body[k]; !exists {
				body[k] = v
			}
		}
	}
	gateway.WriteJSON(w, numLike(out["status"], 502), body)
}

func decodeBodyMap(r *http.Request) map[string]any {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	if body == nil {
		body = map[string]any{}
	}
	return body
}

func (s *Service) registerManjuCompat(g *gateway.Gateway) {
	g.GET("/api/v1/manju/follows", "红果漫剧追更清单", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "follows", map[string]any{}, 30*time.Second)
	})
	g.GET("/api/v1/manju/discover", "漫剧发现（在更）", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "discover", map[string]any{
			"limit":  intQuery(r, "limit", 18, 1, 30),
			"cursor": r.URL.Query().Get("cursor"),
			"status": firstNonEmptyStr(r.URL.Query().Get("status"), "creation_status_1"),
		}, 2*time.Minute)
	})
	g.GET("/api/v1/manju/ranking", "漫剧榜", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "ranking", map[string]any{}, 2*time.Minute)
	})
	g.GET("/api/v1/manju/releases", "漫剧上新日历", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "releases", map[string]any{"date": strings.TrimSpace(r.URL.Query().Get("date"))}, 2*time.Minute)
	})
	g.GET("/api/v1/manju/search", "搜红果漫剧（按游标翻页）", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "search", map[string]any{
			"q":      strings.TrimSpace(r.URL.Query().Get("q")),
			"cursor": strings.TrimSpace(r.URL.Query().Get("cursor")),
		}, 2*time.Minute)
	})
	g.POST("/api/v1/manju/follow", "追更一部漫剧", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "follow", map[string]any{"body": decodeBodyMap(r)}, 2*time.Minute)
	})
	g.POST("/api/v1/manju/unfollow", "取消追更", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "unfollow", map[string]any{"body": decodeBodyMap(r)}, 30*time.Second)
	})
	g.POST("/api/v1/manju/ack", "标记一部已看过", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "ack", map[string]any{"body": decodeBodyMap(r)}, 30*time.Second)
	})
	g.POST("/api/v1/manju/ack-all", "全部标为已看过", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "ack_all", map[string]any{}, 30*time.Second)
	})
	g.POST("/api/v1/manju/covers", "按 id 补漫剧封面", func(w http.ResponseWriter, r *http.Request) {
		body := decodeBodyMap(r)
		ids, _ := body["ids"].([]any)
		s.manjuCall(w, r, "covers", map[string]any{"ids": ids}, 2*time.Minute)
	})
	g.POST("/api/v1/manju/check", "立即扫一遍追更清单", func(w http.ResponseWriter, r *http.Request) {
		s.manjuCall(w, r, "check", map[string]any{}, 3*time.Minute)
	})
}

func firstNonEmptyStr(vals ...string) string {
	for _, v := range vals {
		if strings.TrimSpace(v) != "" {
			return v
		}
	}
	return ""
}

// ---------- 已登记 Android 项目安装包 ----------

type androidProject struct {
	Key         string
	Name        string
	Root        string
	APKRel      string
	PackageName string
}

func (s *Service) androidProjects() []androidProject {
	androidRoot := filepath.Join(s.aiRoot, "fangcun", "android")
	return []androidProject{
		{Key: "service-manager", Name: "守护 服务管理器", Root: androidRoot, APKRel: "app/build/outputs/apk/debug/app-debug.apk", PackageName: "com.lbzz.servicemanager"},
		{Key: "music", Name: "音乐（洛雪音源播放器）", Root: filepath.Join(s.aiRoot, "music"), APKRel: "app/build/outputs/apk/debug/app-debug.apk", PackageName: "com.lbzz.music"},
		{Key: "component-library", Name: "控制台", Root: androidRoot, APKRel: "gallery/build/outputs/apk/debug/gallery-debug.apk", PackageName: "com.lbzz.componentlibrary"},
		{Key: "browser", Name: "浏览器", Root: androidRoot, APKRel: "browser/build/outputs/apk/debug/browser-debug.apk", PackageName: "com.lbzz.browser"},
	}
}

func (s *Service) registerAPKs(g *gateway.Gateway) {
	g.GET("/api/v1/apks", "已登记 Android 项目的安装包清单", func(w http.ResponseWriter, r *http.Request) {
		items := make([]map[string]any, 0)
		for _, p := range s.androidProjects() {
			full := filepath.Join(p.Root, filepath.FromSlash(p.APKRel))
			st, err := os.Stat(full)
			if err != nil || st.IsDir() {
				continue
			}
			items = append(items, map[string]any{
				"key": p.Key, "name": p.Name, "packageName": p.PackageName,
				"path": p.APKRel, "size": st.Size(), "mtime": st.ModTime().Unix(),
			})
		}
		gateway.OK(w, map[string]any{"items": items})
	})
	g.GET("/api/v1/apk", "下载指定项目的安装包", func(w http.ResponseWriter, r *http.Request) {
		key := strings.TrimSpace(r.URL.Query().Get("project"))
		projects := s.androidProjects()
		var chosen *androidProject
		keys := make([]string, 0, len(projects))
		for i := range projects {
			keys = append(keys, projects[i].Key)
			if projects[i].Key == key {
				chosen = &projects[i]
			}
		}
		if key == "" || chosen == nil {
			gateway.WriteJSON(w, http.StatusBadRequest, map[string]any{
				"ok": false, "error": "unknown-project",
				"message": "project 必须是已登记的 Android 项目名。可选：" + strings.Join(keys, ", "),
			})
			return
		}
		full := filepath.Join(chosen.Root, filepath.FromSlash(chosen.APKRel))
		f, err := os.Open(full)
		if err != nil {
			gateway.WriteJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": "not-found", "message": "安装包不存在：" + chosen.APKRel})
			return
		}
		defer f.Close()
		info, err := f.Stat()
		if err != nil || info.IsDir() {
			gateway.WriteJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": "not-found", "message": "安装包不存在：" + chosen.APKRel})
			return
		}
		w.Header().Set("Content-Type", "application/vnd.android.package-archive")
		w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s-debug.apk"`, chosen.PackageName))
		http.ServeContent(w, r, info.Name(), info.ModTime(), f)
	})
}
