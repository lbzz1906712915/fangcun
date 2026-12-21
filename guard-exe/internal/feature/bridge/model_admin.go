package bridge

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

// 模型库管理（旧 /api/v1/models/toggle|upsert|remove）与修复接口。
// 默认清单仍由 modelsPayload 的四组默认模型构成，改动以叠加层落盘到 state/model-overrides.json。

type modelOverride struct {
	Enabled       *bool          `json:"enabled,omitempty"`
	Name          *string        `json:"name,omitempty"`
	ContextWindow *int           `json:"contextWindow,omitempty"`
	MaxTokens     *int           `json:"maxTokens,omitempty"`
	Removed       bool           `json:"removed,omitempty"`
	Added         bool           `json:"added,omitempty"`
	Extra         map[string]any `json:"extra,omitempty"`
}

type modelOverridesFile struct {
	Providers map[string]map[string]*modelOverride `json:"providers"`
}

var modelAdminMu sync.Mutex

func (s *Service) modelOverridesPath() string {
	return filepath.Join(s.paths.StateDir, "model-overrides.json")
}

func (s *Service) loadModelOverrides() *modelOverridesFile {
	doc := &modelOverridesFile{Providers: map[string]map[string]*modelOverride{}}
	if err := kernel.ReadJSON(s.modelOverridesPath(), doc); err != nil || doc.Providers == nil {
		doc.Providers = map[string]map[string]*modelOverride{}
	}
	return doc
}

func (s *Service) saveModelOverrides(doc *modelOverridesFile) error {
	return kernel.WriteJSONAtomic(s.modelOverridesPath(), doc, 0o600)
}

func (s *Service) overrideFor(doc *modelOverridesFile, provider, model string, create bool) *modelOverride {
	pm := doc.Providers[provider]
	if pm == nil {
		if !create {
			return nil
		}
		pm = map[string]*modelOverride{}
		doc.Providers[provider] = pm
	}
	ov := pm[model]
	if ov == nil && create {
		ov = &modelOverride{}
		pm[model] = ov
	}
	return ov
}

func deleteOverride(doc *modelOverridesFile, provider, model string) {
	if pm := doc.Providers[provider]; pm != nil {
		delete(pm, model)
		if len(pm) == 0 {
			delete(doc.Providers, provider)
		}
	}
}

func copyMap(src map[string]any) map[string]any {
	out := make(map[string]any, len(src))
	for k, v := range src {
		out[k] = v
	}
	return out
}

func (s *Service) applyModelOverrides(payload map[string]any) {
	doc := s.loadModelOverrides()
	providers, _ := payload["providers"].([]map[string]any)
	seenProvider := map[string]bool{}
	for _, p := range providers {
		pid, _ := p["id"].(string)
		seenProvider[pid] = true
		models, _ := p["models"].([]map[string]any)
		pm := doc.Providers[pid]
		if pm != nil {
			byID := map[string]map[string]any{}
			for _, m := range models {
				if mid, _ := m["id"].(string); mid != "" {
					byID[mid] = m
				}
			}
			// 新增的模型按键排序追加，保证多次读取顺序稳定
			addedIDs := make([]string, 0)
			for mid, ov := range pm {
				if ov == nil {
					continue
				}
				if m := byID[mid]; m != nil {
					if ov.Removed {
						continue
					}
					applyOverrideToModel(m, ov)
				} else if ov.Added && !ov.Removed {
					addedIDs = append(addedIDs, mid)
				}
			}
			sort.Strings(addedIDs)
			filtered := make([]map[string]any, 0, len(models)+len(addedIDs))
			for _, m := range models {
				mid, _ := m["id"].(string)
				if ov := pm[mid]; ov != nil && ov.Removed {
					continue
				}
				filtered = append(filtered, m)
			}
			for _, mid := range addedIDs {
				ov := pm[mid]
				m := map[string]any{"id": mid, "name": mid, "enabled": true, "variants": []string{}}
				applyOverrideToModel(m, ov)
				filtered = append(filtered, m)
			}
			p["models"] = filtered
		}
	}
	// 允许给白名单里的历史供应商新建分组（例如 upsert deepseek-official）
	extraPids := make([]string, 0)
	for pid, pm := range doc.Providers {
		if seenProvider[pid] {
			continue
		}
		hasAdded := false
		for _, ov := range pm {
			if ov != nil && ov.Added && !ov.Removed {
				hasAdded = true
				break
			}
		}
		if hasAdded {
			extraPids = append(extraPids, pid)
		}
	}
	sort.Strings(extraPids)
	for _, pid := range extraPids {
		pm := doc.Providers[pid]
		mids := make([]string, 0)
		for mid, ov := range pm {
			if ov != nil && ov.Added && !ov.Removed {
				mids = append(mids, mid)
			}
		}
		sort.Strings(mids)
		models := make([]map[string]any, 0, len(mids))
		for _, mid := range mids {
			m := map[string]any{"id": mid, "name": mid, "enabled": true, "variants": []string{}}
			applyOverrideToModel(m, pm[mid])
			models = append(models, m)
		}
		providers = append(providers, map[string]any{
			"id": pid, "name": knownProviderName(pid), "configured": true,
			"source": "library", "models": models,
		})
	}
	payload["providers"] = providers
}

