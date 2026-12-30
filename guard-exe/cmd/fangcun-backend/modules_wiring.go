package main

import (
	"fangcun-guard/internal/feature/attachments"
	"fangcun-guard/internal/feature/autostart"
	"fangcun-guard/internal/feature/bridge"
	"fangcun-guard/internal/feature/downloads"
	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/feature/logs"
	"fangcun-guard/internal/feature/memory"
	"fangcun-guard/internal/feature/modules"
	"fangcun-guard/internal/feature/overview"
	"fangcun-guard/internal/feature/rules"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/feature/skills"
	"fangcun-guard/internal/feature/tunnel"
	"fangcun-guard/internal/feature/units"
	"fangcun-guard/internal/feature/updates"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

// moduleDeps 是模块挂载需要的本机服务；host 里只放主机内置（Mac 全量版）依赖。
type moduleDeps struct {
	lite         bool
	opts         kernel.Options
	settingsSvc  *settings.Service
	envsSvc      *envs.Service
	updatesSvc   *updates.Service
	overviewSvc  *overview.Service
	autostartSvc *autostart.Service
	registry     *units.Registry
	tunnelSvc    *tunnel.Service
	bridgeSvc    *bridge.Service
	skillSvc     *skills.Service
	memSvc       *memory.Service
	host         hostDeps
}

// packageDefs 是可装卸的独立模块包目录。
func packageDefs() []modules.Definition {
	return []modules.Definition{
		{ID: "stocks", Name: "行情", Description: "A股实时报价", Package: true},
		{ID: "manju", Name: "漫剧", Description: "红果漫剧搜索与追更", Package: true},
		{ID: "search", Name: "联网搜索", Description: "联网搜索、抓取正文与统一检索", Package: true},
		{ID: "content", Name: "内容读取", Description: "组件库、接口文档与项目目录的读取接口", Package: true},
		{ID: "h5", Name: "H5 扩展", Description: "H5 扩展工具资源与页面托管", Package: true},
		{ID: "portal", Name: "网页入口", Description: "各 App 的网页版入口", Package: true},
		{ID: "browser", Name: "浏览器数据", Description: "浏览器书签与下载台账", Package: true},
		{ID: "assetgraph", Name: "AI 资产", Description: "知识、能力、接口与运行全景图", Package: true},
		{ID: "modeling", Name: "3D 建模", Description: "Blender 建模与改模型", Package: true, Runtimes: []string{"blender"}},
		{ID: "model3d", Name: "照片重建", Description: "多角度照片重建三维模型", Package: true, Platforms: []string{"darwin"}},
		{ID: "files", Name: "文件", Description: "电脑文件浏览、上传、下载与压缩", Package: true},
		{ID: "mac", Name: "Mac 管理", Description: "Mac 进程、音量与系统读数", Package: true, Platforms: []string{"darwin"}},
		{ID: "env", Name: "环境", Description: "受管运行时的检查、安装与更新", Package: true},
	}
}

// moduleDefs 是共享内核、主机内置与可装卸模块包的唯一清单。
func moduleDefs(d moduleDeps) []modules.Definition {
	defs := []modules.Definition{
		// ---- 共享内核：Mac 全量与 Windows 精简版都有 ----
		{
			ID: "bridge", Name: "对话", Description: "会话、模型与 OpenCode 桥接",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) {
				d.bridgeSvc.Register(g)
				attachments.New().Register(g)
			},
		},
		{
			ID: "rules", Name: "规则", Description: "全局规则文件",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) { rules.New(rules.DefaultRoot(), !d.lite).Register(g) },
		},
		{
			ID: "skills", Name: "技能", Description: "技能目录与内容",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) {
				if d.lite {
					d.skillSvc.RegisterRead(g)
				} else {
					d.skillSvc.Register(g)
				}
			},
		},
		{
			ID: "memory", Name: "记忆", Description: "记忆条目读写",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) {
				d.memSvc.Register(g)
				d.memSvc.RegisterWrite(g)
				d.host.RegisterAI(g)
			},
		},
		{
			ID: "modules", Name: "功能模块", Description: "内置能力与可装卸模块包",
			Required: true, Default: true,
		},
		{
			ID: "settings", Name: "设置", Description: "方寸后端设置",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) { d.settingsSvc.Register(g) },
		},
		{
			ID: "updates", Name: "更新", Description: "后端检查与热更新",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) { d.updatesSvc.Register(g) },
		},
		{
			ID: "tunnel", Name: "隧道", Description: "内网穿透与远程入口",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) {
				if d.lite {
					d.tunnelSvc.RegisterHTTPLite(g)
				} else {
					d.tunnelSvc.RegisterHTTP(g)
				}
			},
		},
		{
			ID: "downloads", Name: "下载", Description: "安装包与环境包下载分发",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) {
				downloads.New(downloads.DefaultRoot(), func() (string, int) {
					cfg := d.settingsSvc.Get().Tunnel
					return cfg.ServerAddr, cfg.RemotePort
				}).Register(g)
			},
		},
		{
			ID: "autostart", Name: "自启动", Description: "开机自启设置",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) { d.autostartSvc.Register(g) },
		},
		{
			ID: "logs", Name: "日志", Description: "服务日志与接口日志",
			Required: true, Default: true,
			Mount: func(g *gateway.Gateway) { logs.New(d.opts.Paths).Register(g) },
		},
	}
	defs = append(defs, hostBuiltinDefs(d.host)...)
	defs = append(defs, packageDefs()...)
	return defs
}
