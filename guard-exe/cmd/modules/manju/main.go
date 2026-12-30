package main

import (
	"os"

	"fangcun-guard/internal/feature/manju"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("manju", func(g *gateway.Gateway) { manju.New().Register(g) }))
}
