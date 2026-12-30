package main

import (
	"os"

	"fangcun-guard/internal/feature/legacy"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("search", func(g *gateway.Gateway) { legacy.New().RegisterSearch(g) }))
}
