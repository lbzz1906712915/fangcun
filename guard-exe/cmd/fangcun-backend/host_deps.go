package main

import (
	"fangcun-guard/internal/feature/aiadmin"
	"fangcun-guard/internal/feature/archive"
	"fangcun-guard/internal/feature/devices"
	"fangcun-guard/internal/feature/repos"
	"fangcun-guard/internal/feature/schedule"
	"fangcun-guard/internal/feature/tools"
	"fangcun-guard/internal/feature/workspace"
)

// hostDeps 是主机内置能力（Mac 全量版）的依赖；精简版这些字段保持 nil，由 host_lite 提供空挂载。
type hostDeps struct {
	devicesSvc   *devices.Service
	workspaceSvc *workspace.Service
	reposSvc     *repos.Service
	scheduleSvc  *schedule.Service
	toolsSvc     *tools.Registry
	archiveSvc   *archive.Service
	aiSvc        *aiadmin.Service
}
