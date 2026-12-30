package logs

import (
	"bufio"
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"

	"github.com/fsnotify/fsnotify"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Service struct {
	aiRoot    string
	logsDir   string
	tunnelLog string
}

func New(paths kernel.Paths) *Service {
	aiRoot := kernel.AIRoot()
	apiLogs := strings.TrimSpace(os.Getenv("GUARD_API_LOGS_DIR"))
	if apiLogs == "" {
		apiLogs = filepath.Join(aiRoot, "assets", "state", "api-logs")
	}
	tunnelLog := filepath.Join(paths.LogsDir, "tunnel.log")
	if v := strings.TrimSpace(os.Getenv("GUARD_TUNNEL_LOG_PATH")); v != "" {
		tunnelLog = v
	}
	return &Service{aiRoot: aiRoot, logsDir: apiLogs, tunnelLog: tunnelLog}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/logs", "分页读取服务日志", s.handleLogs)
	g.GET("/api/v1/logs/detail", "按需取单条接口日志的完整请求输入/输出", s.handleDetail)
	g.GET("/api/v1/logs/stream", "SSE 实时日志流", s.handleStream)
}

var healthLineRe = regexp.MustCompile(`(?i)\bGET\s+\S*health`)
var ansiRe = regexp.MustCompile(`\x1b\[[0-9;]*m`)

func (s *Service) sourcePath(port int) string {
	if port == 10585 {
		return s.tunnelLog
	}
	return filepath.Join(s.logsDir, fmt.Sprintf("%d.log", port))
}

func (s *Service) logPortOK(port int) bool {
	if port <= 0 || port > 65535 {
		return false
	}
	switch port {
	case 8888, 10585, 4096, 8897, 18893:
		return true
	}
	if _, err := os.Stat(s.sourcePath(port)); err == nil {
		return true
	}
	return false
}

type entry struct {
	offset int64
	line   string
}

func readEntries(path string, maxBytes int64) []entry {
	info, err := os.Stat(path)
	if err != nil || info.Size() == 0 {
		return nil
	}
	size := info.Size()
	start := int64(0)
	if maxBytes > 0 && size > maxBytes {
		start = size - maxBytes
	}
	f, err := os.Open(path)
	if err != nil {
		return nil
	}
	defer f.Close()
	if start > 0 {
		if _, err := f.Seek(start, io.SeekStart); err != nil {
			return nil
		}
	}
	data, err := io.ReadAll(f)
	if err != nil || len(data) == 0 {
		return nil
	}
	if start > 0 {
		nl := bytes.IndexByte(data, '\n')
		if nl < 0 {
			return nil
		}
		start += int64(nl) + 1
		data = data[nl+1:]
	}
	var out []entry
	pos := start
	for _, raw := range bytes.Split(data, []byte("\n")) {
		if len(raw) > 0 {
			out = append(out, entry{offset: pos, line: string(raw)})
		}
		pos += int64(len(raw)) + 1
	}
	return out
}

type apiRecord struct {
	T      string `json:"t"`
	Port   int    `json:"port"`
	M      string `json:"m"`
	P      string `json:"p"`
	In     any    `json:"in"`
	Status any    `json:"status"`
	Out    any    `json:"out"`
	Via    string `json:"via"`
	D      string `json:"d"`
	Src    string `json:"src"`
}

func parseRecord(line string) *apiRecord {
	s := strings.TrimSpace(line)
	if !strings.HasPrefix(s, "{") {
		return nil
	}
	var r apiRecord
	if json.Unmarshal([]byte(s), &r) != nil || r.M == "" || r.P == "" {
		return nil
	}
	return &r
}

func (s *Service) pairs(port int) (display []string, details []any) {
	entries := readEntries(s.sourcePath(port), 4*1024*1024)
	display = make([]string, 0, len(entries))
	details = make([]any, 0, len(entries))
	for _, e := range entries {
		line := e.line
		if port == 10585 {
			line = ansiRe.ReplaceAllString(line, "")
		}
		if rec := parseRecord(line); rec != nil {
			dis := rec.D
			if dis == "" {
				dis = fmt.Sprintf("%s :%d %s %s", rec.T, rec.Port, rec.M, rec.P)
			}
			if healthLineRe.MatchString(dis) {
				continue
			}
			display = append(display, dis)
			details = append(details, map[string]any{
				"m": rec.M, "path": rec.P, "status": rec.Status, "t": rec.T,
				"n": e.offset, "via": rec.Via,
			})
		} else {
			if healthLineRe.MatchString(line) {
				continue
			}
			display = append(display, line)
			details = append(details, nil)
		}
	}
	return
}

func (s *Service) handleLogs(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	port, _ := strconv.Atoi(q.Get("port"))
	limit := 20
	if n, err := strconv.Atoi(q.Get("limit")); err == nil {
		if n < 1 {
			n = 1
		}
		if n > 100 {
			n = 100
		}
		limit = n
	}
	lines := []string{}
	details := []any{}
	total := 0
	before := 0
	start := 0
	if s.logPortOK(port) {
		d, det := s.pairs(port)
		total = len(d)
		before = total
		if v, err := strconv.Atoi(q.Get("before")); err == nil {
			before = v
		}
		if before < 0 {
			before = 0
		}
		if before > total {
			before = total
		}
		start = before - limit
		if start < 0 {
			start = 0
		}
		lines = d[start:before]
		details = det[start:before]
	}
	var nextBefore any
	if start > 0 {
		nextBefore = start
	}
	var portVal any
	if port > 0 {
		portVal = port
	}
	gateway.OK(w, map[string]any{
		"port": portVal, "lines": lines, "details": details, "total": total,
		"before": before, "nextBefore": nextBefore, "hasEarlier": start > 0,
	})
}

func (s *Service) handleDetail(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	port, _ := strconv.Atoi(q.Get("port"))
	n, _ := strconv.ParseInt(q.Get("n"), 10, 64)
	var detail any
	if s.logPortOK(port) && n >= 0 && port != 10585 {
		if f, err := os.Open(s.sourcePath(port)); err == nil {
			defer f.Close()
			if _, err := f.Seek(n, io.SeekStart); err == nil {
				line, _ := bufio.NewReader(f).ReadString('\n')
				if rec := parseRecord(strings.TrimRight(line, "\r\n")); rec != nil {
					detail = map[string]any{
						"m": rec.M, "path": rec.P, "in": rec.In, "status": rec.Status,
						"out": rec.Out, "t": rec.T, "via": rec.Via,
					}
				}
			}
		}
	}
	ok := detail != nil
	gateway.WriteJSON(w, 200, map[string]any{"ok": ok, "detail": detail})
}

func (s *Service) handleStream(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	port, _ := strconv.Atoi(q.Get("port"))
	if !s.logPortOK(port) {
		gateway.Fail(w, 400, "bad-request", "port 必须是服务清单内的端口（或守护控制端口）")
		return
	}
	tail, _ := strconv.Atoi(q.Get("tail"))
	if tail < 0 {
		tail = 0
	}
	if tail > 100 {
		tail = 100
	}
	flusher, ok := w.(http.Flusher)
	if !ok {
		gateway.Fail(w, 500, "stream-unsupported", "streaming unsupported")
		return
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "close")
	w.WriteHeader(200)
	emit := func(v any) {
		raw, _ := json.Marshal(v)
		_, _ = fmt.Fprintf(w, "data: %s\n\n", raw)
		flusher.Flush()
	}
	path := s.sourcePath(port)
	if tail > 0 {
		d, det := s.pairs(port)
		start := len(d) - tail
		if start < 0 {
			start = 0
		}
		for i := start; i < len(d); i++ {
			emit(map[string]any{"line": d[i], "detail": det[i]})
		}
	}
	_, _ = io.WriteString(w, ": connected\n\n")
	flusher.Flush()
	var offset int64
	if info, err := os.Stat(path); err == nil {
		offset = info.Size()
	}
	readMore := func() {
		info, err := os.Stat(path)
		if err != nil {
			return
		}
		size := info.Size()
		if size < offset {
			offset = 0
		}
		if size == offset {
			return
		}
		f, err := os.Open(path)
		if err != nil {
			return
		}
		if _, err := f.Seek(offset, io.SeekStart); err != nil {
			f.Close()
			return
		}
		chunk, _ := io.ReadAll(f)
		f.Close()
		if len(chunk) == 0 {
			return
		}
		lastNL := bytes.LastIndexByte(chunk, '\n')
		if lastNL < 0 {
			return
		}
		complete := chunk[:lastNL+1]
		offset += int64(len(complete))
		for _, raw := range bytes.Split(complete, []byte("\n")) {
			if len(raw) == 0 {
				continue
			}
			line := string(raw)
			if port == 10585 {
				line = ansiRe.ReplaceAllString(line, "")
			}
			if rec := parseRecord(line); rec != nil {
				dis := rec.D
				if dis == "" {
					dis = fmt.Sprintf("%s :%d %s %s", rec.T, rec.Port, rec.M, rec.P)
				}
				if healthLineRe.MatchString(dis) {
					continue
				}
				emit(map[string]any{"line": dis, "detail": map[string]any{
					"m": rec.M, "path": rec.P, "status": rec.Status, "t": rec.T,
					"n": offset, "via": rec.Via,
				}})
			} else {
				if healthLineRe.MatchString(line) {
					continue
				}
				emit(map[string]any{"line": line, "detail": nil})
			}
		}
	}

	watcher, err := fsnotify.NewWatcher()
	var watchEvents <-chan fsnotify.Event
	var watchErrors <-chan error
	if err == nil {
		if addErr := watcher.Add(filepath.Dir(path)); addErr == nil {
			defer watcher.Close()
			watchEvents = watcher.Events
			watchErrors = watcher.Errors
		} else {
			_ = watcher.Close()
		}
	}
	heartbeat := time.NewTicker(15 * time.Second)
	defer heartbeat.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case ev, ok := <-watchEvents:
			if !ok {
				watchEvents = nil
				continue
			}
			if ev.Op&(fsnotify.Write|fsnotify.Create|fsnotify.Rename) != 0 && filepath.Clean(ev.Name) == filepath.Clean(path) {
				readMore()
			}
		case _, ok := <-watchErrors:
			if !ok {
				watchErrors = nil
			}
		case <-heartbeat.C:
			_, _ = io.WriteString(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}
