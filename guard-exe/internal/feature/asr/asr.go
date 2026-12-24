package asr

import (
	"bufio"
	"context"
	_ "embed"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/platform"
)

//go:embed worker.py
var workerScript string

const (
	maxPCMBytes     = 60 * 16000 * 2
	maxHotwords     = 100
	maxHotwordChars = 16
	modelName       = "mlx-community/Qwen3-ASR-1.7B-8bit"
	asrPackage      = "mlx-audio==0.6.9"
	warmTimeout     = 10 * time.Minute
	requestTimeout  = 20 * time.Second
	readyWait       = 15 * time.Second
)

type Service struct {
	mu       sync.Mutex
	callMu   sync.Mutex
	aiRoot   string
	cmd      *exec.Cmd
	stdin    io.WriteCloser
	reader   *bufio.Reader
	ready    bool
	starting bool
	lastErr  string
	readyCh  chan struct{}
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

func (s *Service) stateDir() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_STATE_DIR")); v != "" {
		return v
	}
	return filepath.Join(s.aiRoot, "assets", "state")
}

func (s *Service) tmpDir() string { return filepath.Join(s.aiRoot, ".tmp") }
func (s *Service) hotwordsPath() string {
	if v := strings.TrimSpace(os.Getenv("GUARD_HOTWORDS_FILE")); v != "" {
		return v
	}
	return filepath.Join(s.stateDir(), "hotwords.json")
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/asr/hotwords", "读语音热词表", s.handleGetHotwords)
	g.POST("/api/v1/asr/hotwords", "整表替换语音热词", s.handleSetHotwords)
	g.POST("/api/v1/asr/warm", "预热听写模型", s.handleWarm)
	g.POST("/api/v1/asr/dictate", "上传一段 PCM 直接转写", s.handleDictate)
	g.POST("/api/v1/voice/stop", "停止播放", s.handleVoiceStop)
}

func (s *Service) uvBin() string {
	for _, k := range []string{"FANGCUN_UV_BIN", "GUARD_UV_BIN"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	p := filepath.Join(s.aiRoot, "assets", "runtime", "uv", "0.13.9", "uv")
	if bin, ok := envs.ResolveBin("uv"); ok {
		return bin
	}
	if st, err := os.Stat(p); err == nil && !st.IsDir() {
		return p
	}
	return "uv"
}

func (s *Service) childEnv() []string {
	env := append([]string(nil), os.Environ()...)
	path := os.Getenv("PATH")
	for _, id := range []string{"uv", "python", "node"} {
		if bin, ok := envs.ResolveBin(id); ok {
			path = filepath.Dir(bin) + string(os.PathListSeparator) + path
		}
	}
	if _, ok := envs.ResolveBin("uv"); !ok {
		path = filepath.Join(s.aiRoot, "assets", "runtime", "uv", "0.13.9") + string(os.PathListSeparator) + path
	}
	if _, ok := envs.ResolveBin("python"); !ok {
		path = filepath.Join(s.aiRoot, "assets", "runtime", "python", "cpython-3.14.10", "bin") + string(os.PathListSeparator) + path
	}
	if _, ok := envs.ResolveBin("node"); !ok {
		path = filepath.Join(s.aiRoot, "assets", "runtime", "node", "v26.13.1", "bin") + string(os.PathListSeparator) + path
	}
	env = append(env, "PATH="+path)
	if strings.TrimSpace(os.Getenv("HF_ENDPOINT")) == "" {
		env = append(env, "HF_ENDPOINT=https://hf-mirror.com")
	}
	return env
}

func (s *Service) cleaned(items []string) []string {
	out := []string{}
	seen := map[string]bool{}
	for _, item := range items {
		w := strings.TrimSpace(item)
		r := []rune(w)
		if len(r) > maxHotwordChars {
			w = strings.TrimSpace(string(r[:maxHotwordChars]))
		}
		key := strings.ToLower(w)
		if w == "" || seen[key] {
			continue
		}
		seen[key] = true
		out = append(out, w)
		if len(out) >= maxHotwords {
			break
		}
	}
	return out
}

func (s *Service) loadHotwords() []string {
	raw, err := os.ReadFile(s.hotwordsPath())
	if err != nil {
		return []string{}
	}
	var items []string
	if json.Unmarshal(raw, &items) != nil {
		return []string{}
	}
	return s.cleaned(items)
}

func (s *Service) saveHotwords(items []string) ([]string, error) {
	words := s.cleaned(items)
	p := s.hotwordsPath()
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		return nil, err
	}
	raw, _ := json.MarshalIndent(words, "", " ")
	raw = append(raw, '\n')
	tmp := filepath.Join(filepath.Dir(p), ".hotwords.json.tmp")
	if err := os.WriteFile(tmp, raw, 0o644); err != nil {
		return nil, err
	}
	if err := os.Rename(tmp, p); err != nil {
		return nil, err
	}
	go s.prewarmHotwords(words)
	return words, nil
}

