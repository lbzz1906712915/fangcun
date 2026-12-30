package main

import (
	"os"

	"fangcun-guard/internal/feature/systeminfo"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("mac", func(g *gateway.Gateway) { systeminfo.New().Register(g) }))
}
