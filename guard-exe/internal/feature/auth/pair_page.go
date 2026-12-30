package auth

import (
	"context"
	"encoding/base64"
	"fmt"
	"html"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"
	_ "time/tzdata"

	qrcode "github.com/skip2/go-qrcode"
)

const pairPageStyle = `
*{box-sizing:border-box}body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#111418;color:#f2f4f8;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif}
.card{width:min(92vw,430px);padding:30px 28px 26px;border-radius:20px;background:#1b2028;border:1px solid #2c3440;text-align:center;box-shadow:0 18px 50px rgba(0,0,0,.35)}
h1{margin:0 0 6px;font-size:21px;font-weight:650}p{margin:0;color:#9aa6b6;font-size:13px;line-height:1.7}
.code{margin:18px 0 6px;font-size:34px;font-weight:700;letter-spacing:6px;font-family:ui-monospace,SFMono-Regular,Menlo,monospace;color:#fff}
.qr{margin:16px auto 10px;display:block;width:256px;height:256px;background:#fff;border-radius:14px;padding:10px}
button,.btn{display:inline-block;margin-top:16px;padding:11px 22px;border:0;border-radius:999px;background:#4f8cff;color:#fff;font-size:15px;font-weight:600;text-decoration:none;cursor:pointer}
.hint{margin-top:16px;font-size:12px;color:#7f8a99}
.err{color:#ff8d8d}.row{display:flex;gap:10px;justify-content:center;margin-top:14px}
`

func pairPage(title, body string) string {
	return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>" +
		html.EscapeString(title) + "</title><style>" + pairPageStyle + "</style></head><body><div class=\"card\">" + body + "</div></body></html>"
}

func (s *Service) writePairError(w http.ResponseWriter, status int, msg string) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.WriteHeader(status)
	_, _ = fmt.Fprint(w, pairPage("配对失败", "<h1>配对失败</h1><p class=\"err\">"+html.EscapeString(msg)+"</p>"))
}

func (s *Service) pickPairBase() string {
	routes := []map[string]any{}
	if s.selfRoutes != nil {
		routes = s.selfRoutes()
	}
	var lan, frp string
	for _, r := range routes {
		base, _ := r["baseUrl"].(string)
		base = strings.TrimRight(strings.TrimSpace(base), "/")
		if !strings.HasPrefix(base, "http://") && !strings.HasPrefix(base, "https://") {
			continue
		}
		transport, _ := r["transport"].(string)
		healthy := true
		if v, ok := r["healthy"].(bool); ok {
			healthy = v
		}
		if !healthy {
			continue
		}
		switch transport {
		case "frp":
			if frp == "" {
				frp = base
			}
		case "lan":
			if lan == "" {
				lan = base
			}
		}
	}
	// 手机可能在蜂窝网下扫码，公网入口优先；没有公网入口再退局域网。
	// 进程"running"不代表入口真通：生成二维码前各探一次 /health，死了的入口不放进码里。
	ordered := make([]string, 0, 2)
	if frp != "" {
		ordered = append(ordered, frp)
	}
	if lan != "" && lan != frp {
		ordered = append(ordered, lan)
	}
	for _, base := range ordered {
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		ok := false
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, base+"/health", nil)
		if err == nil {
			if resp, err := s.client.Do(req); err == nil {
				ok = resp.StatusCode == http.StatusOK
				_ = resp.Body.Close()
			}
		}
		cancel()
		if ok {
			return base
		}
	}
	if len(ordered) > 0 {
		return ordered[0]
	}
	return ""
}

func (s *Service) handlePairPage(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	code := NormalizeCode(r.URL.Query().Get("code"))
	if code != "" {
		for _, c := range code {
			if !strings.ContainsRune(pairCodeAlphabet, c) {
				s.writePairError(w, http.StatusBadRequest, "配对码格式不对")
				return
			}
		}
		scheme := "http"
		if r.TLS != nil {
			scheme = "https"
		}
		base := scheme + "://" + r.Host
		name, _ := os.Hostname()
		deep := "fangcun://pair?base=" + url.QueryEscape(base) + "&code=" + url.QueryEscape(code) + "&name=" + url.QueryEscape(name)
		body := "<h1>配对到方寸</h1><p>正在打开方寸 App，请稍候…</p><p class=\"code\" style=\"font-size:24px;letter-spacing:4px\">" +
			html.EscapeString(code) + "</p><a class=\"btn\" href=\"" + html.EscapeString(deep) + "\">打开方寸 App 配对</a>" +
			"<div class=\"hint\">没有自动打开？点上面的按钮；或打开方寸 → 设置 → 配对，手动输入上面的配对码。</div>" +
			"<script>location.href=" + `"` + strings.ReplaceAll(deep, `"`, "%22") + `"` + ";</script>"
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_, _ = fmt.Fprint(w, pairPage("配对到方寸", body))
		return
	}
	// 生成配对码只允许在本机直接访问主入口时进行，公网隧道与局域网其他机器不能凭空造码。
	if !isLocalDirect(r) {
		s.writePairError(w, http.StatusForbidden, "请在这台电脑上打开配对页，再用手机扫码")
		return
	}
	var codeOut string
	var err error
	if s.lite {
		ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
		defer cancel()
		codeOut, err = s.requestHostPairCode(ctx)
	} else {
		codeOut, err = s.NewPairCode()
	}
	if err != nil {
		s.writePairError(w, http.StatusBadGateway, "生成配对码失败："+err.Error())
		return
	}
	base := s.pickPairBase()
	if base == "" {
		s.writePairError(w, http.StatusServiceUnavailable, "这台电脑还没有可用的局域网或隧道地址")
		return
	}
	qrURL := base + "/pair?code=" + url.QueryEscape(codeOut)
	png, err := qrcode.Encode(qrURL, qrcode.Medium, 512)
	if err != nil {
		s.writePairError(w, http.StatusInternalServerError, "生成二维码失败："+err.Error())
		return
	}
	hostName, _ := os.Hostname()
	img := "data:image/png;base64," + base64.StdEncoding.EncodeToString(png)
	body := "<h1>配对到方寸</h1><p>用手机相机或浏览器扫码，会打开方寸 App；也可以手动输入下面的配对码。</p><img class=\"qr\" alt=\"配对二维码\" src=\"" + img + "\"><div class=\"code\">" +
		codeOut + "</div><p class=\"hint\">5 分钟内有效，仅能使用一次 · " + html.EscapeString(hostName) + "<br>二维码地址：" + html.EscapeString(qrURL) + "</p>"
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	_, _ = fmt.Fprint(w, pairPage("配对到方寸", body))
}

// 确保 auth 包的新接口都被引用（避免漏挂）。
