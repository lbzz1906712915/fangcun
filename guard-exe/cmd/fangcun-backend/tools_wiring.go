package main

import (
	"context"
	"runtime"

	"fangcun-guard/internal/feature/devices"
	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/feature/repos"
	"fangcun-guard/internal/feature/schedule"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/feature/tools"
	"fangcun-guard/internal/feature/updates"
	"fangcun-guard/internal/feature/workspace"
	"fangcun-guard/internal/kernel"
)

func registerTools(reg *tools.Registry, settingsSvc *settings.Service,
	devicesSvc *devices.Service, workspaceSvc *workspace.Service, envsSvc *envs.Service,
	scheduleSvc *schedule.Service, updatesSvc *updates.Service, reposSvc *repos.Service) {
	obj := func(props map[string]any, required ...string) map[string]any {
		return map[string]any{"type": "object", "properties": props, "required": required}
	}
	reg.Register(tools.Tool{ID: "backend_status", Name: "方寸状态", Description: "读取方寸版本、平台与协议信息",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"service": kernel.ServiceName, "name": kernel.DisplayName, "version": kernel.Version, "platform": runtime.GOOS}, nil
	})
	reg.Register(tools.Tool{ID: "envs_list", Name: "环境包清单", Description: "列出 OpenCode 等运行环境包及当前版本",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"envs": envsSvc.ListViews()}, nil
	})
	reg.Register(tools.Tool{ID: "envs_check", Name: "检查环境更新", Description: "检查指定环境包是否有新版本",
		InputSchema: obj(map[string]any{"id": map[string]any{"type": "string"}}, "id")}, func(_ context.Context, args map[string]any) (any, error) {
		id, _ := args["id"].(string)
		return envsSvc.Check(id)
	})
	reg.Register(tools.Tool{ID: "envs_update", Name: "更新环境包", Description: "下载校验并安装指定环境包的新版本",
		InputSchema: obj(map[string]any{"id": map[string]any{"type": "string"}, "version": map[string]any{"type": "string"}}, "id")}, func(_ context.Context, args map[string]any) (any, error) {
		id, _ := args["id"].(string)
		version, _ := args["version"].(string)
		res, _, err := envsSvc.Update(id, version)
		return res, err
	})
	reg.Register(tools.Tool{ID: "devices_list", Name: "设备登记表", Description: "列出设备身份登记表（令牌已脱敏）",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"devices": devicesSvc.ListViews()}, nil
	})
	reg.Register(tools.Tool{ID: "workspace_projects", Name: "项目列表", Description: "扫描项目根目录下可管理的工程",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"roots": workspaceSvc.Roots(), "projects": workspaceSvc.Scan()}, nil
	})
	reg.Register(tools.Tool{ID: "schedule_jobs", Name: "定时任务", Description: "列出定时任务及其最近执行结果",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"jobs": scheduleSvc.JobViews()}, nil
	})
	reg.Register(tools.Tool{ID: "schedule", Name: "定时任务", Description: "排班 · 执行记录", Source: "ui",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"jobs": scheduleSvc.JobViews()}, nil
	})
	reg.SetCounter("schedule", func() int {
		n := 0
		for _, job := range scheduleSvc.JobViews() {
			if enabled, _ := job["enabled"].(bool); enabled {
				n++
			}
		}
		return n
	})
	reg.Register(tools.Tool{ID: "update_check", Name: "检查方寸更新", Description: "检查方寸代码更新",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return updatesSvc.Check(true), nil
	})
	reg.Register(tools.Tool{ID: "settings_get", Name: "读取设置", Description: "读取方寸设置",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"settings": settingsSvc.Get()}, nil
	})
	reg.Register(tools.Tool{ID: "repos_list", Name: "仓库同步清单", Description: "列出已对接仓库的配置与同步状态",
		InputSchema: obj(map[string]any{})}, func(_ context.Context, _ map[string]any) (any, error) {
		return map[string]any{"repos": reposSvc.ListViews()}, nil
	})
	reg.Register(tools.Tool{ID: "repos_sync", Name: "立即同步仓库", Description: "对指定仓库立即执行拉取、提交并推送",
		InputSchema: obj(map[string]any{"id": map[string]any{"type": "string"}}, "id")}, func(ctx context.Context, args map[string]any) (any, error) {
		id, _ := args["id"].(string)
		return reposSvc.SyncNow(ctx, id)
	})
}
