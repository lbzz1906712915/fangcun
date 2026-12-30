package main

import (
	"os"

	"fangcun-guard/internal/feature/model3d"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("model3d", func(g *gateway.Gateway) { model3d.New().Register(g) }))
}
