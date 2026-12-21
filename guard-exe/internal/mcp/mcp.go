package mcp

import (
	"bufio"
	"bytes"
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

type toolDef struct {
	Name        string         `json:"name"`
	Description string         `json:"description"`
	InputSchema map[string]any `json:"inputSchema,omitempty"`
}

// Serve bridges MCP stdio calls to the local backend HTTP tool surface.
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
				"serverInfo":      map[string]any{"name": "fangcun-backend", "version": "0.1.0"},
			}))
		case "notifications/initialized":
		case "ping":
			write(result(req.ID, map[string]any{}))
		case "tools/list":
			tools, err := fetchTools(client, base)
			if err != nil {
				write(rpcErr(req.ID, -32603, err.Error()))
				continue
			}
			write(result(req.ID, map[string]any{"tools": tools}))
		case "tools/call":
			var p struct {
				Name      string         `json:"name"`
				Arguments map[string]any `json:"arguments"`
			}
			_ = json.Unmarshal(req.Params, &p)
			text, isErr := callTool(client, base, p.Name, p.Arguments)
			write(result(req.ID, map[string]any{
				"content": []map[string]any{{"type": "text", "text": text}},
				"isError": isErr,
			}))
		default:
			if req.ID != nil {
				write(rpcErr(req.ID, -32601, "method not found: "+req.Method))
			}
		}
	}
	return sc.Err()
}

func fetchTools(client *http.Client, base string) ([]toolDef, error) {
	resp, err := client.Get(base + "/api/v1/tools")
	if err != nil {
		return nil, fmt.Errorf("连不上方寸: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("方寸返回 HTTP %d", resp.StatusCode)
	}
	var doc struct {
		Tools []struct {
			ID          string         `json:"id"`
			Name        string         `json:"name"`
			Description string         `json:"description"`
			InputSchema map[string]any `json:"inputSchema"`
		} `json:"tools"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&doc); err != nil {
		return nil, err
	}
	out := make([]toolDef, 0, len(doc.Tools))
	for _, t := range doc.Tools {
		schema := t.InputSchema
		if schema == nil {
			schema = map[string]any{"type": "object", "properties": map[string]any{}}
		}
		out = append(out, toolDef{Name: t.ID, Description: t.Description, InputSchema: schema})
	}
	return out, nil
}

func callTool(client *http.Client, base, name string, args map[string]any) (string, bool) {
	body, _ := json.Marshal(map[string]any{"arguments": args})
	resp, err := client.Post(base+"/api/v1/tools/"+url.PathEscape(name)+"/call", "application/json", bytes.NewReader(body))
	if err != nil {
		return "连不上方寸: " + err.Error(), true
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if resp.StatusCode >= 400 {
		return fmt.Sprintf("HTTP %d: %s", resp.StatusCode, string(raw)), true
	}
	return string(raw), false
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
