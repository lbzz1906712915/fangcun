package devices

import (
	"errors"
	"net/http"
	"strings"
	"time"

	"fangcun-guard/internal/catalog"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Device struct {
	ID           string   `json:"id"`
	Name         string   `json:"name,omitempty"`
	Role         string   `json:"role,omitempty"`
	Platform     string   `json:"platform,omitempty"`
	ADBTransport string   `json:"adbTransport,omitempty"`
	Model        string   `json:"model,omitempty"`
	Token        string   `json:"token,omitempty"`
	Enabled      bool     `json:"enabled"`
	Tags         []string `json:"tags,omitempty"`
	Notes        string   `json:"notes,omitempty"`
	UpdatedAt    string   `json:"updatedAt,omitempty"`
}

type view struct {
	ID           string   `json:"id"`
	Name         string   `json:"name,omitempty"`
	Role         string   `json:"role,omitempty"`
	Platform     string   `json:"platform,omitempty"`
	ADBTransport string   `json:"adbTransport,omitempty"`
	Model        string   `json:"model,omitempty"`
	TokenSet     bool     `json:"tokenSet"`
	Enabled      bool     `json:"enabled"`
	Tags         []string `json:"tags,omitempty"`
	Notes        string   `json:"notes,omitempty"`
	UpdatedAt    string   `json:"updatedAt,omitempty"`
}

type Service struct {
	store *catalog.File[Device]
	bus   *kernel.Bus
}

func validate(d Device) error {
	if strings.TrimSpace(d.ID) == "" {
		return errors.New("设备 id 不能为空")
	}
	if strings.ContainsAny(d.ID, " \t\r\n/\\") {
		return errors.New("设备 id 不能包含空白或斜杠")
	}
	return nil
}

func New(path string, bus *kernel.Bus) (*Service, error) {
	store, err := catalog.Open(path, 1, []Device{}, func(d Device) string { return d.ID }, validate)
	if err != nil {
		return nil, err
	}
	return &Service{store: store, bus: bus}, nil
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/devices", "设备身份登记表", s.handleList)
	g.GET("/api/v1/devices/{id}", "读取单个设备", s.handleGet)
	g.POST("/api/v1/devices", "新增或修改设备（含 X-Device-ID 令牌）", s.handleUpsert)
	g.DELETE("/api/v1/devices/{id}", "删除设备", s.handleDelete)
}

func (s *Service) mask(d Device) view {
	return view{
		ID: d.ID, Name: d.Name, Role: d.Role, Platform: d.Platform,
		ADBTransport: d.ADBTransport, Model: d.Model, TokenSet: d.Token != "",
		Enabled: d.Enabled, Tags: d.Tags, Notes: d.Notes, UpdatedAt: d.UpdatedAt,
	}
}

func (s *Service) ListViews() []view {
	items := s.store.List()
	out := make([]view, 0, len(items))
	for _, it := range items {
		out = append(out, s.mask(it))
	}
	return out
}

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	out := s.ListViews()
	gateway.OK(w, map[string]any{"devices": out, "count": len(out)})
}

func (s *Service) handleGet(w http.ResponseWriter, r *http.Request) {
	d, ok := s.store.Get(gateway.Param(r, "id"))
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个设备")
		return
	}
	gateway.OK(w, map[string]any{"device": s.mask(d)})
}

func (s *Service) handleUpsert(w http.ResponseWriter, r *http.Request) {
	var in Device
	if err := gateway.DecodeJSON(r, &in); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	in.ID = strings.TrimSpace(in.ID)
	if in.ID == "" {
		gateway.Fail(w, http.StatusBadRequest, "invalid-device", "设备 id 不能为空")
		return
	}
	if old, ok := s.store.Get(in.ID); ok {
		// Empty token on edit keeps the stored secret; explicit replacement is sent as plaintext once.
		if in.Token == "" {
			in.Token = old.Token
		}
	}
	in.Token = strings.TrimSpace(in.Token)
	in.UpdatedAt = time.Now().Format(time.RFC3339)
	if err := s.store.Upsert(in); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-device", err.Error())
		return
	}
	s.bus.Publish("devices.changed", map[string]any{"id": in.ID})
	gateway.OK(w, map[string]any{"device": s.mask(in)})
}

func (s *Service) handleDelete(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	removed, err := s.store.Delete(id)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
		return
	}
	if !removed {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个设备")
		return
	}
	s.bus.Publish("devices.changed", map[string]any{"id": id})
	gateway.OK(w, map[string]any{"id": id})
}

func (s *Service) Count() int { return len(s.store.List()) }

// LookupToken is the single auth lookup used by the gateway; list changes take
// effect immediately because the catalog is the live source of truth.
func (s *Service) LookupToken(token string) (Device, bool) {
	token = strings.TrimSpace(token)
	if token == "" {
		return Device{}, false
	}
	for _, d := range s.store.List() {
		if d.Enabled && d.Token != "" && d.Token == token {
			return d, true
		}
	}
	return Device{}, false
}
