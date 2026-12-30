package main

import (
	"os"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
	"fangcun-guard/internal/modules/stocks"
)

func main() {
	os.Exit(modulekit.Run("stocks", func(g *gateway.Gateway) { stocks.New().Register(g) }))
}
