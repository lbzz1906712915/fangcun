package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/feature/bridge"
	"fangcun-guard/internal/feature/distill"
	"fangcun-guard/internal/kernel"
)

// keepaliveProbe 是方寸 App 会直接调用的一条只读接口；巡检只用 GET，不触发 AI 或写操作。
type keepaliveProbe struct {
	path    string
	label   string
	timeout time.Duration
	check   func(map[string]any) string
}

func keepaliveString(v any) string {
	if s, ok := v.(string); ok {
		return strings.TrimSpace(s)
	}
	return ""
}

func keepaliveOK(doc map[string]any) string {
	if v, ok := doc["ok"].(bool); ok && !v {
		return "回包 ok=false"
	}
	return ""
}

func keepaliveArray(doc map[string]any, key string) string {
	if _, ok := doc[key].([]any); !ok {
		return key + " 缺失"
	}
	return ""
}

func keepaliveJSON(ctx context.Context, url string, timeout time.Duration) (map[string]any, error) {
	cctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodGet, url, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("Accept", "application/json")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return nil, err
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		text := strings.TrimSpace(string(raw))
		if len([]rune(text)) > 140 {
			text = string([]rune(text)[:140]) + "…"
		}
		if text == "" {
			return nil, fmt.Errorf("HTTP %d", resp.StatusCode)
		}
		return nil, fmt.Errorf("HTTP %d: %s", resp.StatusCode, text)
	}
	var doc map[string]any
	if err := json.Unmarshal(raw, &doc); err != nil {
		return nil, fmt.Errorf("回包不是 JSON: %v", err)
	}
	return doc, nil
}

func keepaliveAppProbes() []keepaliveProbe {
	arrayCheck := func(key string) func(map[string]any) string {
		return func(doc map[string]any) string {
			if msg := keepaliveOK(doc); msg != "" {
				return msg
			}
			return keepaliveArray(doc, key)
		}
	}
	return []keepaliveProbe{
		{path: "/health", label: "后端健康", timeout: 4 * time.Second, check: func(doc map[string]any) string {
			if status := keepaliveString(doc["status"]); status != "ok" {
				return "status=" + status
			}
			return ""
		}},
		{path: "/api/v1/snapshot", label: "运行快照", timeout: 8 * time.Second, check: func(doc map[string]any) string {
			if msg := keepaliveOK(doc); msg != "" {
				return msg
			}
			if _, ok := doc["services"].(map[string]any); !ok {
				return "services 缺失"
			}
			return ""
		}},
		{path: "/api/v1/models", label: "模型清单", timeout: 20 * time.Second, check: func(doc map[string]any) string {
			if msg := keepaliveOK(doc); msg != "" {
				return msg
			}
			if msg := keepaliveArray(doc, "providers"); msg != "" {
				return msg
			}
			if providers, _ := doc["providers"].([]any); len(providers) == 0 {
				return "providers 为空"
			}
			if _, ok := doc["default"].(map[string]any); !ok {
				return "default 缺失"
			}
			return ""
		}},
		{path: "/api/v1/bridge/model", label: "模型选择", timeout: 5 * time.Second, check: func(doc map[string]any) string {
			if msg := keepaliveOK(doc); msg != "" {
				return msg
			}
			if _, ok := doc["selection"].(map[string]any); !ok {
				return "selection 缺失"
			}
			return ""
		}},
		{path: "/api/v1/bridge/sessions?limit=1", label: "会话列表", timeout: 8 * time.Second, check: func(doc map[string]any) string {
			if msg := keepaliveOK(doc); msg != "" {
				return msg
			}
			if e := keepaliveString(doc["error"]); e != "" {
				return e
			}
			if _, ok := doc["sessions"].([]any); !ok {
				return "sessions 缺失"
			}
			return ""
		}},
		{path: "/api/v1/chat/snapshot", label: "聊天状态", timeout: 6 * time.Second, check: func(doc map[string]any) string {
			if msg := keepaliveOK(doc); msg != "" {
				return msg
			}
			if _, ok := doc["sessions"].([]any); !ok {
				return "sessions 缺失"
			}
			if _, ok := doc["contractVersion"]; !ok {
				return "contractVersion 缺失"
			}
			return ""
		}},
		{path: "/api/v1/units?kind=task", label: "定时任务", timeout: 8 * time.Second, check: arrayCheck("units")},
		{path: "/api/v1/skills", label: "技能", timeout: 8 * time.Second, check: arrayCheck("groups")},
		{path: "/api/v1/rules", label: "规则", timeout: 8 * time.Second, check: arrayCheck("rules")},
		{path: "/api/v1/files?path=~/Project/.tmp", label: "文件", timeout: 8 * time.Second, check: arrayCheck("entries")},
		{path: "/api/v1/memory?kind=index", label: "记忆", timeout: 8 * time.Second, check: arrayCheck("docs")},
		{path: "/api/v1/tools", label: "工具", timeout: 8 * time.Second, check: arrayCheck("tools")},
		{path: "/api/v1/asr/hotwords", label: "语音热词", timeout: 6 * time.Second, check: func(doc map[string]any) string {
			if _, ok := doc["hotwords"].([]any); !ok {
				return "hotwords 缺失"
			}
			return ""
		}},
	}
}