func (s *Service) aliveLocked() bool {
	if s.ready && (s.cmd == nil || s.cmd.ProcessState != nil) {
		s.ready = false
	}
	return s.ready
}

func (s *Service) status() map[string]any {
	s.mu.Lock()
	defer s.mu.Unlock()
	return map[string]any{"ready": s.aliveLocked(), "starting": s.starting, "error": s.lastErr}
}

func (s *Service) killLocked() {
	if s.stdin != nil {
		_ = s.stdin.Close()
	}
	if s.cmd != nil && s.cmd.Process != nil {
		_ = s.cmd.Process.Kill()
		_ = s.cmd.Wait()
	}
	s.cmd, s.stdin, s.reader = nil, nil, nil
	s.ready = false
}

func (s *Service) readJSONLocked(timeout time.Duration) (map[string]any, error) {
	type result struct {
		line string
		err  error
	}
	ch := make(chan result, 1)
	reader := s.reader
	go func() {
		for {
			line, err := reader.ReadString('\n')
			if err != nil {
				ch <- result{"", err}
				return
			}
			line = strings.TrimSpace(line)
			if strings.HasPrefix(line, "{") {
				ch <- result{line, nil}
				return
			}
		}
	}()
	select {
	case r := <-ch:
		if r.err != nil {
			return nil, r.err
		}
		var out map[string]any
		if err := json.Unmarshal([]byte(r.line), &out); err != nil {
			return nil, err
		}
		return out, nil
	case <-time.After(timeout):
		return nil, errors.New("语音转写超时")
	}
}

func (s *Service) spawnLocked() error {
	work := s.tmpDir()
	if err := os.MkdirAll(work, 0o755); err != nil {
		return err
	}
	runner := filepath.Join(work, "dictation_runner.py")
	if err := os.WriteFile(runner, []byte(workerScript), 0o644); err != nil {
		return err
	}
	logPath := filepath.Join(s.stateDir(), "dictation-worker.log")
	_ = os.MkdirAll(filepath.Dir(logPath), 0o755)
	logFile, _ := os.OpenFile(logPath, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o644)
	python := os.Getenv("GUARD_ASR_PYTHON")
	if python == "" {
		python = "3.12"
	}
	cmd := exec.Command(s.uvBin(), "run", "--no-project", "--quiet",
		"--with", asrPackage, "--python", python, runner, modelName)
	platform.HideConsole(cmd)
	cmd.Dir = work
	cmd.Env = s.childEnv()
	if logFile != nil {
		cmd.Stderr = logFile
	}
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
	s.cmd, s.stdin, s.reader = cmd, stdin, bufio.NewReaderSize(stdout, 1<<20)
	payload, err := s.readJSONLocked(warmTimeout)
	if err != nil {
		s.killLocked()
		return fmt.Errorf("语音转写进程启动失败: %w", err)
	}
	if ok, _ := payload["ready"].(bool); !ok {
		s.killLocked()
		return errors.New(fmt.Sprint(payload["error"]))
	}
	s.ready = true
	return nil
}

