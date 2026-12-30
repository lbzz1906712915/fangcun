//go:build !windows

package main

import (
	"context"

	"fangcun-guard/internal/feature/auth"
	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/feature/overview"
	"fangcun-guard/internal/feature/settings"
	"fangcun-guard/internal/kernel"
)

func prepareLiteClient(context.Context, kernel.Options, *envs.Service, *kernel.Logger) {}

func startLiteClient(context.Context, kernel.Options, *envs.Service, *settings.Service, *auth.Service, *overview.Service, *kernel.Logger) {
}