func applyOverrideToModel(m map[string]any, ov *modelOverride) {
	if ov == nil {
		return
	}
	if ov.Name != nil && *ov.Name != "" {
		m["name"] = *ov.Name
	}
	if ov.Enabled != nil {
		m["enabled"] = *ov.Enabled
	}
	if ov.ContextWindow != nil {
		m["contextWindow"] = *ov.ContextWindow
	}
	if ov.MaxTokens != nil {
		m["maxTokens"] = *ov.MaxTokens
	}
	for k, v := range ov.Extra {
		m[k] = v
	}
}

func knownProviderName(pid string) string {
	switch pid {
	case "deepseek-official":
		return "DeepSeek"
	case "opencode-zen":
		return "OpenCode"
	case "cmd":
		return "Command Code"
	case "tokenhub":
		return "TokenHub"
	}
	return pid
}

func (s *Service) knownProvider(pid string) bool {
	switch pid {
	case "opengo-deepseek", "opencode-free", "cmd", "tokenhub", "deepseek-official", "opencode-zen":
		return true
	}
	return false
}

func providerInPayload(payload map[string]any, provider string) bool {
	providers, _ := payload["providers"].([]map[string]any)
	for _, p := range providers {
		if pid, _ := p["id"].(string); pid == provider {
			return true
		}
	}
	return false
}

func findProviderModel(payload map[string]any, provider, model string) (map[string]any, map[string]any, bool) {
	providers, _ := payload["providers"].([]map[string]any)
	for _, p := range providers {
		if pid, _ := p["id"].(string); pid != provider {
			continue
		}
		models, _ := p["models"].([]map[string]any)
		for _, m := range models {
			if mid, _ := m["id"].(string); mid == model {
				return p, m, true
			}
		}
		return p, nil, false
	}
	return nil, nil, false
}

func providerHasOtherEnabled(provider map[string]any, except string) bool {
	models, _ := provider["models"].([]map[string]any)
	for _, m := range models {
		mid, _ := m["id"].(string)
		if mid == except {
			continue
		}
		if en, ok := m["enabled"].(bool); !ok || en {
			return true
		}
	}
	return false
}

func modelBool(v any) (bool, bool) {
	b, ok := v.(bool)
	return b, ok
}

func modelPositiveInt(v any) (int, bool) {
	f, ok := v.(float64)
	if !ok || f <= 0 || f != float64(int(f)) {
		return 0, false
	}
	return int(f), true
}

func decodeModelBody(w http.ResponseWriter, r *http.Request, requireJSON bool) (map[string]any, bool) {
	var body map[string]any
	dec := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20))
	if err := dec.Decode(&body); err != nil || body == nil {
		if requireJSON {
			gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON")
			return nil, false
		}
		return nil, false
	}
	return body, true
}

