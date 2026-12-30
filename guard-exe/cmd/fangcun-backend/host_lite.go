//go:build windows

package main

import (
	"fangcun-guard/internal/feature/modules"
	"fangcun-guard/internal/gateway"
)

func (hostDeps) RegisterAI(*gateway.Gateway) {}

func hostBuiltinDefs(hostDeps) []modules.Definition { return nil }
