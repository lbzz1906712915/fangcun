package bridge

import (
	"net/http"
	"os"
	"strings"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/vault"
)

func quotaEnvOr(key, fallback string) string {
	if v := strings.TrimSpace(os.Getenv(key)); v != "" {
		return v
	}
	return fallback
}

// quotaBlock 是模型配置列表里各分组自带的额度直连参数：App 拿到后直接请求各家供应商，不再另查凭据接口。
func quotaBlock(id string) map[string]any {
	var base string
	switch id {
	case "deepseek":
		base = "https://api.deepseek.com"
	case "opencode-go":
		base = "https://opencode.ai"
	case "cmd":
		base = quotaEnvOr("GUARD_CMD_API_BASE", "https://api.commandcode.ai")
	case "tokenhub":
		base = quotaEnvOr("GUARD_TOKENHUB_API_BASE", "https://tokenhub.cash")
	default:
		return nil
	}
	key := vault.ProviderAPIKey(id)
	return map[string]any{"id": id, "base": base, "apiKey": key, "configured": key != ""}
}

// handleCuratedModels 保持手机端认识的模型分组口径；只摆 Mac 白名单里的四个默认模型。
func (s *Service) handleCuratedModels(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, s.modelsPayload())
}

// modelsPayload 在四个默认分组上叠加模型库开关/增删（state/model-overrides.json）。
func (s *Service) modelsPayload() map[string]any {
	_ = s.ensureReady()
	variants := map[string][]string{}
	code, raw, err := s.call(http.MethodGet, "/api/model", nil, 15*time.Second)
	if err == nil && code == http.StatusOK {
		for _, item := range sliceVal(unwrapData(raw)) {
			m, ok := item.(map[string]any)
			if !ok {
				continue
			}
			pid, mid := strVal(m, "providerID"), strVal(m, "modelID", "id")
			if pid == "" || mid == "" {
				continue
			}
			ids := []string{}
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
				variants[pid+"/"+mid] = ids
			}
		}
	}
	variantsFor := func(key string, fallback []string) []string {
		if v := variants[key]; len(v) > 0 {
			return v
		}
		return fallback
	}
	row := func(id, name string, variants []string) map[string]any {
		return map[string]any{"id": id, "name": name, "enabled": true, "variants": variants}
	}
	providers := []map[string]any{
		{
			"id": "opengo-deepseek", "name": "OpenCode Go · DeepSeek", "configured": true,
			"bridgeProvider": "opencode-go", "source": "opengo", "group": "DeepSeek",
			"quota": quotaBlock("opencode-go"),
			"models": []map[string]any{
				row("deepseek-v4.1-flash", "Flash",
					variantsFor("opencode-go/deepseek-v4.1-flash", []string{"low", "high", "max"})),
			},
		},
		{
			"id": "opencode-free", "name": "Free", "configured": true,
			"bridgeProvider": "opencode", "source": "opencode", "group": "Free",
			"models": []map[string]any{
				row("deepseek-v4.1-flash-free", "Flash Free",
					variantsFor("opencode/deepseek-v4.1-flash-free", []string{"low", "high", "max"})),
			},
		},
		{
			"id": "cmd", "name": "Command Code", "configured": true, "source": "library",
			"quota": quotaBlock("cmd"),
			"models": []map[string]any{
				row("deepseek/deepseek-v4.1-flash", "Flash", []string{"low", "medium", "high"}),
			},
		},
		{
			"id": "tokenhub", "name": "TokenHub", "configured": true, "source": "library",
			"quota": quotaBlock("tokenhub"),
			"models": []map[string]any{
				row("MiniMax-M4", "M4", []string{"low", "medium", "high"}),
			},
		},
	}
	payload := map[string]any{
		"providers": providers,
		"default":   map[string]any{"provider": "opengo-deepseek", "model": "deepseek-v4.1-flash"},
	}
	s.applyModelOverrides(payload)
	return payload
}

// phoneProviderToEngine 把手机端模型库/分组 id 翻成 OpenCode 侧 provider id。
func phoneProviderToEngine(provider string) string {
	switch {
	case len(provider) > len("opengo-") && provider[:len("opengo-")] == "opengo-":
		return "opencode-go"
	case provider == "opencode-free":
		return "opencode"
	case provider == "deepseek-official":
		return "deepseek"
	default:
		return provider
	}
}

func normalizePromptModel(provider, model, variant string) (string, map[string]any) {
	engineProvider := phoneProviderToEngine(provider)
	ref := map[string]any{"providerID": engineProvider, "id": model}
	if variant != "" {
		ref["variant"] = variant
	}
	return engineProvider, ref
}
