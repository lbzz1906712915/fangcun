package main

import (
	"encoding/json"
	"io"
	"net/http"
	"os"
	"strings"
	"time"

	"fangcun-guard/internal/feature/apidocs"
	"fangcun-guard/internal/feature/assetgraph"
	"fangcun-guard/internal/feature/memory"
	"fangcun-guard/internal/feature/tunnelaccess"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/modulekit"
)

func hostUnits() []map[string]any {
	base := strings.TrimRight(strings.TrimSpace(os.Getenv("FANGCUN_BASE_URL")), "/")
	if base == "" {
		return nil
	}
	client := &http.Client{Timeout: 4 * time.Second}
	resp, err := client.Get(base + "/api/v1/units")
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return nil
	}
	var doc struct {
		Units []map[string]any `json:"units"`
	}
	if json.Unmarshal(raw, &doc) != nil {
		return nil
	}
	return doc.Units
}

func main() {
	os.Exit(modulekit.Run("assetgraph", func(g *gateway.Gateway) {
		mem := memory.New("")
		api := apidocs.New(tunnelaccess.New())
		assetgraph.New(mem, api, hostUnits).Register(g)
	}))
}
