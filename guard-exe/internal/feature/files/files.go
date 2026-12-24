package files

import (
	"archive/zip"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"mime"
	"net/http"
	"net/url"
	"os"
	"path"
	"path/filepath"
	"runtime"
	"sort"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
)

const (
	maxEntries      = 600
	maxTextBytes    = 400000
	maxZipEntries   = 2000
	maxUploadBytes  = 128 * 1024 * 1024
	maxCompressSize = 512 * 1024 * 1024
	maxCompressCnt  = 20000
	defaultLanding  = "~/Project"
)

var textSuffixes = map[string]bool{
	".md": true, ".markdown": true, ".txt": true, ".text": true, ".json": true, ".jsonl": true,
	".yaml": true, ".yml": true, ".toml": true, ".ini": true, ".cfg": true, ".conf": true, ".env": true,
	".log": true, ".csv": true, ".tsv": true, ".py": true, ".js": true, ".mjs": true, ".ts": true,
	".jsx": true, ".tsx": true, ".html": true, ".htm": true, ".css": true, ".scss": true, ".xml": true,
	".sh": true, ".bash": true, ".zsh": true, ".gradle": true, ".kts": true, ".kt": true, ".java": true,
	".sql": true, ".go": true, ".rs": true, ".rb": true, ".php": true, ".c": true, ".h": true,
	".cpp": true, ".hpp": true, ".cs": true, ".swift": true, ".vue": true, ".svelte": true, ".properties": true,
}
var htmlSuffixes = map[string]bool{".html": true, ".htm": true}

type Service struct {
	aiRoot string
}

func DefaultAIRoot() string {
	for _, k := range []string{"FANGCUN_AI_ROOT", "GUARD_AI_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Project")
}

func New() *Service { return &Service{aiRoot: DefaultAIRoot()} }

