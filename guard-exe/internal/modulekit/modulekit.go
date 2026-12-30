package modulekit

import (
	"context"
	"encoding/json"
	"errors"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"
	"time"

	"fangcun-guard/internal/gateway"
)

const TokenHeader = "X-Fangcun-Module-Token"

// Run 是独立模块进程的统一入口：监听底座分配的 127.0.0.1 端口，校验随机令牌，
// 提供健康检查，并把业务路由交给各模块自己注册的网关处理器。
func Run(id string, setup func(g *gateway.Gateway)) int {
	port := 0
	if raw := strings.TrimSpace(os.Getenv("FANGCUN_MODULE_PORT")); raw != "" {
		if n, err := strconv.Atoi(raw); err == nil && n > 0 && n < 65536 {
			port = n
		}
	}
	if port == 0 {
		ln, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			return 1
		}
		port = ln.Addr().(*net.TCPAddr).Port
		_ = ln.Close()
	}
	token := strings.TrimSpace(os.Getenv("FANGCUN_MODULE_TOKEN"))
	gw := gateway.New(id, "1", "module", nil, nil)
	setup(gw)
	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if token != "" && r.Header.Get(TokenHeader) != token {
			gateway.Fail(w, http.StatusUnauthorized, "module-token", "模块令牌无效")
			return
		}
		if r.URL.Path == "/health" {
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			_ = json.NewEncoder(w).Encode(map[string]any{"ok": true, "status": "ok", "module": id})
			return
		}
		gw.ServeHTTP(w, r)
	})
	ln, err := net.Listen("tcp", "127.0.0.1:"+strconv.Itoa(port))
	if err != nil {
		return 1
	}
	srv := &http.Server{Handler: handler, ReadHeaderTimeout: 10 * time.Second}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	go func() {
		<-ctx.Done()
		shutdownCtx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()
		_ = srv.Shutdown(shutdownCtx)
	}()
	if err := srv.Serve(ln); err != nil && !errors.Is(err, http.ErrServerClosed) {
		return 1
	}
	return 0
}
