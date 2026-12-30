package main

import (
	"os"

	"fangcun-guard/internal/feature/files"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("files", func(g *gateway.Gateway) { files.New().Register(g) }))
}
