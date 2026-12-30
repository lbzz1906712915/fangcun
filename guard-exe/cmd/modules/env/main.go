package main

import (
	"io"
	"net/http"
	"os"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	client := &http.Client{Timeout: 25 * time.Minute}
	base := strings.TrimRight(strings.TrimSpace(os.Getenv("FANGCUN_BASE_URL")), "/")
	os.Exit(modulekit.Run("env", func(g *gateway.Gateway) {
		g.HandlePrefix("/api/v1/envs", "环境管理模块", http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			rest := strings.TrimPrefix(r.URL.Path, "/api/v1/envs")
			target := base + "/internal/envs" + rest
			if r.URL.RawQuery != "" {
				target += "?" + r.URL.RawQuery
			}
			out, err := http.NewRequestWithContext(r.Context(), r.Method, target, r.Body)
			if err != nil {
				http.Error(w, err.Error(), http.StatusBadGateway)
				return
			}
			if ct := r.Header.Get("Content-Type"); ct != "" {
				out.Header.Set("Content-Type", ct)
			}
			resp, err := client.Do(out)
			if err != nil {
				http.Error(w, err.Error(), http.StatusBadGateway)
				return
			}
			defer resp.Body.Close()
			if ct := resp.Header.Get("Content-Type"); ct != "" {
				w.Header().Set("Content-Type", ct)
			}
			w.WriteHeader(resp.StatusCode)
			_, _ = io.Copy(w, resp.Body)
		}))
	}))
}