func (s *Service) handleModelsToggle(w http.ResponseWriter, r *http.Request) {
	modelAdminMu.Lock()
	defer modelAdminMu.Unlock()
	body, ok := decodeModelBody(w, r, true)
	if !ok {
		return
	}
	provider, _ := body["provider"].(string)
	model, _ := body["model"].(string)
	enabled, enOK := modelBool(body["enabled"])
	if strings.TrimSpace(provider) == "" || strings.TrimSpace(model) == "" || !enOK {
		gateway.Fail(w, http.StatusConflict, "conflict", `请求体需为 {"provider":"...","model":"...","enabled":true|false}`)
		return
	}
	provider = strings.TrimSpace(provider)
	model = strings.TrimSpace(model)
	payload := s.modelsPayload()
	p, m, found := findProviderModel(payload, provider, model)
	if p == nil || !found {
		msg := fmt.Sprintf("当前配置中没有模型：%s；新增模型请用 upsert 带上名称与参数", model)
		if p == nil {
			msg = "未知或未配置的供应商：" + provider
		}
		gateway.Fail(w, http.StatusConflict, "conflict", msg)
		return
	}
	if !enabled {
		cur, _ := m["enabled"].(bool)
		if cur && !providerHasOtherEnabled(p, model) {
			gateway.Fail(w, http.StatusConflict, "conflict", "每个供应商至少保留一个启用模型，不能全部关闭")
			return
		}
	}
	doc := s.loadModelOverrides()
	ov := s.overrideFor(doc, provider, model, true)
	ov.Enabled = &enabled
	ov.Removed = false
	if err := s.saveModelOverrides(doc); err != nil {
		gateway.Fail(w, http.StatusBadGateway, "models-unavailable", err.Error())
		return
	}
	gateway.OK(w, s.modelsPayload())
}

func (s *Service) handleModelsUpsert(w http.ResponseWriter, r *http.Request) {
	modelAdminMu.Lock()
	defer modelAdminMu.Unlock()
	body, ok := decodeModelBody(w, r, true)
	if !ok {
		return
	}
	provider, _ := body["provider"].(string)
	model, _ := body["model"].(string)
	if strings.TrimSpace(provider) == "" || strings.TrimSpace(model) == "" {
		gateway.Fail(w, http.StatusConflict, "conflict", "请求体需含 provider 与 model；可选 name/contextWindow/maxTokens/enabled")
		return
	}
	provider = strings.TrimSpace(provider)
	model = strings.TrimSpace(model)
	payload := s.modelsPayload()
	if !s.knownProvider(provider) && !providerInPayload(payload, provider) {
		gateway.Fail(w, http.StatusConflict, "conflict", "未知或未配置的供应商："+provider)
		return
	}
	var name *string
	if v, exists := body["name"]; exists && v != nil {
		s, ok := v.(string)
		if !ok || strings.TrimSpace(s) == "" {
			gateway.Fail(w, http.StatusConflict, "conflict", "name 必须是非空字符串")
			return
		}
		name = &s
	}
	var cw, mt *int
	if v, exists := body["contextWindow"]; exists && v != nil {
		n, ok := modelPositiveInt(v)
		if !ok {
			gateway.Fail(w, http.StatusConflict, "conflict", "contextWindow 必须是正整数")
			return
		}
		cw = &n
	}
	if v, exists := body["maxTokens"]; exists && v != nil {
		n, ok := modelPositiveInt(v)
		if !ok {
			gateway.Fail(w, http.StatusConflict, "conflict", "maxTokens 必须是正整数")
			return
		}
		mt = &n
	}
	var enabledPtr *bool
	if v, exists := body["enabled"]; exists && v != nil {
		b, ok := modelBool(v)
		if !ok {
			gateway.Fail(w, http.StatusConflict, "conflict", "enabled 必须是布尔值")
			return
		}
		enabledPtr = &b
	}
	p, m, exists := findProviderModel(payload, provider, model)
	if exists && enabledPtr != nil && !*enabledPtr {
		cur, _ := m["enabled"].(bool)
		if cur && p != nil && !providerHasOtherEnabled(p, model) {
			gateway.Fail(w, http.StatusConflict, "conflict", "每个供应商至少保留一个启用模型，不能全部关闭")
			return
		}
	}
	if !exists && enabledPtr != nil && !*enabledPtr {
		gateway.Fail(w, http.StatusConflict, "conflict", "新增模型不能直接是关闭状态")
		return
	}
	doc := s.loadModelOverrides()
	ov := s.overrideFor(doc, provider, model, true)
	wasRemoved := ov.Removed
	ov.Removed = false
	if !exists && !wasRemoved {
		// 全新模型：新增记录默认启用
		ov.Added = true
		if name == nil {
			n := model
			name = &n
		}
	}
	if !exists && wasRemoved && ov.Added {
		// 之前由 upsert 加入后又被删除的模型，重新加回
	}
	if name != nil {
		ov.Name = name
	}
	if cw != nil {
		ov.ContextWindow = cw
	}
	if mt != nil {
		ov.MaxTokens = mt
	}
	if enabledPtr != nil {
		ov.Enabled = enabledPtr
	} else if !exists && !wasRemoved {
		en := true
		ov.Enabled = &en
	}
	if err := s.saveModelOverrides(doc); err != nil {
		gateway.Fail(w, http.StatusBadGateway, "models-unavailable", err.Error())
		return
	}
	gateway.OK(w, s.modelsPayload())
}

