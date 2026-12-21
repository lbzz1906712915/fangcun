package mcp

import (
	"bufio"
	"bytes"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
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

func DefaultBase() string {
	if v := strings.TrimRight(os.Getenv("FANGCUN_BASE_URL"), "/"); v != "" {
		return v
	}
	port := os.Getenv("FANGCUN_PORT")
	if port == "" {
		port = "8888"
	}
	return "http://127.0.0.1:" + port
}

var memoryWriteSchema = map[string]any{
	"type": "object",
	"properties": map[string]any{
		"file":           map[string]any{"type": "string", "description": "记忆根相对 .md 路径"},
		"description":    map[string]any{"type": "string", "description": "一句话摘要"},
		"body":           map[string]any{"type": "string", "description": "正文 Markdown"},
		"type":           map[string]any{"type": "string", "enum": []string{"feedback", "project", "reference", "user", "note"}},
		"name":           map[string]any{"type": "string"},
		"scope":          map[string]any{"type": "string"},
		"aliases":        map[string]any{"type": "string"},
		"mode":           map[string]any{"type": "string", "enum": []string{"upsert", "append", "meta", "retire"}},
		"layer":          map[string]any{"type": "string", "enum": []string{"core", "active", "archive"}},
		"label":          map[string]any{"type": "string"},
		"lenient":        map[string]any{"type": "boolean"},
		"allowDuplicate": map[string]any{"type": "boolean"},
		"section":        map[string]any{"type": "string"},
		"related":        map[string]any{"type": "string"},
	},
	"required": []string{"file"},
}

func listTools() []map[string]any {
	return []map[string]any{{
		"name":        "guard",
		"description": "op=能力 id，args=参数，*=必填；常驻只有 memory.write：写记忆（自动 frontmatter、README 登记、查重与校验）。参数见 GET /help?module=记忆。",
		"inputSchema": map[string]any{
			"type": "object",
			"properties": map[string]any{
				"op":   map[string]any{"type": "string", "description": "能力 id：memory.write"},
				"args": memoryWriteSchema,
			},
			"required": []any{"op"},
		},
	}}
}

func callMemoryWrite(client *http.Client, base string, args map[string]any) (string, bool) {
	raw, _ := json.Marshal(args)
	resp, err := client.Post(base+"/v1/memory/write", "application/json", bytes.NewReader(raw))
	if err != nil {
		return `{"ok":false,"error":"连不上方寸: ` + err.Error() + `"}`, true
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if resp.StatusCode >= 400 {
		return string(body), true
	}
	var doc map[string]any
	if json.Unmarshal(body, &doc) == nil {
		if ok, _ := doc["ok"].(bool); !ok {
			return string(body), true
		}
	}
	return string(body), false
}

func Serve(base string, in io.Reader, out io.Writer) error {
	base = strings.TrimRight(base, "/")
	client := &http.Client{Timeout: 60 * time.Second}
	write := func(v any) {
		raw, _ := json.Marshal(v)
		_, _ = out.Write(append(raw, '\n'))
	}
	result := func(id, res any) map[string]any {
		return map[string]any{"jsonrpc": "2.0", "id": id, "result": res}
	}
	rpcErr := func(id any, code int, msg string) map[string]any {
		return map[string]any{"jsonrpc": "2.0", "id": id, "error": map[string]any{"code": code, "message": msg}}
	}
	sc := bufio.NewScanner(in)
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
			write(result(req.ID, map[string]any{
				"protocolVersion": "2024-11-05",
				"capabilities":    map[string]any{"tools": map[string]any{}},
				"serverInfo":      map[string]any{"name": "guard-mcp-hub", "version": "0.1.0"},
			}))
		case "notifications/initialized", "notifications/cancelled":
		case "ping":
			write(result(req.ID, map[string]any{}))
		case "tools/list":
			write(result(req.ID, map[string]any{"tools": listTools()}))
		case "tools/call":
			var p struct {
				Name      string         `json:"name"`
				Arguments map[string]any `json:"arguments"`
			}
			_ = json.Unmarshal(req.Params, &p)
			args := map[string]any{}
			for k, v := range p.Arguments {
				args[k] = v
			}
			op := ""
			if p.Name == "guard" || p.Name == "guard_hub" {
				op, _ = args["op"].(string)
				if nested, ok := args["args"].(map[string]any); ok {
					merged := map[string]any{}
					for k, v := range nested {
						merged[k] = v
					}
					for k, v := range args {
						if k != "op" && k != "args" {
							merged[k] = v
						}
					}
					args = merged
				}
			} else if p.Name == "guard_memory_write" {
				op = "memory.write"
			} else {
				write(result(req.ID, map[string]any{"content": []any{map[string]any{"type": "text", "text": "未知工具: " + p.Name}}, "isError": true}))
				continue
			}
			if op != "memory.write" {
				write(result(req.ID, map[string]any{"content": []any{map[string]any{"type": "text", "text": fmt.Sprintf("未知能力: %s（常驻只有 memory.write）", op)}}, "isError": true}))
				continue
			}
			text, isErr := callMemoryWrite(client, base, args)
			write(result(req.ID, map[string]any{"content": []any{map[string]any{"type": "text", "text": text}}, "isError": isErr}))
		default:
			if req.ID != nil {
				write(rpcErr(req.ID, -32601, "method not found: "+req.Method))
			}
		}
	}
	return sc.Err()
}
