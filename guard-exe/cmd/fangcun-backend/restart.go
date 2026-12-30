package main

import (
	"context"
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"sync/atomic"
	"time"

	"fangcun-guard/internal/feature/updates"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

const exitRestart = 75

type restartStopper interface{ Stop() }

type restartController struct {
	once       sync.Once
	restarting atomic.Bool
	logger     *kernel.Logger
	repos      restartStopper
	schedule   restartStopper

	mu     sync.RWMutex
	srv    *http.Server
	before func()
}

func newRestartController(logger *kernel.Logger, reposSvc, scheduleSvc restartStopper) *restartController {
	return &restartController{logger: logger, repos: reposSvc, schedule: scheduleSvc}
}

func (r *restartController) SetBeforeExit(fn func()) { r.before = fn }

func (r *restartController) setServer(srv *http.Server) {
	r.mu.Lock()
	r.srv = srv
	r.mu.Unlock()
}

func (r *restartController) Handle(w http.ResponseWriter, _ *http.Request) {
	gateway.WriteJSON(w, http.StatusAccepted, map[string]any{
		"ok": true, "restarting": true, "message": "方寸即将重启",
	})
	if f, ok := w.(http.Flusher); ok {
		f.Flush()
	}
	go func() {
		time.Sleep(120 * time.Millisecond)
		r.Trigger()
	}()
}

// Trigger 停止接收新请求、排空在途请求后退出；不调用 registry.StopAll，
// 让 OpenCode 与隧道继续运行，由托盘父进程拉起的新后端按 pidfile 接管。
func (r *restartController) Trigger() {
	r.once.Do(func() {
		r.restarting.Store(true)
		if r.logger != nil {
			r.logger.Printf("收到重启请求：停止监听并排空请求，保留 OpenCode 与隧道")
		}
		if r.repos != nil {
			r.repos.Stop()
		}
		if r.schedule != nil {
			r.schedule.Stop()
		}
		if r.before != nil {
			r.before()
		}
		r.mu.RLock()
		srv := r.srv
		r.mu.RUnlock()
		if srv != nil {
			ctx, cancel := context.WithTimeout(context.Background(), 2500*time.Millisecond)
			done := make(chan struct{})
			go func() {
				_ = srv.Shutdown(ctx)
				close(done)
			}()
			select {
			case <-done:
			case <-ctx.Done():
				_ = srv.Close()
				<-done
			}
			cancel()
		}
		os.Exit(exitRestart)
	})
}

func (r *restartController) IsRestarting() bool { return r.restarting.Load() }

// ---------- 热更新探活与回滚 ----------

type updatePending struct {
	Target      string `json:"target"`
	Prev        string `json:"prev"`
	FromVersion string `json:"fromVersion"`
	ToVersion   string `json:"toVersion"`
	CreatedAt   string `json:"createdAt"`
}

func pendingFile(paths kernel.Paths) string {
	return filepath.Join(paths.StateDir, "update-pending.json")
}

func readPending(paths kernel.Paths) *updatePending {
	raw, err := os.ReadFile(pendingFile(paths))
	if err != nil {
		return nil
	}
	var p updatePending
	if err := json.Unmarshal(raw, &p); err != nil || p.Target == "" || p.Prev == "" {
		return nil
	}
	return &p
}

func confirmPending(paths kernel.Paths, p *updatePending) {
	_ = os.Remove(pendingFile(paths))
	if p != nil && p.Prev != "" {
		_ = os.Remove(p.Prev)
	}
}

func rollbackPending(paths kernel.Paths, p *updatePending) error {
	if p == nil {
		return nil
	}
	if _, err := os.Stat(p.Prev); err != nil {
		_ = os.Remove(pendingFile(paths))
		return err
	}
	if err := os.Rename(p.Prev, p.Target); err != nil {
		return err
	}
	if paths.AppBundleDir != "" {
		_ = updates.ResignBundle(paths.AppBundleDir)
	}
	_ = os.Remove(pendingFile(paths))
	return nil
}

func waitChildReady(port int, waitCh <-chan error, timeout time.Duration) (ready bool, exitErr error, exited bool) {
	deadline := time.NewTimer(timeout)
	defer deadline.Stop()
	ticker := time.NewTicker(250 * time.Millisecond)
	defer ticker.Stop()
	client := &http.Client{Timeout: 500 * time.Millisecond}
	url := "http://127.0.0.1:" + strconv.Itoa(port) + "/api/v1/snapshot"
	check := func() bool {
		resp, err := client.Get(url)
		if err != nil {
			return false
		}
		_ = resp.Body.Close()
		return resp.StatusCode < 500
	}
	if check() {
		return true, nil, false
	}
	for {
		select {
		case err := <-waitCh:
			return false, err, true
		case <-ticker.C:
			if check() {
				return true, nil, false
			}
		case <-deadline.C:
			return false, nil, false
		}
	}
}