func (s *Service) handleModelsRemove(w http.ResponseWriter, r *http.Request) {
	modelAdminMu.Lock()
	defer modelAdminMu.Unlock()
	body, ok := decodeModelBody(w, r, true)
	if !ok {
		return
	}
	provider, _ := body["provider"].(string)
	model, _ := body["model"].(string)
	if strings.TrimSpace(provider) == "" || strings.TrimSpace(model) == "" {
		gateway.Fail(w, http.StatusConflict, "conflict", `请求体需为 {"provider":"...","model":"..."}`)
		return
	}
	provider = strings.TrimSpace(provider)
	model = strings.TrimSpace(model)
	payload := s.modelsPayload()
	p, m, exists := findProviderModel(payload, provider, model)
	if p == nil {
		gateway.Fail(w, http.StatusConflict, "conflict", "未知或未配置的供应商："+provider)
		return
	}
	if !exists {
		gateway.Fail(w, http.StatusConflict, "conflict", "模型库里没有这个模型："+model)
		return
	}
	if en, _ := m["enabled"].(bool); en && !providerHasOtherEnabled(p, model) {
		gateway.Fail(w, http.StatusConflict, "conflict", "每个供应商至少保留一个启用模型，不能全部关闭")
		return
	}
	doc := s.loadModelOverrides()
	ov := s.overrideFor(doc, provider, model, true)
	ov.Removed = true
	if err := s.saveModelOverrides(doc); err != nil {
		gateway.Fail(w, http.StatusBadGateway, "models-unavailable", err.Error())
		return
	}
	gateway.OK(w, s.modelsPayload())
}

// ---------- 模型运行时体检 / 连接修复 ----------

func (s *Service) handleRepairModels(w http.ResponseWriter, _ *http.Request) {
	payload := s.modelsPayload()
	providers, _ := payload["providers"].([]map[string]any)
	flat := make([]map[string]any, 0)
	for _, p := range providers {
		pid, _ := p["id"].(string)
		pname, _ := p["name"].(string)
		models, _ := p["models"].([]map[string]any)
		for _, m := range models {
			item := copyMap(m)
			item["provider"] = pid
			item["providerName"] = pname
			flat = append(flat, item)
		}
	}
	gateway.OK(w, map[string]any{"models": flat, "providers": providers})
}

const repairDiagnosis = "你是连接修复助手。请立即自我诊断当前守护程序与各受管服务的连接：检查服务可达性、" +
	"模型配置和必要的本地服务状态；发现问题后执行安全、可逆的最小修复。不要只给建议，完成检查后返回：" +
	"诊断结果、执行过的修复、仍需用户处理的事项。不要删除用户数据或修改凭据。"

