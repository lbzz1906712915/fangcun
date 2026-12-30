package main

import (
	"os"

	"fangcun-guard/internal/feature/h5"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("h5", func(g *gateway.Gateway) { h5.New().Register(g) }))
}
