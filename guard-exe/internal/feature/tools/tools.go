package tools

import (
	"context"
	"errors"
	"net/http"
	"sync"

	"fangcun-guard/internal/gateway"
)

type Tool struct {
	ID          string         `json:"id"`
	Name        string         `json:"name"`
	Description string         `json:"description"`
	Source      string         `json:"source"`
	InputSchema map[string]any `json:"inputSchema,omitempty"`
	Count       *int           `json:"count,omitempty"`
}

type Handler func(ctx context.Context, args map[string]any) (any, error)

type Registry struct {
	mu       sync.RWMutex
	order    []string
	defs     map[string]Tool
	handlers map[string]Handler
	counters map[string]func() int
}

func New() *Registry {
	return &Registry{defs: map[string]Tool{}, handlers: map[string]Handler{}, counters: map[string]func() int{}}
}

func (r *Registry) SetCounter(id string, fn func() int) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.counters[id] = fn
}

func (r *Registry) Register(t Tool, fn Handler) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if _, exists := r.defs[t.ID]; !exists {
		r.order = append(r.order, t.ID)
	}
	if t.Source == "" {
		t.Source = "builtin"
	}
	r.defs[t.ID] = t
	r.handlers[t.ID] = fn
}

func (r *Registry) List() []Tool {
	r.mu.RLock()
	order := append([]string(nil), r.order...)
	defs := make(map[string]Tool, len(r.defs))
	for k, v := range r.defs {
		defs[k] = v
	}
	counters := make(map[string]func() int, len(r.counters))
	for k, v := range r.counters {
		counters[k] = v
	}
	r.mu.RUnlock()
	out := make([]Tool, 0, len(order))
	for _, id := range order {
		t := defs[id]
		t.Count = nil
		if fn := counters[id]; fn != nil {
			n := fn()
			t.Count = &n
		}
		out = append(out, t)
	}
	return out
}

func (r *Registry) Call(ctx context.Context, id string, args map[string]any) (any, error) {
	r.mu.RLock()
	fn := r.handlers[id]
	r.mu.RUnlock()
	if fn == nil {
		return nil, errors.New("没有这个工具: " + id)
	}
	if args == nil {
		args = map[string]any{}
	}
	return fn(ctx, args)
}

func (r *Registry) RegisterHTTP(g *gateway.Gateway) {
	g.GET("/api/v1/tools", "本机工具能力清单", r.handleList)
	g.POST("/api/v1/tools/{id}/call", "调用本机工具", r.handleCall)
}

func (r *Registry) handleList(w http.ResponseWriter, _ *http.Request) {
	items := r.List()
	gateway.OK(w, map[string]any{"tools": items, "count": len(items)})
}

func (r *Registry) handleCall(w http.ResponseWriter, req *http.Request) {
	var body struct {
		Arguments map[string]any `json:"arguments"`
		Args      map[string]any `json:"args"`
	}
	_ = gateway.DecodeJSON(req, &body)
	args := body.Arguments
	if args == nil {
		args = body.Args
	}
	res, err := r.Call(req.Context(), gateway.Param(req, "id"), args)
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "tool-failed", err.Error())
		return
	}
	gateway.OK(w, map[string]any{"id": gateway.Param(req, "id"), "result": res})
}
