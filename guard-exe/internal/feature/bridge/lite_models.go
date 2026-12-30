package bridge

import (
	"net/http"
	"runtime"
	"time"

	"fangcun-guard/internal/gateway"
)

// handleLiteModels 是 Windows 精简版给手机端看的模型清单：只保留 OpenCode Go 的普通 Flash，
// 分组 id 与 OpenCode 引擎的 provider id 一致（opencode-go），APP 的 Windows 白名单按这个口径过滤。
func (s *Service) handleLiteModels(w http.ResponseWriter, r *http.Request) {
	if runtime.GOOS != "windows" {
		s.handleCuratedModels(w, r)
		return
	}
	variants := []string{"low", "high", "max"}
	_ = s.ensureReady()
	code, raw, err := s.call(http.MethodGet, "/api/model", nil, 15*time.Second)
	if err == nil && code == http.StatusOK {
		for _, item := range sliceVal(unwrapData(raw)) {
			m, ok := item.(map[string]any)
			if !ok {
				continue
			}
			if strVal(m, "providerID") != "opencode-go" {
				continue
			}
			if id := strVal(m, "modelID", "id"); id != "deepseek-v4.1-flash" {
				continue
			}
			var ids []string
			for _, v := range sliceVal(m, "variants") {
				if vm, ok := v.(map[string]any); ok {
					if id := strVal(vm, "id"); id != "" {
						ids = append(ids, id)
					}
				} else if id, ok := v.(string); ok && id != "" {
					ids = append(ids, id)
				}
			}
			if len(ids) > 0 {
				variants = ids
			}
		}
	}
	models := []map[string]any{{
		"id": "deepseek-v4.1-flash", "name": "DeepSeek Flash", "enabled": true, "variants": variants,
	}}
	provider := map[string]any{
		"id": "opencode-go", "name": "OpenCode Go", "configured": true,
		"bridgeProvider": "opencode-go", "quota": quotaBlock("opencode-go"),
		"models": models,
	}
	payload := map[string]any{
		"ok":        true,
		"providers": []map[string]any{provider},
		"default":   map[string]any{"provider": "opencode-go", "model": "deepseek-v4.1-flash"},
	}
	gateway.OK(w, payload)
}
