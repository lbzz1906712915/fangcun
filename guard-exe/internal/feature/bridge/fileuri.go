package bridge

import (
	"net/url"
	"strings"
)

// normalizePromptFiles 把 App 传来的 files[].uri 归一成合法的 file URL。
// App 用 "file://" 直接拼电脑侧路径：Mac 的 /Users/… 拼出来是标准 file:///Users/…，
// Windows 的 C:\… 拼出来是 file://C:\…，在 URL 里会把 C 当成主机名，引擎打不开附件。
func normalizePromptFiles(v any) any {
	list, ok := v.([]any)
	if !ok {
		return v
	}
	for _, item := range list {
		m, ok := item.(map[string]any)
		if !ok {
			continue
		}
		if raw, ok := m["uri"].(string); ok {
			m["uri"] = normalizeFileURI(raw)
		}
	}
	return list
}

func isASCIILetter(b byte) bool {
	return (b >= 'a' && b <= 'z') || (b >= 'A' && b <= 'Z')
}

// normalizeFileURI 只改 file:// 地址，其余（data:/media: 等）原样返回。
func normalizeFileURI(raw string) string {
	t := strings.TrimSpace(raw)
	if len(t) < 7 || !strings.EqualFold(t[:7], "file://") {
		return raw
	}
	rest := t[7:]
	suffix := ""
	if i := strings.IndexAny(rest, "?#"); i >= 0 {
		suffix = rest[i:]
		rest = rest[:i]
	}
	decoded := rest
	if unescaped, err := url.PathUnescape(rest); err == nil {
		decoded = unescaped
	}
	// Windows 路径的反斜杠在 URL 里不是分隔符，统一成正斜杠后再编码。
	decoded = strings.ReplaceAll(decoded, `\`, "/")
	if strings.HasPrefix(decoded, "//") {
		tail := strings.TrimPrefix(decoded, "//")
		host, p, ok := strings.Cut(tail, "/")
		if !ok {
			host, p = tail, ""
		}
		u := url.URL{Scheme: "file", Host: host, Path: "/" + p}
		return u.String() + suffix
	}
	drive := strings.TrimPrefix(decoded, "/")
	if len(drive) >= 2 && isASCIILetter(drive[0]) && drive[1] == ':' &&
		(len(drive) == 2 || drive[2] == '/') {
		u := url.URL{Scheme: "file", Path: "/" + drive}
		return u.String() + suffix
	}
	if !strings.HasPrefix(decoded, "/") {
		decoded = "/" + decoded
	}
	u := url.URL{Scheme: "file", Path: decoded}
	return u.String() + suffix
}

// fileURIToPath 把 file:// 地址还原成服务端本机路径（解码并去掉 Windows 盘符前多余的前导 /）。
func fileURIToPath(raw string) string {
	t := strings.TrimSpace(raw)
	if len(t) < 7 || !strings.EqualFold(t[:7], "file://") {
		if decoded, err := url.PathUnescape(t); err == nil {
			return decoded
		}
		return t
	}
	u, err := url.Parse(normalizeFileURI(t))
	if err != nil {
		return t
	}
	p := u.Path
	if len(p) >= 3 && p[0] == '/' && isASCIILetter(p[1]) && p[2] == ':' {
		p = p[1:]
	}
	if u.Host != "" && strings.EqualFold(u.Host, "localhost") {
		// file://localhost/... 等同本机路径
	} else if u.Host != "" {
		p = "//" + u.Host + p
	}
	return p
}
