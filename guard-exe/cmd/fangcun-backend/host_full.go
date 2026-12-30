//go:build !windows

package main

import (
	"fangcun-guard/internal/feature/android"
	"fangcun-guard/internal/feature/apidocs"
	"fangcun-guard/internal/feature/gitsync"
	"fangcun-guard/internal/feature/modules"
	"fangcun-guard/internal/feature/share"
	"fangcun-guard/internal/feature/tunnelaccess"
	"fangcun-guard/internal/gateway"
)

func (h hostDeps) RegisterAI(g *gateway.Gateway) {
	if h.aiSvc != nil {
		h.aiSvc.Register(g)
	}
}

var fullOnly = []string{"full"}

func hostBuiltinDefs(h hostDeps) []modules.Definition {
	accessStore := tunnelaccess.New()
	return []modules.Definition{
		{
			ID: "apidocs", Name: "中枢", Description: "接口文档与访问面板",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) {
				svc := apidocs.New(accessStore)
				svc.SetModelLookup(func(model string) (string, bool) {
					switch model {
					case "25060RK16C":
						return "Redmi K80 Ultra", true
					case "2410CRP4CC":
						return "Xiaomi Pad 7", true
					}
					return "", false
				})
				svc.Register(g)
			},
		},
		{
			ID: "android", Name: "构建装机", Description: "Android 构建、安装与发布，含构建工具链",
			Required: true, Default: true, Editions: fullOnly, Runtimes: []string{"android-sdk", "jdk", "gradle"},
			Mount: func(g *gateway.Gateway) { android.New().Register(g) },
		},
		{
			ID: "archive", Name: "会话归档", Description: "会话导入、归档与提炼台账",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) {
				if h.archiveSvc != nil {
					h.archiveSvc.Register(g)
				}
			},
		},
		{
			ID: "devices", Name: "设备", Description: "Android 设备登记与控制台",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) {
				if h.devicesSvc != nil {
					h.devicesSvc.Register(g)
				}
			},
		},
		{
			ID: "workspace", Name: "工作区", Description: "项目根目录与工程发现",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) {
				if h.workspaceSvc != nil {
					h.workspaceSvc.Register(g)
				}
			},
		},
		{
			ID: "repos", Name: "仓库同步", Description: "仓库镜像、提交与推送",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) {
				if h.reposSvc != nil {
					h.reposSvc.Register(g)
				}
				gitsync.New().Register(g)
			},
		},
		{
			ID: "schedule", Name: "定时任务", Description: "定时链路与手动触发",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) {
				if h.scheduleSvc != nil {
					h.scheduleSvc.RegisterHTTP(g)
				}
			},
		},
		{
			ID: "tools", Name: "工具", Description: "本机工具清单与调用",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) {
				if h.toolsSvc != nil {
					h.toolsSvc.RegisterHTTP(g)
				}
			},
		},
		{
			ID: "share", Name: "分享链接", Description: "只读临时分享链接的创建、撤销与访问",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) { share.New().Register(g) },
		},
		{
			ID: "tunnelaccess", Name: "隧道开关", Description: "逐接口的隧道暴露开关",
			Required: true, Default: true, Editions: fullOnly,
			Mount: func(g *gateway.Gateway) { accessStore.Register(g) },
		},
	}
}
