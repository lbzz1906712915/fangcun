package files

import (
	"fmt"
	"io"
	"mime"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"fangcun-guard/internal/feature/browser"
	"fangcun-guard/internal/gateway"
)

var mimeExt = map[string]string{
	"text/html": ".html", "text/plain": ".txt", "text/css": ".css", "application/pdf": ".pdf",
	"application/zip": ".zip", "application/json": ".json", "application/octet-stream": ".bin",
	"image/jpeg": ".jpg", "image/png": ".png", "image/gif": ".gif", "image/webp": ".webp",
	"image/svg+xml": ".svg", "video/mp4": ".mp4", "audio/mpeg": ".mp3",
	"application/vnd.android.package-archive": ".apk",
}

var badNameRe = regexp.MustCompile(`[\x00-\x1f/\\:*?"<>|]+`)

func checkPublicHost(host string) error {
	ips, err := net.LookupIP(host)
	if err != nil || len(ips) == 0 {
		return fmt.Errorf("解析不了域名 %s", host)
	}
	for _, ip := range ips {
		if !ip.IsGlobalUnicast() || ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() || ip.IsMulticast() || ip.IsUnspecified() {
			return fmt.Errorf("地址 %s 不是公网地址，已拒绝（防止借守护访问本机/内网）", ip.String())
		}
	}
	return nil
}

func checkDownloadURL(raw string) (*url.URL, error) {
	u, err := url.Parse(raw)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") {
		return nil, fmt.Errorf("只支持 http/https 下载")
	}
	if u.Hostname() == "" {
		return nil, fmt.Errorf("URL 缺少主机名")
	}
	port := u.Port()
	if port == "" {
		if u.Scheme == "https" {
			port = "443"
		} else {
			port = "80"
		}
	}
	if port != "80" && port != "443" {
		return nil, fmt.Errorf("只允许 80/443 端口")
	}
	if err := checkPublicHost(u.Hostname()); err != nil {
		return nil, err
	}
	return u, nil
}

func filenameFor(u *url.URL, h http.Header) string {
	name := ""
	disp := h.Get("Content-Disposition")
	if m := regexp.MustCompile(`(?i)filename\*\s*=\s*([^;]+)`).FindStringSubmatch(disp); len(m) > 1 {
		raw := strings.Trim(strings.TrimSpace(m[1]), `"`)
		if _, v, ok := strings.Cut(raw, "''"); ok {
			if dec, err := url.QueryUnescape(v); err == nil {
				name = dec
			}
		} else {
			name = raw
		}
	}
	if name == "" {
		if m := regexp.MustCompile(`(?i)filename\s*=\s*"?([^";]+)"?`).FindStringSubmatch(disp); len(m) > 1 {
			name = m[1]
		}
	}
	if name == "" {
		name = filepath.Base(u.Path)
		if name == "." || name == "/" {
			name = ""
		}
	}
	name = strings.Trim(badNameRe.ReplaceAllString(name, "_"), " .")
	if name == "" || name == "." || name == ".." {
		name = "download-" + time.Now().Format("20060102-150405")
	}
	if !strings.Contains(name, ".") {
		ct := strings.ToLower(strings.TrimSpace(strings.Split(h.Get("Content-Type"), ";")[0]))
		if ext, ok := mimeExt[ct]; ok {
			name += ext
		}
	}
	if len([]rune(name)) > 120 {
		name = string([]rune(name)[:120])
	}
	return name
}