func (s *Service) ensureReady() {
	s.mu.Lock()
	if s.aliveLocked() || s.starting {
		s.mu.Unlock()
		return
	}
	s.starting = true
	s.lastErr = ""
	if s.readyCh == nil {
		s.readyCh = make(chan struct{})
	}
	s.mu.Unlock()
	go func() {
		s.mu.Lock()
		err := s.spawnLocked()
		if err != nil {
			s.lastErr = err.Error()
			s.killLocked()
		} else {
			s.ready = true
		}
		s.starting = false
		close(s.readyCh)
		s.readyCh = nil
		s.mu.Unlock()
	}()
}

func (s *Service) warm() { s.ensureReady() }

func (s *Service) awaitReady(timeout time.Duration) error {
	deadline := time.Now().Add(timeout)
	for time.Now().Before(deadline) {
		s.mu.Lock()
		ready := s.aliveLocked()
		errMsg := s.lastErr
		ch := s.readyCh
		s.mu.Unlock()
		if ready {
			return nil
		}
		if errMsg != "" {
			return errors.New(errMsg)
		}
		if ch != nil {
			select {
			case <-ch:
			case <-time.After(200 * time.Millisecond):
			}
		} else {
			time.Sleep(200 * time.Millisecond)
		}
	}
	return errors.New("model not ready")
}

func (s *Service) prewarmHotwords(words []string) {
	s.callMu.Lock()
	defer s.callMu.Unlock()
	s.mu.Lock()
	proc := s.cmd
	reader := s.reader
	stdin := s.stdin
	s.mu.Unlock()
	if proc == nil || stdin == nil || reader == nil {
		return
	}
	raw, _ := json.Marshal(map[string]any{"prewarm": words})
	_, _ = stdin.Write(append(raw, '\n'))
	_, _ = s.readJSONRaw(reader, 30*time.Second)
}

func (s *Service) readJSONRaw(reader *bufio.Reader, timeout time.Duration) (map[string]any, error) {
	type result struct {
		line string
		err  error
	}
	ch := make(chan result, 1)
	go func() {
		for {
			line, err := reader.ReadString('\n')
			if err != nil {
				ch <- result{"", err}
				return
			}
			line = strings.TrimSpace(line)
			if strings.HasPrefix(line, "{") {
				ch <- result{line, nil}
				return
			}
		}
	}()
	select {
	case r := <-ch:
		if r.err != nil {
			return nil, r.err
		}
		var out map[string]any
		_ = json.Unmarshal([]byte(r.line), &out)
		return out, nil
	case <-time.After(timeout):
		return nil, errors.New("timeout")
	}
}

func (s *Service) transcribe(pcm []byte) (string, error) {
	if len(pcm) == 0 {
		return "", errors.New("没有录到声音")
	}
	if len(pcm) > maxPCMBytes {
		return "", errors.New("一段最长 60 秒")
	}
	s.mu.Lock()
	ready := s.aliveLocked()
	s.mu.Unlock()
	if !ready {
		s.warm()
		if err := s.awaitReady(readyWait); err != nil {
			return "", errors.New("warming: 电脑还在准备语音模型，几秒后再按一次")
		}
	}
	hotwords := s.loadHotwords()
	work, err := os.MkdirTemp(s.tmpDir(), "dictate-")
	if err != nil {
		_ = os.MkdirAll(s.tmpDir(), 0o755)
		work, err = os.MkdirTemp(s.tmpDir(), "dictate-")
		if err != nil {
			return "", err
		}
	}
	defer os.RemoveAll(work)
	wav := filepath.Join(work, "mic.wav")
	if err := writeWAV(wav, pcm); err != nil {
		return "", err
	}
	s.callMu.Lock()
	defer s.callMu.Unlock()
	s.mu.Lock()
	stdin := s.stdin
	reader := s.reader
	s.mu.Unlock()
	if stdin == nil || reader == nil {
		return "", errors.New("warming")
	}
	// prewarm hotwords by rebuilding processor happens in worker; send words
	req := map[string]any{"wav": wav}
	if len(hotwords) > 0 {
		req["hotwords"] = hotwords
	}
	raw, _ := json.Marshal(req)
	if _, err := stdin.Write(append(raw, '\n')); err != nil {
		s.mu.Lock()
		s.killLocked()
		s.mu.Unlock()
		s.warm()
		return "", errors.New("语音转写进程退出了，正在重新准备")
	}
	out, err := s.readJSONRaw(reader, requestTimeout)
	if err != nil {
		s.mu.Lock()
		s.killLocked()
		s.mu.Unlock()
		s.warm()
		return "", err
	}
	if ok, _ := out["ok"].(bool); !ok {
		msg := fmt.Sprint(out["error"])
		if msg == "" || msg == "<nil>" {
			msg = "语音转写失败"
		}
		return "", errors.New(msg)
	}
	return strings.TrimSpace(fmt.Sprint(out["text"])), nil
}

