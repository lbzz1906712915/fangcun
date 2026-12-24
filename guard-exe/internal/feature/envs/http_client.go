package envs

import (
	"net"
	"net/http"
	"net/url"
	"os"
	"strings"
	"sync"
	"time"
)

var (
	proxyOnce  sync.Once
	systemProx *url.URL
)

func loadSystemProxy() *url.URL {
	for _, k := range []string{"HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			if u, err := url.Parse(v); err == nil && u.Host != "" {
				return u
			}
		}
	}
	return platformSystemProxy()
}

func proxyFor(req *http.Request) (*url.URL, error) {
	host := req.URL.Hostname()
	if host == "localhost" || host == "::1" || strings.HasSuffix(host, ".local") {
		return nil, nil
	}
	if ip := net.ParseIP(host); ip != nil && (ip.IsLoopback() || ip.IsPrivate()) {
		return nil, nil
	}
	proxyOnce.Do(func() { systemProx = loadSystemProxy() })
	return systemProx, nil
}

func newHTTPClient(timeout time.Duration) *http.Client {
	tr, ok := http.DefaultTransport.(*http.Transport)
	if !ok {
		return &http.Client{Timeout: timeout}
	}
	clone := tr.Clone()
	clone.Proxy = proxyFor
	return &http.Client{Timeout: timeout, Transport: clone}
}
