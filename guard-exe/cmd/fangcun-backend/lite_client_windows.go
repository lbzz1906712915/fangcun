//go:build windows

package main

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"fangcun-guard/internal/feature/agentrepo"
	"fangcun-guard/internal/feature/auth"
	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/feature/overview"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/kernel"
)

// Windows 精简版不带 repos 服务：Agent 仓库由这里直接走 Git 拉取，并把路由与令牌同步给主机。
func liteAgentRepoLayout() (repoDir, keyPath, knownHosts string) {
	aiRoot := kernel.AIRoot()
	return filepath.Join(aiRoot, "agent"),
		filepath.Join(aiRoot, "assets", "state", "agent-deploy-key"),
		filepath.Join(aiRoot, "assets", "state", "agent-known-hosts")
}

func pullLiteAgent(ctx context.Context, envsSvc *envs.Service, logger *kernel.Logger, reason string, timeout time.Duration) {
	gitBin, _, ok := envsSvc.Resolve("git")
	if !ok || gitBin == "" {
		logger.Printf("Agent 仓库拉取跳过[%s]: Git 环境包尚未安装", reason)
		return
	}
	repoDir, keyPath, knownHosts := liteAgentRepoLayout()
	home, _ := os.UserHomeDir()
	cctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	changed, err := agentrepo.Pull(cctx, agentrepo.Config{
		GitBin: gitBin, RepoDir: repoDir, Remote: agentrepo.DefaultRemote, Branch: agentrepo.DefaultBranch,
		KeyPath: keyPath, KnownHosts: knownHosts, Home: home,
	})
	if err != nil {
		logger.Printf("Agent 仓库拉取失败[%s]: %v", reason, err)
		return
	}
	if changed {
		logger.Printf("Agent 仓库已更新[%s]", reason)
	}
}

func prepareLiteClient(ctx context.Context, _ kernel.Options, envsSvc *envs.Service, logger *kernel.Logger) {
	// 精简包不再内嵌 OpenCode、frpc、Git，首次启动按环境通道直连上游安装；失败则下次启动重试。
	for _, id := range []string{"git", "opencode", "frpc"} {
		if _, _, ok := envsSvc.Resolve(id); ok {
			continue
		}
		res, _, err := envsSvc.Update(id, "")
		if err != nil {
			logger.Printf("环境包 %s 自动安装失败: %v", id, err)
			continue
		}
		logger.Printf("环境包 %s 已安装: %v", id, res["version"])
	}
	repoDir, _, _ := liteAgentRepoLayout()
	if _, err := os.Stat(filepath.Join(repoDir, ".git")); err != nil {
		// 首次安装：先把只读 Agent 仓库克隆好，再拉起 OpenCode。
		pullLiteAgent(ctx, envsSvc, logger, "首次安装", 45*time.Second)
	}
}

func startLiteClient(ctx context.Context, _ kernel.Options, envsSvc *envs.Service, settingsSvc *settings.Service, authSvc *auth.Service, overviewSvc *overview.Service, logger *kernel.Logger) {
	var pullMu sync.Mutex
	pullAgent := func(reason string, timeout time.Duration) {
		if !pullMu.TryLock() {
			return
		}
		defer pullMu.Unlock()
		pullLiteAgent(ctx, envsSvc, logger, reason, timeout)
	}
	go func() {
		pullAgent("启动", 60*time.Second)
		ticker := time.NewTicker(5 * time.Minute)
		defer ticker.Stop()
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				pullAgent("定时兜底", 120*time.Second)
			}
		}
	}()
	var lastRoutes atomic.Value
	syncRoutes := func() {
		token := authSvc.NodeToken()
		if token == "" {
			return
		}
		self := overviewSvc.SelfDevice()
		raw, _ := json.Marshal(self["routes"])
		if last := lastRoutes.Load(); last != nil && last.(string) == string(raw) {
			return
		}
		cctx, cancel := context.WithTimeout(context.Background(), 8*time.Second)
		defer cancel()
		if err := overview.PushRoutes(cctx, settingsSvc.Get().UpdateBase, token, self); err != nil {
			logger.Printf("同步子机路由失败: %v", err)
			return
		}
		lastRoutes.Store(string(raw))
	}
	go overview.RunPeerConnector(ctx, func() string { return settingsSvc.Get().UpdateBase }, overviewSvc.SelfDevice, authSvc.NodeToken,
		func(event, data string) {
			switch event {
			case "auth-node":
				var doc struct {
					Token string `json:"token"`
				}
				if json.Unmarshal([]byte(data), &doc) == nil && strings.TrimSpace(doc.Token) != "" {
					id, _ := overviewSvc.SelfDevice()["id"].(string)
					if err := authSvc.SetNodeIdentity(id, doc.Token); err != nil {
						logger.Printf("保存子机机器令牌失败: %v", err)
					} else {
						logger.Printf("已取得主机信任，子机机器令牌已保存")
					}
				}
			case "auth-sync":
				go func() {
					cctx, cancel := context.WithTimeout(ctx, 12*time.Second)
					defer cancel()
					if err := authSvc.SyncFromHost(cctx); err != nil {
						logger.Printf("同步手机令牌表失败: %v", err)
						return
					}
					syncRoutes()
				}()
			case "agent-updated":
				go pullAgent("主机通知", 120*time.Second)
			}
		}, syncRoutes, logger)
}