func (s *Service) handleBrowserDownload(w http.ResponseWriter, r *http.Request) {
	body, err := decodeBody(r)
	if err != nil {
		fail(w, 400, "bad-request", "请求体要是一段 JSON：{\"url\": \"https://…\"}", nil)
		return
	}
	raw, _ := body["url"].(string)
	raw = strings.TrimSpace(raw)
	if raw == "" {
		fail(w, 400, "bad-request", "url 必填", nil)
		return
	}
	if len(raw) > 4000 {
		fail(w, 400, "bad-request", "url 超过 4000 字符", nil)
		return
	}
	client := &http.Client{
		Timeout: 60 * time.Second,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}
	deadline := time.Now().Add(60 * time.Second)
	current := raw
	var resp *http.Response
	for hop := 0; hop <= 3; hop++ {
		u, err := checkDownloadURL(current)
		if err != nil {
			fail(w, 400, "download-bad-url", err.Error(), nil)
			return
		}
		req, _ := http.NewRequest("GET", u.String(), nil)
		req.Header.Set("User-Agent", "Mozilla/5.0 (Linux; Android 14) GuardBrowser/1.0")
		req.Header.Set("Accept", "*/*")
		resp, err = client.Do(req)
		if err != nil {
			fail(w, 502, "download-unreachable", "下载失败: "+err.Error(), nil)
			return
		}
		if resp.StatusCode >= 300 && resp.StatusCode < 400 && resp.StatusCode != 304 {
			loc := resp.Header.Get("Location")
			resp.Body.Close()
			if loc == "" {
				fail(w, 502, "download-redirect", "重定向缺少 Location", nil)
				return
			}
			next, err := url.Parse(loc)
			if err != nil {
				fail(w, 502, "download-redirect", "重定向地址不合法", nil)
				return
			}
			current = u.ResolveReference(next).String()
			continue
		}
		break
	}
	if resp == nil {
		fail(w, 502, "download-redirect", "重定向次数过多", nil)
		return
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		fail(w, 502, "download-http-error", fmt.Sprintf("上游返回 HTTP %d", resp.StatusCode), nil)
		return
	}
	if resp.ContentLength > maxUploadBytes {
		fail(w, 413, "download-too-large", "文件超过 128 MB 上限", nil)
		return
	}
	curURL, _ := url.Parse(current)
	name := filenameFor(curURL, resp.Header)
	dir := s.tmpDir()
	if err := os.MkdirAll(dir, 0o755); err != nil {
		fail(w, 502, "download-failed", "无法创建临时目录: "+err.Error(), nil)
		return
	}
	ext := filepath.Ext(name)
	stem := strings.TrimSuffix(name, ext)
	target := filepath.Join(dir, name)
	if _, err := os.Stat(target); err == nil {
		stamp := time.Now().Format("20060102-150405")
		for i := 0; i < 100; i++ {
			cand := filepath.Join(dir, stem+"-"+stamp+ext)
			if i > 0 {
				cand = filepath.Join(dir, fmt.Sprintf("%s-%s-%d%s", stem, stamp, i, ext))
			}
			if _, err := os.Stat(cand); err != nil {
				target = cand
				break
			}
		}
	}
	tmp := target + ".part"
	f, err := os.Create(tmp)
	if err != nil {
		fail(w, 502, "download-failed", "落盘失败: "+err.Error(), nil)
		return
	}
	var written int64
	buf := make([]byte, 256*1024)
	for {
		if time.Now().After(deadline) {
			f.Close()
			os.Remove(tmp)
			fail(w, 504, "download-timeout", "下载超过 60 秒，已中断", nil)
			return
		}
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			written += int64(n)
			if written > maxUploadBytes {
				f.Close()
				os.Remove(tmp)
				fail(w, 413, "download-too-large", "文件超过 128 MB 上限", nil)
				return
			}
			if _, werr := f.Write(buf[:n]); werr != nil {
				f.Close()
				os.Remove(tmp)
				fail(w, 502, "download-failed", "落盘失败: "+werr.Error(), nil)
				return
			}
		}
		if rerr == io.EOF {
			break
		}
		if rerr != nil {
			f.Close()
			os.Remove(tmp)
			fail(w, 502, "download-failed", "下载中断: "+rerr.Error(), nil)
			return
		}
	}
	if err := f.Close(); err != nil {
		os.Remove(tmp)
		fail(w, 502, "download-failed", "落盘失败: "+err.Error(), nil)
		return
	}
	if err := os.Rename(tmp, target); err != nil {
		os.Remove(tmp)
		fail(w, 502, "download-failed", "落盘失败: "+err.Error(), nil)
		return
	}
	withExt := mime.TypeByExtension(filepath.Ext(target))
	_ = withExt
	browser.RecordDownload(raw, target, written)
	gateway.OK(w, map[string]any{
		"name": filepath.Base(target), "path": target, "bytes": written, "expiresDays": 1,
	})
}
