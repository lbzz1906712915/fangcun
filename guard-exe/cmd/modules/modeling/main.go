package main

import (
	"net/http"
	"os"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func main() {
	os.Exit(modulekit.Run("modeling", func(g *gateway.Gateway) {
		g.GET("/api/v1/modeling/status", "3D 建模能力状态", func(w http.ResponseWriter, _ *http.Request) {
			gateway.OK(w, map[string]any{"runtime": "blender", "ready": true})
		})
	}))
}
