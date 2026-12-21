package asr

import (
	"bufio"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
)

const (
	maxPCMBytes = 60 * 16000 * 2
	maxHotwords = 100
	maxChars    = 16
)

const helperScript = `import sys, json
sys.path.insert(0, '.')
from guard.services import dictation
for line in sys.stdin:
    try:
        req = json.loads(line)
        op = req.get('op')
        if op == 'hotwords':
            out = {'ok': True, 'hotwords': dictation.load_hotwords(), 'max': dictation.MAX_HOTWORDS, 'maxChars': dictation.MAX_HOTWORD_CHARS}
        elif op == 'save':
            words = dictation.save_hotwords(req.get('words') or [])
            out = {'ok': True, 'hotwords': words, 'max': dictation.MAX_HOTWORDS, 'maxChars': dictation.MAX_HOTWORD_CHARS}
        elif op == 'warm':
            dictation.warm()
            out = {'ok': True, **dictation.status()}
        elif op == 'status':
            out = {'ok': True, **dictation.status()}
        elif op == 'transcribe':
            with open(req.get('path'), 'rb') as fh:
                pcm = fh.read()
            out = {'ok': True, 'text': dictation.transcribe(pcm)}
        else:
            out = {'ok': False, 'kind': 'failed', 'message': 'unknown op'}
    except Exception as exc:
        out = {'ok': False, 'kind': getattr(exc, 'kind', 'failed'), 'message': getattr(exc, 'message', str(exc))}
    print(json.dumps(out, ensure_ascii=False), flush=True)
`

type Service struct {
	mu     sync.Mutex
	cmd    *exec.Cmd
	stdin  io.WriteCloser
	reader *bufio.Reader
	aiRoot string
}

func aiRoot() string {
	for _, k := range []string{"FANGCUN_AI_ROOT", "GUARD_AI_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Project")
}

func New() *Service { return &Service{aiRoot: aiRoot()} }

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/asr/hotwords", "读语音热词表", s.handleGetHotwords)
	g.POST("/api/v1/asr/hotwords", "整表替换语音热词", s.handleSetHotwords)
	g.POST("/api/v1/asr/warm", "预热听写模型", s.handleWarm)
	g.POST("/api/v1/asr/dictate", "上传一段 PCM 直接转写", s.handleDictate)
	g.POST("/api/v1/voice/stop", "停止播放", s.handleVoiceStop)
}

func (s *Service) pythonBin() string {
	for _, k := range []string{"FANGCUN_ASR_PYTHON_BIN", "GUARD_PYTHON_BIN"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	p := filepath.Join(s.aiRoot, "assets", "runtime", "python", "cpython-3.14.10", "bin", "python3.14")
	if _, err := os.Stat(p); err == nil {
		return p
	}
	return "python3"
}

func (s *Service) startLocked() error {
	if s.cmd != nil && s.cmd.Process != nil {
		return nil
	}
	cmd := exec.Command(s.pythonBin(), "-u", "-c", helperScript)
	cmd.Dir = filepath.Join(s.aiRoot, "Core")
	cmd.Env = os.Environ()
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}
	s.cmd = cmd
	s.stdin = stdin
	s.reader = bufio.NewReaderSize(stdout, 1<<20)
	return nil
}

func (s *Service) resetLocked() {
	if s.stdin != nil {
		_ = s.stdin.Close()
	}
	if s.cmd != nil && s.cmd.Process != nil {
		_ = s.cmd.Process.Kill()
		_ = s.cmd.Wait()
	}
	s.cmd, s.stdin, s.reader = nil, nil, nil
}

