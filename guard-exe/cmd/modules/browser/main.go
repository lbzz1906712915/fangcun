package main

import (
	"os"

	"fangcun-guard/internal/feature/browser"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("browser", func(g *gateway.Gateway) { browser.New().Register(g) }))
}
