package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"strings"
	"time"
)

type rpcRequest struct {
	JSONRPC string          `json:"jsonrpc"`
	ID      any             `json:"id,omitempty"`
	Method  string          `json:"method"`
	Params  json.RawMessage `json:"params,omitempty"`
}

func mcpWrite(v any) {
	raw, _ := json.Marshal(v)
	_, _ = os.Stdout.Write(append(raw, '\n'))
}

func mcpResult(id any, result any) map[string]any {
	return map[string]any{"jsonrpc": "2.0", "id": id, "result": result}
}

func mcpError(id any, code int, msg string) map[string]any {
	return map[string]any{"jsonrpc": "2.0", "id": id, "error": map[string]any{"code": code, "message": msg}}
}

func macRequest(method, path string, body []byte) (int, []byte, error) {
	user := loadConfig()
	base := strings.TrimRight(user.MacBase, "/")
	if base == "" {
		base = defaultMacBase
	}
	u := base + path
	var rd io.Reader
	if body != nil {
		rd = strings.NewReader(string(body))
	}
	req, err := http.NewRequest(method, u, rd)
	if err != nil {
		return 0, nil, err
	}
	req.Header.Set("X-Device-ID", user.DeviceID)
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	resp, err := (&http.Client{Timeout: 20 * time.Second}).Do(req)
	if err != nil {
		return 0, nil, err
	}
	defer resp.Body.Close()
	data, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	return resp.StatusCode, data, nil
}

func mcpToolList() []map[string]any {
	return []map[string]any{
		{
			"name":        "memory_search",
			"description": "搜索 Mac 方寸守护隧道里的长期记忆库（关键词匹配，只读）。",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"query": map[string]any{"type": "string", "description": "检索词，支持空格分词 AND"},
					"limit": map[string]any{"type": "integer", "description": "最多返回几条，1-20，默认 5"},
				},
				"required": []string{"query"},
			},
		},
		{
			"name":        "memory_extract",
			"description": "从 Mac 隧道提取指定会话的干净正文/归档摘要，供记忆提炼使用。",
			"inputSchema": map[string]any{
				"type": "object",
				"properties": map[string]any{
					"sessionId":   map[string]any{"type": "string", "description": "要提取的 OpenCode 会话 id"},
					"maxMessages": map[string]any{"type": "integer", "description": "最多取多少条，默认 200"},
				},
				"required": []string{"sessionId"},
			},
		},
	}
}

func mcpCallTool(name string, args map[string]any) map[string]any {
	textResult := func(text string, isErr bool) map[string]any {
		return map[string]any{
			"content": []map[string]any{{"type": "text", "text": text}},
			"isError": isErr,
		}
	}
	switch name {
	case "memory_search":
		q := strings.TrimSpace(fmt.Sprint(args["query"]))
		if q == "" {
			return textResult("query 不能为空", true)
		}
		limit := 5
		if v, ok := args["limit"].(float64); ok && v > 0 {
			limit = int(v)
			if limit > 20 {
				limit = 20
			}
		}
		params := url.Values{}
		params.Set("kind", "search")
		params.Set("q", q)
		params.Set("limit", fmt.Sprintf("%d", limit))
		code, raw, err := macRequest("GET", "/api/v1/memory?"+params.Encode(), nil)
		if err != nil {
			return textResult("连不上 Mac 隧道: "+err.Error(), true)
		}
		if code != 200 {
			return textResult(fmt.Sprintf("Mac 返回 %d: %s", code, string(raw)), true)
		}
		return textResult(string(raw), false)
	case "memory_extract":
		sid := strings.TrimSpace(fmt.Sprint(args["sessionId"]))
		if sid == "" {
			return textResult("sessionId 不能为空", true)
		}
		maxMsgs := 200
		if v, ok := args["maxMessages"].(float64); ok && v > 0 {
			maxMsgs = int(v)
		}
		params := url.Values{}
		params.Set("sessionId", sid)
		params.Set("maxMessages", fmt.Sprintf("%d", maxMsgs))
		code, raw, err := macRequest("GET", "/v1/opencode/session/digest?"+params.Encode(), nil)
		if err != nil {
			return textResult("连不上 Mac 隧道: "+err.Error(), true)
		}
		if code != 200 {
			return textResult(fmt.Sprintf("Mac 返回 %d: %s", code, string(raw)), true)
		}
		return textResult(string(raw), false)
	}
	return textResult("未知工具: "+name, true)
}

func runMCPMemory() int {
	sc := bufio.NewScanner(os.Stdin)
	sc.Buffer(make([]byte, 0, 64*1024), 8*1024*1024)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" {
			continue
		}
		var req rpcRequest
		if json.Unmarshal([]byte(line), &req) != nil {
			continue
		}
		switch req.Method {
		case "initialize":
			mcpWrite(mcpResult(req.ID, map[string]any{
				"protocolVersion": "2024-11-05",
				"capabilities":    map[string]any{"tools": map[string]any{}},
				"serverInfo":      map[string]any{"name": "fangcun-memory", "version": appVersion},
			}))
		case "notifications/initialized":
			// no response
		case "ping":
			mcpWrite(mcpResult(req.ID, map[string]any{}))
		case "tools/list":
			mcpWrite(mcpResult(req.ID, map[string]any{"tools": mcpToolList()}))
		case "tools/call":
			var p struct {
				Name      string         `json:"name"`
				Arguments map[string]any `json:"arguments"`
			}
			_ = json.Unmarshal(req.Params, &p)
			mcpWrite(mcpResult(req.ID, mcpCallTool(p.Name, p.Arguments)))
		default:
			if req.ID != nil {
				mcpWrite(mcpError(req.ID, -32601, "method not found: "+req.Method))
			}
		}
	}
	return 0
}