func (s *Service) call(req map[string]any) (map[string]any, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	raw, _ := json.Marshal(req)
	var lastErr error
	for attempt := 0; attempt < 2; attempt++ {
		if err := s.startLocked(); err != nil {
			lastErr = err
			continue
		}
		if _, err := s.stdin.Write(append(raw, '\n')); err != nil {
			lastErr = err
			s.resetLocked()
			continue
		}
		type result struct {
			line string
			err  error
		}
		ch := make(chan result, 1)
		go func(r *bufio.Reader) {
			line, err := r.ReadString('\n')
			ch <- result{line, err}
		}(s.reader)
		select {
		case res := <-ch:
			if res.err != nil {
				lastErr = res.err
				s.resetLocked()
				continue
			}
			var out map[string]any
			if err := json.Unmarshal([]byte(res.line), &out); err != nil {
				lastErr = err
				s.resetLocked()
				continue
			}
			return out, nil
		case <-time.After(90 * time.Second):
			lastErr = fmt.Errorf("语音识别超时")
			s.resetLocked()
			return nil, lastErr
		}
	}
	if lastErr == nil {
		lastErr = fmt.Errorf("语音识别服务不可用")
	}
	return nil, lastErr
}

func writeHelperError(w http.ResponseWriter, err error) {
	gateway.Fail(w, http.StatusServiceUnavailable, "asr-unavailable", err.Error())
}

func writeASRResult(w http.ResponseWriter, out map[string]any) {
	if ok, _ := out["ok"].(bool); ok {
		delete(out, "ok")
		gateway.OK(w, out)
		return
	}
	kind, _ := out["kind"].(string)
	msg, _ := out["message"].(string)
	status := http.StatusBadRequest
	if kind == "warming" || kind == "timeout" {
		status = http.StatusServiceUnavailable
	}
	body := map[string]any{"ok": false, "error": kind, "message": msg, "retryable": kind == "warming"}
	gateway.WriteJSON(w, status, body)
}

func (s *Service) handleGetHotwords(w http.ResponseWriter, _ *http.Request) {
	out, err := s.call(map[string]any{"op": "hotwords"})
	if err != nil {
		writeHelperError(w, err)
		return
	}
	writeASRResult(w, out)
}

func (s *Service) handleSetHotwords(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Hotwords []string `json:"hotwords"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil || body.Hotwords == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", `正文要 {"hotwords": ["…", "…"]}`)
		return
	}
	out, err := s.call(map[string]any{"op": "save", "words": body.Hotwords})
	if err != nil {
		writeHelperError(w, err)
		return
	}
	writeASRResult(w, out)
}

func (s *Service) handleWarm(w http.ResponseWriter, _ *http.Request) {
	out, err := s.call(map[string]any{"op": "warm"})
	if err != nil {
		writeHelperError(w, err)
		return
	}
	writeASRResult(w, out)
}

func (s *Service) handleDictate(w http.ResponseWriter, r *http.Request) {
	defer r.Body.Close()
	if r.ContentLength > maxPCMBytes {
		gateway.Fail(w, http.StatusRequestEntityTooLarge, "too-large", "一段最长 60 秒")
		return
	}
	pcm, err := io.ReadAll(io.LimitReader(r.Body, maxPCMBytes+1))
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "读取 PCM 失败")
		return
	}
	if len(pcm) == 0 {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体不能为空（要传 16k 单声道 PCM）")
		return
	}
	if len(pcm) > maxPCMBytes {
		gateway.Fail(w, http.StatusRequestEntityTooLarge, "too-large", "一段最长 60 秒")
		return
	}
	tmpDir := filepath.Join(s.aiRoot, ".tmp")
	_ = os.MkdirAll(tmpDir, 0o755)
	f, err := os.CreateTemp(tmpDir, "dictate-*.pcm")
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "asr-failed", "临时文件创建失败")
		return
	}
	name := f.Name()
	_, _ = f.Write(pcm)
	_ = f.Close()
	defer os.Remove(name)
	out, err := s.call(map[string]any{"op": "transcribe", "path": name})
	if err != nil {
		writeHelperError(w, err)
		return
	}
	writeASRResult(w, out)
}

func (s *Service) handleVoiceStop(w http.ResponseWriter, _ *http.Request) {
	cmd := exec.Command("pkill", "-x", "afplay")
	err := cmd.Run()
	if err == nil {
		gateway.OK(w, map[string]any{"result": "已终止本机播放进程"})
		return
	}
	gateway.OK(w, map[string]any{"result": "当前没有在播放"})
}