func keepaliveCheckRoutes(ctx context.Context, base string) []string {
	doc, err := keepaliveJSON(ctx, base+"/api/v1/discovery", 6*time.Second)
	if err != nil {
		return []string{"地址发现：" + err.Error()}
	}
	if msg := keepaliveOK(doc); msg != "" {
		return []string{"地址发现：" + msg}
	}
	services, _ := doc["services"].(map[string]any)
	gateway, _ := services["daemon-gateway"].(map[string]any)
	routes, _ := gateway["routes"].([]any)
	if len(routes) == 0 {
		return []string{"地址发现：没有可用入口"}
	}
	var issues []string
	for _, raw := range routes {
		route, _ := raw.(map[string]any)
		name := keepaliveString(route["name"])
		if name == "" {
			name = "入口"
		}
		baseURL := keepaliveString(route["baseUrl"])
		if baseURL == "" {
			issues = append(issues, "入口 "+name+" 缺少 baseUrl")
			continue
		}
		healthURL := strings.TrimRight(baseURL, "/") + "/health"
		hdoc, err := keepaliveJSON(ctx, healthURL, 5*time.Second)
		if err != nil {
			issues = append(issues, "入口 "+name+" 不可达："+err.Error())
			continue
		}
		if status := keepaliveString(hdoc["status"]); status != "ok" {
			issues = append(issues, "入口 "+name+" 健康检查异常")
		}
	}
	return issues
}

func keepaliveCheckApp(ctx context.Context, port int, bridgeSvc *bridge.Service) []string {
	var issues []string
	if bridgeSvc == nil {
		issues = append(issues, "Bridge 服务未接入")
	} else {
		if err := bridgeSvc.CheckOpenCode(); err != nil {
			issues = append(issues, "OpenCode："+err.Error())
		}
		if err := bridgeSvc.CheckChatStream(); err != nil {
			issues = append(issues, "OpenCode 事件流："+err.Error())
		}
	}
	base := fmt.Sprintf("http://127.0.0.1:%d", port)
	for _, probe := range keepaliveAppProbes() {
		doc, err := keepaliveJSON(ctx, base+probe.path, probe.timeout)
		if err != nil {
			issues = append(issues, probe.label+"："+err.Error())
			continue
		}
		if msg := probe.check(doc); msg != "" {
			issues = append(issues, probe.label+"："+msg)
		}
	}
	issues = append(issues, keepaliveCheckRoutes(ctx, base)...)
	return issues
}

func reportKeepaliveToAI(ctx context.Context, bridgeSvc *bridge.Service, logger *kernel.Logger, paths kernel.Paths, port int, issues []string) string {
	if bridgeSvc == nil {
		return "AI 报告失败：Bridge 未接入"
	}
	lines := make([]string, 0, len(issues))
	for _, issue := range issues {
		lines = append(lines, "- "+issue)
	}
	home, _ := os.UserHomeDir()
	sourceDir := filepath.Join(home, "Project", "fangcun", "guard-exe")
	prompt := fmt.Sprintf("[自动巡检报修] 定时任务 android_keepalive 于 %s 检测到方寸 App 依赖链路异常：\n%s\n\n"+
		"请直接排查并修复，不要询问用户，不要改动无关代码；保留正在运行的会话与数据。\n"+
		"后端日志：%s\nOpenCode 日志：%s\n隧道日志：%s\n源码目录：%s\n"+
		"修完调用 POST http://127.0.0.1:%d/api/v1/units/android_keepalive/actions/run 复验，完成后用一句话汇报原因与修复内容。",
		time.Now().Format("2006-01-02 15:04:05"), strings.Join(lines, "\n"),
		filepath.Join(paths.LogsDir, "backend.log"), filepath.Join(paths.LogsDir, "opencode-serve.log"),
		filepath.Join(paths.LogsDir, "tunnel.log"), sourceDir, port)
	for _, spec := range distill.DefaultModels() {
		provider, model, _ := strings.Cut(spec, "/")
		if strings.TrimSpace(provider) == "" || strings.TrimSpace(model) == "" {
			continue
		}
		if ctx.Err() != nil {
			break
		}
		sid, err := bridgeSvc.OpenDedicatedSession(prompt, provider, model)
		if err == nil && sid != "" {
			if logger != nil {
				logger.Printf("android_keepalive 已报告 AI 修复：会话 %s（%s）", sid, spec)
			}
			return "已报告 AI 修复（会话 " + sid + "）"
		}
		if logger != nil {
			logger.Printf("android_keepalive 报告 AI 失败（%s）：%v", spec, err)
		}
	}
	return "AI 报告失败"
}
