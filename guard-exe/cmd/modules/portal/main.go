package main

import (
	"os"

	"fangcun-guard/internal/feature/portal"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("portal", func(g *gateway.Gateway) { portal.Register(g) }))
}
