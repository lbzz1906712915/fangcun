package bridge

import (
	"context"
	"crypto/tls"
	"net"
	"net/http"
	"net/http/httputil"
	"time"

	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/vault"
)

const (
	tokenHubProxyAddr   = "127.0.0.1:8896"
	tokenHubUpstream    = "api.tokenhub.market"
	tokenHubPinnedIP    = "82.157.103.235"
	tokenHubUpstreamTLS = 443
)

// tokenHubProxy 把 OpenCode 的 TokenHub 请求转到证书有效的边缘；
// SNI 与证书校验仍按原域名，失败回落到系统 DNS。
type tokenHubProxy struct {
	ln  net.Listener
	srv *http.Server
}

func (p *tokenHubProxy) Close() {
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	_ = p.srv.Shutdown(ctx)
	_ = p.ln.Close()
}

func newTokenHubTransport() *http.Transport {
	return &http.Transport{
		Proxy:                 nil,
		ForceAttemptHTTP2:     false,
		DisableCompression:    true,
		MaxIdleConns:          64,
		IdleConnTimeout:       90 * time.Second,
		TLSHandshakeTimeout:   15 * time.Second,
		ExpectContinueTimeout: time.Second,
		DialTLSContext: func(ctx context.Context, _, _ string) (net.Conn, error) {
			dialer := &net.Dialer{Timeout: 15 * time.Second, KeepAlive: 30 * time.Second}
			var lastErr error
			for _, host := range []string{tokenHubPinnedIP, tokenHubUpstream} {
				conn, err := tls.DialWithDialer(dialer, "tcp",
					net.JoinHostPort(host, "443"),
					&tls.Config{ServerName: tokenHubUpstream, MinVersion: tls.VersionTLS12})
				if err == nil {
					return conn, nil
				}
				lastErr = err
			}
			return nil, lastErr
		},
	}
}

func startTokenHubProxy(log *kernel.Logger) (*tokenHubProxy, error) {
	ln, err := net.Listen("tcp", tokenHubProxyAddr)
	if err != nil {
		return nil, err
	}
	rp := &httputil.ReverseProxy{
		Transport:     newTokenHubTransport(),
		FlushInterval: -1,
		Director: func(req *http.Request) {
			req.URL.Scheme = "https"
			req.URL.Host = tokenHubUpstream
			req.Host = tokenHubUpstream
			req.Header.Set("Accept-Encoding", "identity")
		},
		ErrorHandler: func(w http.ResponseWriter, r *http.Request, err error) {
			if log != nil {
				log.Printf("TokenHub 转发失败: %v", err)
			}
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			w.WriteHeader(http.StatusBadGateway)
			_, _ = w.Write([]byte(`{"error":{"message":"TokenHub 上游不可达"}}`))
		},
	}
	srv := &http.Server{Handler: rp, ReadHeaderTimeout: 15 * time.Second}
	go func() {
		if err := srv.Serve(ln); err != nil && err != http.ErrServerClosed && log != nil {
			log.Printf("TokenHub 转发口退出: %v", err)
		}
	}()
	if log != nil {
		log.Printf("tokenhub 转发口已监听 %s", tokenHubProxyAddr)
	}
	return &tokenHubProxy{ln: ln, srv: srv}, nil
}

// vaultProviderEnv 从现有配置库取供应商密钥，注入拉起的 OpenCode 进程环境。
func vaultProviderEnv() map[string]string {
	return vault.APIKeysByEnv()
}
