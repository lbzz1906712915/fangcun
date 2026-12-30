// Package attachments 保留对话内核对聊天附件的最小文件 I/O：上传、原字节、预览与文本读取。
package attachments

import (
	"fmt"
	"io"
	"mime"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const (
	maxUploadBytes = 128 * 1024 * 1024
	maxTextBytes   = 400000
	defaultLanding = "~/Project"
)

type Service struct {
	aiRoot string
}

func DefaultAIRoot() string { return kernel.AIRoot() }

func New() *Service { return &Service{aiRoot: DefaultAIRoot()} }

func (s *Service) Register(g *gateway.Gateway) {
	g.HandleFallback(http.MethodPost, "/api/v1/files/upload", "接收聊天附件，存到临时区", s.handleUpload)
	g.HandleFallback(http.MethodGet, "/api/v1/files/raw", "流式回传附件原始字节", s.handleRaw)
	g.HandleFallback(http.MethodGet, "/api/v1/files/preview", "附件位图预览", s.handlePreview)
	g.HandleFallback(http.MethodGet, "/api/v1/files/content", "读取聊天附件文本内容", s.handleContent)
}

func (s *Service) tmpDir() string {
	for _, k := range []string{"GUARD_TMP_DIR", "FANGCUN_TMP_DIR"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return filepath.Join(s.aiRoot, ".tmp")
}

func expand(raw string) string {
	t := strings.TrimSpace(raw)
	if t == "" {
		t = defaultLanding
	}
	if t == "~" || strings.HasPrefix(t, "~/") {
		home, _ := os.UserHomeDir()
		t = filepath.Join(home, strings.TrimPrefix(t, "~"))
	}
	if abs, err := filepath.Abs(t); err == nil {
		return abs
	}
	return filepath.Clean(t)
}

func sizeText(n int64) string {
	if n < 1024 {
		return fmt.Sprintf("%d B", n)
	}
	units := []string{"KB", "MB", "GB", "TB"}
	v := float64(n)
	for _, u := range units {
		v /= 1024
		if v < 1024 {
			if v < 10 {
				return fmt.Sprintf("%.1f %s", v, u)
			}
			return fmt.Sprintf("%.0f %s", v, u)
		}
	}
	return fmt.Sprintf("%.0f PB", v)
}

func contentTypeFor(name string) string {
	if ct := mime.TypeByExtension(strings.ToLower(filepath.Ext(name))); ct != "" {
		return ct
	}
	return "application/octet-stream"
}

func fail(w http.ResponseWriter, status int, code, msg string) {
	gateway.WriteJSON(w, status, map[string]any{"ok": false, "error": code, "message": msg})
}

func badName(name string) bool {
	if strings.TrimSpace(name) == "" || name == "." || name == ".." {
		return true
	}
	return strings.ContainsAny(name, "/\\") || name == string(os.PathSeparator)
}

func looksTextual(raw []byte) bool {
	if len(raw) == 0 {
		return true
	}
	n := len(raw)
	if n > 512 {
		n = 512
	}
	for _, b := range raw[:n] {
		if b == 0 {
			return false
		}
	}
	return true
}

func (s *Service) handleUpload(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(r.URL.Query().Get("name"))
	if badName(name) || strings.HasPrefix(name, ".") {
		fail(w, 400, "bad-name", "文件名不能为空，也不能带路径或以点开头")
		return
	}
	if r.ContentLength > maxUploadBytes {
		fail(w, 413, "too-large", "文件超过 128 MB 上限，不接收")
		return
	}
	dir := s.tmpDir()
	if err := os.MkdirAll(dir, 0o755); err != nil {
		fail(w, 502, "save-failed", "文件落盘失败："+err.Error())
		return
	}
	target := filepath.Join(dir, name)
	if _, err := os.Stat(target); err == nil {
		ext := filepath.Ext(name)
		stem := strings.TrimSuffix(name, ext)
		target = filepath.Join(dir, fmt.Sprintf("%s-%s%s", stem, time.Now().Format("150405"), ext))
	}
	tmp := filepath.Join(dir, fmt.Sprintf(".%s.fangcun-tmp-%d", filepath.Base(target), time.Now().UnixNano()))
	f, err := os.Create(tmp)
	if err != nil {
		fail(w, 502, "save-failed", "文件落盘失败："+err.Error())
		return
	}
	written, err := io.Copy(f, io.LimitReader(r.Body, maxUploadBytes+1))
	cerr := f.Close()
	if err != nil || cerr != nil || written > maxUploadBytes {
		_ = os.Remove(tmp)
		fail(w, 502, "save-failed", "文件落盘失败")
		return
	}
	if err := os.Rename(tmp, target); err != nil {
		_ = os.Remove(tmp)
		fail(w, 502, "save-failed", "文件落盘失败："+err.Error())
		return
	}
	info, _ := os.Stat(target)
	gateway.OK(w, map[string]any{
		"path": target, "name": filepath.Base(target), "size": info.Size(),
		"sizeText": sizeText(info.Size()), "mtimeText": info.ModTime().Local().Format("2006-01-02 15:04"),
	})
}

func (s *Service) handleRaw(w http.ResponseWriter, r *http.Request) {
	target := expand(r.URL.Query().Get("path"))
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		fail(w, 404, "not-a-file", "这个位置不是可读的文件")
		return
	}
	f, err := os.Open(target)
	if err != nil {
		fail(w, 403, "permission-denied", "没有权限读取这个文件")
		return
	}
	defer f.Close()
	w.Header().Set("Content-Type", contentTypeFor(info.Name()))
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+url.PathEscape(info.Name()))
	http.ServeContent(w, r, info.Name(), info.ModTime(), f)
}

func (s *Service) handlePreview(w http.ResponseWriter, r *http.Request) {
	target := expand(r.URL.Query().Get("path"))
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		fail(w, 404, "path-not-found", "这个文件不存在或已被删除")
		return
	}
	f, err := os.Open(target)
	if err != nil {
		fail(w, 403, "permission-denied", "没有权限读取")
		return
	}
	defer f.Close()
	w.Header().Set("Content-Type", contentTypeFor(info.Name()))
	_, _ = io.Copy(w, f)
}

func (s *Service) handleContent(w http.ResponseWriter, r *http.Request) {
	target := expand(r.URL.Query().Get("path"))
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		fail(w, 404, "path-not-found", "这个文件不存在或已被删除")
		return
	}
	if info.Size() > maxTextBytes {
		fail(w, 413, "too-large", "文件太大，不在聊天内核里展开")
		return
	}
	raw, err := os.ReadFile(target)
	if err != nil {
		fail(w, 403, "permission-denied", "没有权限读取这个文件")
		return
	}
	name := filepath.Base(target)
	body := map[string]any{
		"path": target, "name": name, "size": info.Size(), "sizeText": sizeText(info.Size()),
	}
	if looksTextual(raw) {
		body["kind"] = "text"
		body["text"] = string(raw)
	} else {
		body["kind"] = "binary"
		body["text"] = nil
		body["url"] = "/api/v1/files/raw?path=" + url.QueryEscape(target)
	}
	gateway.OK(w, body)
}