func (s *Service) opencodeBin() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_OPENCODE_BIN")); v != "" {
		return v
	}
	var doc struct {
		Items []struct {
			ID             string `json:"id"`
			CurrentVersion string `json:"currentVersion"`
		} `json:"items"`
	}
	if kernel.ReadJSON(filepath.Join(s.paths.StateDir, "envs.json"), &doc) == nil {
		for _, it := range doc.Items {
			if it.ID != "opencode" || it.CurrentVersion == "" {
				continue
			}
			p := filepath.Join(s.paths.RuntimeDir, "opencode", it.CurrentVersion, "bin", "opencode")
			if _, err := os.Stat(p); err == nil {
				return p
			}
		}
	}
	root := filepath.Join(s.paths.RuntimeDir, "opencode")
	entries, _ := os.ReadDir(root)
	var dirs []string
	for _, e := range entries {
		if e.IsDir() {
			dirs = append(dirs, e.Name())
		}
	}
	sort.Sort(sort.Reverse(sort.StringSlice(dirs)))
	for _, d := range dirs {
		p := filepath.Join(root, d, "bin", "opencode")
		if _, err := os.Stat(p); err == nil {
			return p
		}
	}
	if p, err := exec.LookPath("opencode"); err == nil {
		return p
	}
	return ""
}

func mergedOSEnv(overrides map[string]string) []string {
	merged := map[string]string{}
	for _, kv := range os.Environ() {
		if i := strings.IndexByte(kv, '='); i > 0 {
			merged[kv[:i]] = kv[i+1:]
		}
	}
	for k, v := range overrides {
		merged[k] = v
	}
	out := make([]string, 0, len(merged))
	for k, v := range merged {
		out = append(out, k+"="+v)
	}
	sort.Strings(out)
	return out
}

func tailRunes(s string, n int) string {
	s = strings.TrimSpace(s)
	r := []rune(s)
	if len(r) <= n {
		return s
	}
	return string(r[len(r)-n:])
}

func (s *Service) handleRepairRun(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 1<<20)).Decode(&body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "请求体要是一段 JSON，可选 model")
		return
	}
	model := ""
	if v, exists := body["model"]; exists && v != nil {
		str, ok := v.(string)
		if !ok {
			gateway.Fail(w, http.StatusBadRequest, "bad-request", "model 必须是字符串")
			return
		}
		model = strings.TrimSpace(str)
	}
	bin := s.opencodeBin()
	if bin == "" {
		gateway.WriteJSON(w, http.StatusOK, map[string]any{
			"ok": false, "via": "bridge", "error": "bridge-unavailable", "message": "OpenCode 可执行文件不存在",
		})
		return
	}
	args := []string{"run", repairDiagnosis}
	if model != "" {
		provider, mid := "", model
		if i := strings.IndexByte(model, '/'); i > 0 {
			provider, mid = model[:i], model[i+1:]
		}
		if provider == "" {
			s.mu.RLock()
			provider = s.sel.Provider
			s.mu.RUnlock()
		}
		engineProvider := phoneProviderToEngine(provider)
		if engineProvider == "" {
			engineProvider = "opencode-go"
		}
		args = append(args, "-m", engineProvider+"/"+mid)
	}
	overrides := map[string]string{}
	for k, v := range OpenCodeEnv(s.paths, s.password) {
		overrides[k] = v
	}
	home, _ := os.UserHomeDir()
	cwd := filepath.Join(home, "Project", "agents", "opencode")
	ctx, cancel := context.WithTimeout(r.Context(), 180*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, bin, args...)
	cmd.Env = mergedOSEnv(overrides)
	if st, err := os.Stat(cwd); err == nil && st.IsDir() {
		cmd.Dir = cwd
	}
	out, err := cmd.CombinedOutput()
	if err != nil {
		msg := tailRunes(string(out), 2000)
		code := "bridge-failed"
		var startErr *exec.Error
		if errors.As(err, &startErr) || errors.Is(err, os.ErrNotExist) {
			code = "bridge-unavailable"
		}
		if msg == "" {
			msg = err.Error()
		}
		gateway.WriteJSON(w, http.StatusOK, map[string]any{
			"ok": false, "via": "bridge", "error": code, "message": msg,
		})
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "via": "bridge", "message": "Bridge（OpenCode）已完成自诊断与修复",
		"output": tailRunes(string(out), 8000), "model": model,
	})
}