func writeWAV(path string, pcm []byte) error {
	hdr := make([]byte, 44)
	copy(hdr[0:], "RIFF")
	size := uint32(36 + len(pcm))
	hdr[4], hdr[5], hdr[6], hdr[7] = byte(size), byte(size>>8), byte(size>>16), byte(size>>24)
	copy(hdr[8:], "WAVEfmt ")
	hdr[16], hdr[17], hdr[18], hdr[19] = 16, 0, 0, 0
	hdr[20], hdr[21] = 1, 0 // PCM
	hdr[22], hdr[23] = 1, 0 // mono
	rate := uint32(16000)
	hdr[24], hdr[25], hdr[26], hdr[27] = byte(rate), byte(rate>>8), byte(rate>>16), byte(rate>>24)
	byteRate := rate * 2
	hdr[28], hdr[29], hdr[30], hdr[31] = byte(byteRate), byte(byteRate>>8), byte(byteRate>>16), byte(byteRate>>24)
	hdr[32], hdr[33] = 2, 0
	hdr[34], hdr[35] = 16, 0
	copy(hdr[36:], "data")
	hdr[40], hdr[41], hdr[42], hdr[43] = byte(len(pcm)), byte(len(pcm)>>8), byte(len(pcm)>>16), byte(len(pcm)>>24)
	f, err := os.Create(path)
	if err != nil {
		return err
	}
	defer f.Close()
	if _, err := f.Write(hdr); err != nil {
		return err
	}
	_, err = f.Write(pcm)
	return err
}

func (s *Service) handleGetHotwords(w http.ResponseWriter, _ *http.Request) {
	words := s.loadHotwords()
	gateway.OK(w, map[string]any{"hotwords": words, "max": maxHotwords, "maxChars": maxHotwordChars})
}

func (s *Service) handleSetHotwords(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Hotwords []string `json:"hotwords"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil || body.Hotwords == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", `正文要 {"hotwords": ["…", "…"]}`)
		return
	}
	words, err := s.saveHotwords(body.Hotwords)
	if err != nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "asr-unavailable", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"hotwords": words, "max": maxHotwords, "maxChars": maxHotwordChars})
}

func (s *Service) handleWarm(w http.ResponseWriter, _ *http.Request) {
	s.warm()
	st := s.status()
	delete(st, "error")
	gateway.OK(w, st)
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
	text, err := s.transcribe(pcm)
	if err != nil {
		status := http.StatusBadRequest
		msg := err.Error()
		code := "failed"
		if strings.Contains(msg, "warming") || strings.Contains(msg, "准备") {
			status, code = http.StatusServiceUnavailable, "warming"
		}
		if strings.Contains(msg, "超时") {
			status, code = http.StatusServiceUnavailable, "timeout"
		}
		gateway.WriteJSON(w, status, map[string]any{"ok": false, "error": code, "message": msg, "retryable": code == "warming"})
		return
	}
	gateway.OK(w, map[string]any{"text": text})
}

func (s *Service) handleVoiceStop(w http.ResponseWriter, _ *http.Request) {
	err := exec.Command("pkill", "-x", "afplay").Run()
	if err == nil {
		gateway.OK(w, map[string]any{"result": "已终止本机播放进程"})
		return
	}
	gateway.OK(w, map[string]any{"result": "当前没有在播放"})
}

var _ = context.Background
