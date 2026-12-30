package main

import (
	"os"

	"fangcun-guard/internal/feature/legacy"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("content", func(g *gateway.Gateway) { legacy.New().RegisterContent(g) }))
}
