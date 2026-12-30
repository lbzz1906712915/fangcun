package tunnel

import (
	"fmt"
	"net/http"
	"strings"
	"time"
)

// tunnelBaseURL 固定用 HTTP 的 IP 直连入口：域名入口会被按未备案拦截，不再生成 https 域名地址。
func tunnelBaseURL(serverAddr string, port int) string {
	return fmt.Sprintf("http://%s:%d", strings.TrimSpace(serverAddr), port)
}

func freshHTTPClient(timeout time.Duration) *http.Client {
	return &http.Client{
		Timeout: timeout,
		Transport: &http.Transport{
			Proxy:             nil,
			DisableKeepAlives: true,
		},
	}
}