func (s *Service) tmpDir() string {
	for _, k := range []string{"GUARD_TMP_DIR", "FANGCUN_TMP_DIR"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	return filepath.Join(s.aiRoot, ".tmp")
}

func (s *Service) memoryRoot() string {
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Project", "agent", "knowledge")
}

func (s *Service) Register(g *gateway.Gateway) {
	s.RegisterLite(g)
	g.POST("/api/v1/browser/download", "服务端代下：守护替手机把 URL 抓到临时区", s.handleBrowserDownload)
}

// RegisterLite 只注册文件本身 11 个接口（Windows 精简版不提供浏览器代下）。
func (s *Service) RegisterLite(g *gateway.Gateway) {
	g.GET("/api/v1/files", "浏览本机文件：列出一个目录", s.handleList)
	g.GET("/api/v1/files/content", "读取文件内容", s.handleContent)
	g.GET("/api/v1/files/raw", "流式回传文件原始字节", s.handleRaw)
	g.GET("/api/v1/files/preview", "文件位图预览", s.handlePreview)
	g.GET("/api/v1/files/zip-list", "预览 zip 内部条目列表", s.handleZipList)
	g.GET("/api/v1/files/zip-entry", "读取 zip 内指定条目的文本正文", s.handleZipEntry)
	g.POST("/api/v1/files/upload", "接收手机分享来的文件，存到临时区", s.handleUpload)
	g.POST("/api/v1/files/rename", "同目录内重命名文件或目录", s.handleRename)
	g.POST("/api/v1/files/delete", "删除文件或目录（移到废纸篓）", s.handleDelete)
	g.POST("/api/v1/files/write", "保存编辑后的文本文件（整篇覆盖）", s.handleWrite)
	g.POST("/api/v1/files/compress", "压缩文件或目录为 zip", s.handleCompress)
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

func fail(w http.ResponseWriter, status int, code, msg string, extra map[string]any) {
	body := map[string]any{"ok": false, "error": code, "message": msg}
	for k, v := range extra {
		body[k] = v
	}
	gateway.WriteJSON(w, status, body)
}

func statusFor(code string) int {
	switch code {
	case "path-not-found", "entry-not-found":
		return http.StatusNotFound
	case "permission-denied", "full-disk-access-denied":
		return http.StatusForbidden
	case "name-taken", "already-in-trash":
		return http.StatusConflict
	case "too-large":
		return http.StatusRequestEntityTooLarge
	case "save-failed":
		return http.StatusBadGateway
	default:
		return http.StatusBadRequest
	}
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

func mtimeText(t time.Time) string { return t.Local().Format("2006-01-02 15:04") }

func (s *Service) quickRoots() []map[string]any {
	home, _ := os.UserHomeDir()
	roots := []struct{ name, p string }{
		{"AI", s.aiRoot}, {"下载", userFolder("downloads", home, "Downloads")},
		{"文稿", userFolder("documents", home, "Documents")}, {"桌面", userFolder("desktop", home, "Desktop")},
	}
	out := make([]map[string]any, 0, len(roots))
	for _, r := range roots {
		p := expand(r.p)
		out = append(out, map[string]any{"name": r.name, "path": p, "insideHome": strings.HasPrefix(p, home)})
	}
	return out
}

const drivesPath = "::drives"

func (s *Service) handleList(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	rawPath := q.Get("path")
	if runtime.GOOS == "windows" && rawPath == drivesPath {
		s.handleDriveList(w)
		return
	}
	target := expand(rawPath)
	showHidden := q.Get("hidden") == "1" || q.Get("hidden") == "true" || q.Get("hidden") == "yes"
	limit := maxEntries
	if v := q.Get("limit"); v != "" {
		if n, err := parseInt(v); err == nil && n > 0 && n < maxEntries {
			limit = n
		}
	}
	info, err := os.Stat(target)
	if err != nil {
		if os.IsNotExist(err) {
			fail(w, 404, "path-not-found", "这个位置不存在或已被删除", map[string]any{"path": target})
		} else {
			fail(w, 400, "read-failed", "读取目录失败："+err.Error(), map[string]any{"path": target})
		}
		return
	}
	if !info.IsDir() {
		fail(w, 400, "not-a-directory", "这是一个文件，不是目录", map[string]any{"path": target})
		return
	}
	entries, err := os.ReadDir(target)
	if err != nil {
		fail(w, 403, "permission-denied", "没有权限读取这个目录", map[string]any{"path": target})
		return
	}
	items := make([]map[string]any, 0, len(entries))
	hiddenCount, denied := 0, 0
	for _, e := range entries {
		name := e.Name()
		hidden := strings.HasPrefix(name, ".")
		if hidden {
			hiddenCount++
			if !showHidden {
				continue
			}
		}
		info, err := os.Stat(filepath.Join(target, name))
		if err != nil {
			denied++
			continue
		}
		isDir := info.IsDir()
		var size any
		if !isDir {
			size = info.Size()
		}
		suffix := ""
		if !isDir {
			suffix = strings.ToLower(filepath.Ext(name))
		}
		link := false
		if li, err := os.Lstat(filepath.Join(target, name)); err == nil {
			link = li.Mode()&os.ModeSymlink != 0
		}
		sizeStr := ""
		if !isDir {
			sizeStr = sizeText(info.Size())
		}
		items = append(items, map[string]any{
			"name": name, "path": filepath.Join(target, name), "dir": isDir, "size": size,
			"sizeText": sizeStr, "mtime": mtimeText(info.ModTime()), "hidden": hidden,
			"link": link, "suffix": suffix,
		})
		if len(items) >= limit {
			break
		}
	}
	sort.SliceStable(items, func(i, j int) bool {
		di, _ := items[i]["dir"].(bool)
		dj, _ := items[j]["dir"].(bool)
		if di != dj {
			return di
		}
		return strings.ToLower(items[i]["name"].(string)) < strings.ToLower(items[j]["name"].(string))
	})
	parent := filepath.Dir(target)
	var parentVal any = parent
	if parent == target {
		parentVal = nil
	}
	home, _ := os.UserHomeDir()
	volumeName, volumePath := volumeForPath(target)
	gateway.OK(w, map[string]any{
		"path": target, "parent": parentVal, "home": home, "roots": s.quickRoots(),
		"volumeName": volumeName, "volumePath": volumePath,
		"entries": items, "count": len(items), "hiddenCount": hiddenCount,
		"hiddenShown": showHidden, "truncated": len(items) >= limit, "denied": denied,
	})
}

func (s *Service) handleDriveList(w http.ResponseWriter) {
	roots := listDriveRoots()
	items := make([]map[string]any, 0, len(roots))
	for _, root := range roots {
		letter := strings.ToUpper(strings.TrimSuffix(root, `:\`))[:1]
		items = append(items, map[string]any{
			"name": letter + "盘", "path": root, "dir": true, "size": nil,
			"sizeText": "", "mtime": "", "hidden": false, "link": false, "suffix": "",
		})
	}
	home, _ := os.UserHomeDir()
	gateway.OK(w, map[string]any{
		"path": drivesPath, "parent": nil, "home": home, "roots": s.quickRoots(),
		"entries": items, "count": len(items), "hiddenCount": 0,
		"hiddenShown": false, "truncated": false, "denied": 0,
	})
}

func parseInt(v string) (int, error) {
	var n int
	_, err := fmt.Sscanf(strings.TrimSpace(v), "%d", &n)
	return n, err
}

func looksTextual(head []byte) bool {
	if len(head) == 0 {
		return true
	}
	for _, b := range head {
		if b == 0 {
			return false
		}
	}
	return true
}

func (s *Service) handleContent(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	target := expand(q.Get("path"))
	limit := maxTextBytes
	if n, err := parseInt(q.Get("limit")); err == nil && n > 0 && n < maxTextBytes {
		limit = n
	}
	info, err := os.Stat(target)
	if err != nil {
		if os.IsNotExist(err) {
			fail(w, 404, "path-not-found", "这个文件不存在或已被删除", map[string]any{"path": target})
		} else {
			fail(w, 400, "read-failed", "读取失败："+err.Error(), map[string]any{"path": target})
		}
		return
	}
	if info.IsDir() {
		fail(w, 400, "not-a-file", "这是一个目录", map[string]any{"path": target})
		return
	}
	size := info.Size()
	name := filepath.Base(target)
	suffix := strings.ToLower(filepath.Ext(name))
	sizeStr := sizeText(size)
	if isSpreadsheetSuffix(suffix) {
		res, terr := readSpreadsheet(target, name, suffix, size, q.Get("sheet"))
		if terr != nil {
			fail(w, terr.status, terr.code, terr.message, terr.extra)
			return
		}
		gateway.OK(w, map[string]any{
			"path": target, "name": name, "kind": "table", "size": size, "sizeText": sizeStr,
			"sheet": res.Sheet, "sheets": res.Sheets, "header": res.Header, "rows": res.Rows,
			"totalRows": res.TotalRows, "totalCols": res.TotalCols,
			"droppedRows": res.DroppedRows, "droppedCols": res.DroppedCols, "truncated": res.Truncated,
		})
		return
	}
	if suffix == ".doc" {
		gateway.OK(w, map[string]any{
			"path": target, "name": name, "kind": "doc", "size": size, "sizeText": sizeStr,
			"text": nil, "message": "旧版 .doc 是老二进制格式，暂不支持预览；请在 Word 里另存为 .docx",
		})
		return
	}
	if suffix == ".pdf" {
		if size > 32*1024*1024 {
			gateway.OK(w, map[string]any{"path": target, "name": name, "kind": "pdf", "size": size, "sizeText": sizeStr, "data": nil, "message": "PDF 超过 32 MB，暂不支持预览"})
			return
		}
		raw, err := os.ReadFile(target)
		if err != nil {
			fail(w, 400, "read-failed", "读取失败："+err.Error(), map[string]any{"path": target})
			return
		}
		gateway.OK(w, map[string]any{"path": target, "name": name, "kind": "pdf", "size": size, "sizeText": sizeStr, "data": rawBase64(raw)})
		return
	}
	kind := "unknown"
	if htmlSuffixes[suffix] {
		kind = "html"
	} else if textSuffixes[suffix] {
		kind = "text"
	}
	f, err := os.Open(target)
	if err != nil {
		fail(w, 403, "permission-denied", "没有权限读取这个文件", map[string]any{"path": target})
		return
	}
	defer f.Close()
	head := make([]byte, 65536)
	n, _ := f.Read(head)
	head = head[:n]
	if kind == "unknown" {
		if looksTextual(head) {
			kind = "text"
		} else {
			kind = "binary"
		}
	}
	if kind != "text" && kind != "html" {
		gateway.OK(w, map[string]any{
			"path": target, "name": name, "kind": kind, "size": size, "sizeText": sizeStr,
			"text": nil, "message": "这个文件不是文本，暂不显示内容",
		})
		return
	}
	if _, err := f.Seek(0, io.SeekStart); err != nil {
		fail(w, 400, "read-failed", "读取失败："+err.Error(), map[string]any{"path": target})
		return
	}
	chunk, err := io.ReadAll(io.LimitReader(f, int64(limit)))
	if err != nil {
		fail(w, 400, "read-failed", "读取失败："+err.Error(), map[string]any{"path": target})
		return
	}
	text := string(chunk)
	gateway.OK(w, map[string]any{
		"path": target, "name": name, "kind": kind, "markdown": suffix == ".md" || suffix == ".markdown",
		"size": size, "sizeText": sizeStr, "text": text, "truncated": size > int64(len(chunk)),
		"shownBytes": len(chunk), "limit": limit,
	})
}

func rawBase64(b []byte) string {
	const enc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
	var sb strings.Builder
	for i := 0; i < len(b); i += 3 {
		var n uint32
		rem := len(b) - i
		n = uint32(b[i]) << 16
		if rem > 1 {
			n |= uint32(b[i+1]) << 8
		}
		if rem > 2 {
			n |= uint32(b[i+2])
		}
		sb.WriteByte(enc[(n>>18)&63])
		sb.WriteByte(enc[(n>>12)&63])
		if rem > 1 {
			sb.WriteByte(enc[(n>>6)&63])
		} else {
			sb.WriteByte('=')
		}
		if rem > 2 {
			sb.WriteByte(enc[n&63])
		} else {
			sb.WriteByte('=')
		}
	}
	return sb.String()
}

func contentTypeFor(name string) string {
	if ct := mime.TypeByExtension(strings.ToLower(filepath.Ext(name))); ct != "" {
		return ct
	}
	return "application/octet-stream"
}

func (s *Service) handleRaw(w http.ResponseWriter, r *http.Request) {
	target := expand(r.URL.Query().Get("path"))
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		fail(w, 404, "not-a-file", "这个位置不是可读的文件", map[string]any{"path": target})
		return
	}
	f, err := os.Open(target)
	if err != nil {
		fail(w, 403, "permission-denied", "没有权限读取这个文件", map[string]any{"path": target})
		return
	}
	defer f.Close()
	w.Header().Set("Content-Type", contentTypeFor(info.Name()))
	w.Header().Set("Content-Length", fmt.Sprintf("%d", info.Size()))
	w.Header().Set("Content-Disposition", "attachment; filename*=UTF-8''"+url.PathEscape(info.Name()))
	w.WriteHeader(200)
	_, _ = io.Copy(w, f)
}

func (s *Service) handlePreview(w http.ResponseWriter, r *http.Request) {
	target := expand(r.URL.Query().Get("path"))
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		fail(w, 404, "path-not-found", "这个文件不存在或已被删除", map[string]any{"path": target})
		return
	}
	f, err := os.Open(target)
	if err != nil {
		fail(w, 403, "permission-denied", "没有权限读取", map[string]any{"path": target})
		return
	}
	defer f.Close()
	w.Header().Set("Content-Type", contentTypeFor(info.Name()))
	_, _ = io.Copy(w, f)
}

func zipEntryText(name string, raw []byte) (map[string]any, bool) {
	suffix := strings.ToLower(filepath.Ext(name))
	kind := "unknown"
	if htmlSuffixes[suffix] {
		kind = "html"
	} else if textSuffixes[suffix] {
		kind = "text"
	}
	if kind == "unknown" {
		if looksTextual(raw) {
			kind = "text"
		} else {
			kind = "binary"
		}
	}
	return map[string]any{"kind": kind, "markdown": suffix == ".md" || suffix == ".markdown"}, kind == "text" || kind == "html"
}

func (s *Service) handleZipList(w http.ResponseWriter, r *http.Request) {
	target := expand(r.URL.Query().Get("path"))
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		fail(w, 404, "path-not-found", "这个 zip 不存在或不是文件", map[string]any{"path": target})
		return
	}
	zr, err := zip.OpenReader(target)
	if err != nil {
		fail(w, 400, "not-a-zip", "这个文件不是有效的 zip", map[string]any{"path": target})
		return
	}
	defer zr.Close()
	total := len(zr.File)
	items := make([]map[string]any, 0, min(total, maxZipEntries))
	for i, f := range zr.File {
		if i >= maxZipEntries {
			break
		}
		items = append(items, map[string]any{"name": f.Name, "dir": f.FileInfo().IsDir(), "size": f.UncompressedSize64, "sizeText": sizeText(int64(f.UncompressedSize64))})
	}
	gateway.OK(w, map[string]any{"path": target, "name": filepath.Base(target), "entries": items, "count": total, "truncated": total > maxZipEntries})
}

func (s *Service) handleZipEntry(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	target := expand(q.Get("path"))
	name := strings.TrimSpace(q.Get("entry"))
	if name == "" {
		fail(w, 400, "bad-request", "条目名不能为空", nil)
		return
	}
	limit := maxTextBytes
	if n, err := parseInt(q.Get("limit")); err == nil && n > 0 && n < maxTextBytes {
		limit = n
	}
	zr, err := zip.OpenReader(target)
	if err != nil {
		fail(w, 400, "not-a-zip", "这个文件不是有效的 zip", map[string]any{"path": target})
		return
	}
	defer zr.Close()
	var hit *zip.File
	for _, f := range zr.File {
		if f.Name == name {
			hit = f
			break
		}
	}
	if hit == nil {
		fail(w, 404, "entry-not-found", "这个 zip 里没有该条目", map[string]any{"path": target, "entry": name})
		return
	}
	if hit.FileInfo().IsDir() {
		fail(w, 400, "not-a-file", "这是 zip 里的目录条目", map[string]any{"path": target, "entry": name})
		return
	}
	rc, err := hit.Open()
	if err != nil {
		fail(w, 400, "read-failed", "读取条目失败："+err.Error(), map[string]any{"path": target, "entry": name})
		return
	}
	defer rc.Close()
	raw, _ := io.ReadAll(io.LimitReader(rc, int64(limit)))
	meta, textual := zipEntryText(name, raw)
	sizeStr := sizeText(int64(hit.UncompressedSize64))
	body := map[string]any{
		"path": target, "entry": name, "kind": meta["kind"], "size": hit.UncompressedSize64,
		"sizeText": sizeStr, "text": nil, "truncated": int64(hit.UncompressedSize64) > int64(len(raw)),
		"shownBytes": len(raw), "limit": limit,
	}
	if textual {
		body["text"] = string(raw)
		body["markdown"] = meta["markdown"]
	} else {
		body["message"] = "这个文件不是文本，暂不显示内容"
	}
	gateway.OK(w, body)
}

func badName(name string) bool {
	if strings.TrimSpace(name) == "" || name == "." || name == ".." {
		return true
	}
	return strings.ContainsAny(name, "/\\") || name == string(os.PathSeparator)
}

func (s *Service) memoryBlocked(target, action string) map[string]any {
	root := filepath.Clean(s.memoryRoot())
	t := filepath.Clean(target)
	if t == root || strings.HasPrefix(t, root+string(os.PathSeparator)) {
		return map[string]any{"ok": false, "error": "memory-readonly",
			"message": "记忆文件不能从文件编辑器" + action + "：请走 memory.write（新增/追加）或 memory.retire（退役）", "path": t}
	}
	return nil
}

func (s *Service) handleUpload(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(r.URL.Query().Get("name"))
	if badName(name) || strings.HasPrefix(name, ".") {
		fail(w, 400, "bad-name", "文件名不能为空，也不能带路径或以点开头", nil)
		return
	}
	if r.ContentLength > maxUploadBytes {
		fail(w, 413, "too-large", "文件超过 128 MB 上限，不接收", nil)
		return
	}
	dir := s.tmpDir()
	if err := os.MkdirAll(dir, 0o755); err != nil {
		fail(w, 502, "save-failed", "文件落盘失败："+err.Error(), nil)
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
		fail(w, 502, "save-failed", "文件落盘失败："+err.Error(), nil)
		return
	}
	written, err := io.Copy(f, io.LimitReader(r.Body, maxUploadBytes+1))
	cerr := f.Close()
	if err != nil || cerr != nil || written > maxUploadBytes {
		_ = os.Remove(tmp)
		fail(w, 502, "save-failed", "文件落盘失败", nil)
		return
	}
	if err := os.Rename(tmp, target); err != nil {
		_ = os.Remove(tmp)
		fail(w, 502, "save-failed", "文件落盘失败："+err.Error(), nil)
		return
	}
	info, _ := os.Stat(target)
	gateway.OK(w, map[string]any{
		"path": target, "name": filepath.Base(target), "size": info.Size(),
		"sizeText": sizeText(info.Size()), "mtimeText": mtimeText(info.ModTime()),
	})
}

func decodeBody(r *http.Request) (map[string]any, error) {
	body := map[string]any{}
	dec := json.NewDecoder(io.LimitReader(r.Body, 4<<20))
	if err := dec.Decode(&body); err != nil {
		return nil, err
	}
	return body, nil
}

func writeResult(w http.ResponseWriter, payload map[string]any) {
	status := 200
	if ok, _ := payload["ok"].(bool); !ok {
		code, _ := payload["error"].(string)
		status = statusFor(code)
	}
	gateway.WriteJSON(w, status, payload)
}

func (s *Service) handleRename(w http.ResponseWriter, r *http.Request) {
	body, err := decodeBody(r)
	if err != nil {
		fail(w, 400, "bad-request", "请求体要是一段 JSON，且带上 path", nil)
		return
	}
	target := expand(fmt.Sprint(body["path"]))
	name := strings.TrimSpace(fmt.Sprint(body["name"]))
	if _, err := os.Stat(target); err != nil {
		writeResult(w, map[string]any{"ok": false, "error": "path-not-found", "message": "这个位置不存在或已被删除", "path": target})
		return
	}
	if blocked := s.memoryBlocked(target, "改名"); blocked != nil {
		writeResult(w, blocked)
		return
	}
	if badName(name) {
		writeResult(w, map[string]any{"ok": false, "error": "bad-name", "message": "新名字不能为空，也不能带路径", "path": target})
		return
	}
	dest := filepath.Join(filepath.Dir(target), name)
	if _, err := os.Stat(dest); err == nil {
		writeResult(w, map[string]any{"ok": false, "error": "name-taken", "message": "这个目录里已经有同名项", "path": dest})
		return
	}
	if err := os.Rename(target, dest); err != nil {
		writeResult(w, map[string]any{"ok": false, "error": "rename-failed", "message": "重命名失败：" + err.Error(), "path": target})
		return
	}
	gateway.OK(w, map[string]any{"path": dest, "name": name})
}

func trashDir() string {
	home, _ := os.UserHomeDir()
	if runtime.GOOS == "windows" {
		return filepath.Join(home, ".guard-trash")
	}
	return filepath.Join(home, ".Trash")
}

func (s *Service) handleDelete(w http.ResponseWriter, r *http.Request) {
	body, err := decodeBody(r)
	if err != nil {
		fail(w, 400, "bad-request", "请求体要是一段 JSON，且带上 path", nil)
		return
	}
	target := expand(fmt.Sprint(body["path"]))
	if _, err := os.Stat(target); err != nil {
		writeResult(w, map[string]any{"ok": false, "error": "path-not-found", "message": "这个位置不存在或已被删除", "path": target})
		return
	}
	if blocked := s.memoryBlocked(target, "删除"); blocked != nil {
		writeResult(w, blocked)
		return
	}
	trash := trashDir()
	if strings.HasPrefix(filepath.Clean(target), trash+string(os.PathSeparator)) {
		writeResult(w, map[string]any{"ok": false, "error": "already-in-trash", "message": "这个文件已经在废纸篓里了", "path": target})
		return
	}
	_ = os.MkdirAll(trash, 0o755)
	dest := filepath.Join(trash, filepath.Base(target))
	if _, err := os.Stat(dest); err == nil {
		ext := filepath.Ext(target)
		dest = filepath.Join(trash, fmt.Sprintf("%s-%s%s", strings.TrimSuffix(filepath.Base(target), ext), time.Now().Format("150405"), ext))
	}
	if err := os.Rename(target, dest); err != nil {
		// cross-device fallback
		if err := copyTree(target, dest); err != nil {
			writeResult(w, map[string]any{"ok": false, "error": "delete-failed", "message": "删除失败：" + err.Error(), "path": target})
			return
		}
		_ = os.RemoveAll(target)
	}
	gateway.OK(w, map[string]any{"path": dest, "name": filepath.Base(target), "trashed": true})
}

func copyTree(src, dst string) error {
	info, err := os.Stat(src)
	if err != nil {
		return err
	}
	if info.IsDir() {
		if err := os.MkdirAll(dst, info.Mode()); err != nil {
			return err
		}
		entries, err := os.ReadDir(src)
		if err != nil {
			return err
		}
		for _, e := range entries {
			if err := copyTree(filepath.Join(src, e.Name()), filepath.Join(dst, e.Name())); err != nil {
				return err
			}
		}
		return nil
	}
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		out.Close()
		return err
	}
	return out.Close()
}

func (s *Service) handleWrite(w http.ResponseWriter, r *http.Request) {
	body, err := decodeBody(r)
	if err != nil {
		fail(w, 400, "bad-request", "请求体要是一段 JSON，且带上 path", nil)
		return
	}
	content, ok := body["content"].(string)
	if !ok {
		fail(w, 400, "bad-request", "请求体要带 content 字段（整篇新正文，UTF-8 文本）", nil)
		return
	}
	target := expand(fmt.Sprint(body["path"]))
	info, err := os.Stat(target)
	if err != nil || info.IsDir() {
		writeResult(w, map[string]any{"ok": false, "error": "path-not-found", "message": "这个文件不存在或已被删除", "path": target})
		return
	}
	if blocked := s.memoryBlocked(target, "保存"); blocked != nil {
		writeResult(w, blocked)
		return
	}
	suffix := strings.ToLower(filepath.Ext(target))
	if !textSuffixes[suffix] && !htmlSuffixes[suffix] {
		writeResult(w, map[string]any{"ok": false, "error": "not-editable", "message": "这个文件不是可编辑的文本类型", "path": target})
		return
	}
	tmp := filepath.Join(filepath.Dir(target), fmt.Sprintf(".%s.fangcun-tmp-%d", filepath.Base(target), time.Now().UnixNano()))
	if err := os.WriteFile(tmp, []byte(content), info.Mode().Perm()); err != nil {
		writeResult(w, map[string]any{"ok": false, "error": "write-failed", "message": "保存失败：" + err.Error(), "path": target})
		return
	}
	if err := os.Rename(tmp, target); err != nil {
		_ = os.Remove(tmp)
		writeResult(w, map[string]any{"ok": false, "error": "write-failed", "message": "保存失败：" + err.Error(), "path": target})
		return
	}
	st, _ := os.Stat(target)
	gateway.OK(w, map[string]any{"path": target, "name": filepath.Base(target), "size": st.Size(), "sizeText": sizeText(st.Size())})
}

func measureSource(target string) (int64, int, error) {
	info, err := os.Stat(target)
	if err != nil {
		return 0, 0, err
	}
	if !info.IsDir() {
		return info.Size(), 1, nil
	}
	var total int64
	count := 0
	err = filepath.WalkDir(target, func(p string, d os.DirEntry, walkErr error) error {
		if walkErr != nil {
			return nil
		}
		if d.IsDir() {
			return nil
		}
		if d.Type()&os.ModeSymlink != 0 {
			return nil
		}
		if fi, err := d.Info(); err == nil {
			total += fi.Size()
			count++
		}
		return nil
	})
	return total, count, err
}

func (s *Service) handleCompress(w http.ResponseWriter, r *http.Request) {
	body, err := decodeBody(r)
	if err != nil {
		fail(w, 400, "bad-request", "请求体要是一段 JSON，且带上 path", nil)
		return
	}
	target := expand(fmt.Sprint(body["path"]))
	total, count, err := measureSource(target)
	if err != nil {
		if os.IsNotExist(err) {
			writeResult(w, map[string]any{"ok": false, "error": "path-not-found", "message": "这个位置不存在或已被删除", "path": target})
		} else {
			writeResult(w, map[string]any{"ok": false, "error": "read-failed", "message": "读取失败：" + err.Error(), "path": target})
		}
		return
	}
	if count == 0 {
		writeResult(w, map[string]any{"ok": false, "error": "nothing-to-compress", "message": "这个目录里没有可压缩的文件", "path": target})
		return
	}
	if total > maxCompressSize || count > maxCompressCnt {
		writeResult(w, map[string]any{"ok": false, "error": "too-large", "message": "要压缩的内容太多（超过 512 MB 或 2 万个文件），请分目录逐段压缩", "path": target, "sourceSize": total, "sourceEntries": count})
		return
	}
	dest := target + ".zip"
	if _, err := os.Stat(dest); err == nil {
		writeResult(w, map[string]any{"ok": false, "error": "name-taken", "message": "这里已经有同名 zip，先改名或删掉旧的再压", "path": dest})
		return
	}
	tmp := filepath.Join(filepath.Dir(target), fmt.Sprintf(".%s.fangcun-zip-%d.zip", filepath.Base(target), time.Now().UnixNano()))
	zf, err := os.Create(tmp)
	if err != nil {
		writeResult(w, map[string]any{"ok": false, "error": "compress-failed", "message": "压缩失败：" + err.Error(), "path": target})
		return
	}
	zw := zip.NewWriter(zf)
	written := 0
	add := func(p, arc string) error {
		info, err := os.Lstat(p)
		if err != nil {
			return err
		}
		if info.IsDir() {
			_, err := zw.Create(arc + "/")
			return err
		}
		if info.Mode()&os.ModeSymlink != 0 {
			return nil
		}
		hdr, err := zip.FileInfoHeader(info)
		if err != nil {
			return err
		}
		hdr.Name = arc
		hdr.Method = zip.Deflate
		w, err := zw.CreateHeader(hdr)
		if err != nil {
			return err
		}
		in, err := os.Open(p)
		if err != nil {
			return err
		}
		defer in.Close()
		_, err = io.Copy(w, in)
		written++
		return err
	}
	parent := filepath.Dir(target)
	if info, _ := os.Stat(target); info != nil && !info.IsDir() {
		err = add(target, filepath.Base(target))
	} else {
		err = filepath.WalkDir(target, func(p string, d os.DirEntry, walkErr error) error {
			if walkErr != nil {
				return nil
			}
			rel, _ := filepath.Rel(parent, p)
			return add(p, filepath.ToSlash(rel))
		})
	}
	cerr := zw.Close()
	ferr := zf.Close()
	if err == nil {
		err = cerr
	}
	if err == nil {
		err = ferr
	}
	if err != nil {
		_ = os.Remove(tmp)
		writeResult(w, map[string]any{"ok": false, "error": "compress-failed", "message": "压缩失败：" + err.Error(), "path": target})
		return
	}
	if err := os.Rename(tmp, dest); err != nil {
		_ = os.Remove(tmp)
		writeResult(w, map[string]any{"ok": false, "error": "compress-failed", "message": "压缩失败：" + err.Error(), "path": target})
		return
	}
	st, _ := os.Stat(dest)
	gateway.OK(w, map[string]any{
		"path": dest, "name": filepath.Base(dest), "entries": written, "sourceSize": total,
		"sourceSizeText": sizeText(total), "size": st.Size(), "sizeText": sizeText(st.Size()),
	})
}

var _ = errors.New
var _ = path.Base
