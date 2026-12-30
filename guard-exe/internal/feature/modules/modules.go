// Package modules 功能模块表与模块包管理器：内置能力随底座提供，可装卸包作为独立进程托管。
package modules

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

// Definition 是一个功能模块的唯一声明；Package 为 true 的是可装卸独立包，其余为内置能力。
type Definition struct {
	ID          string
	Name        string
	Description string
	Required    bool
	Default     bool
	Editions    []string
	Platforms   []string
	Runtimes    []string
	ExtraSize   func() int64
	Package     bool
	Mount       func(*gateway.Gateway)
}

type Module struct {
	ID              string `json:"id"`
	Name            string `json:"name"`
	Description     string `json:"description"`
	Required        bool   `json:"required"`
	Enabled         bool   `json:"enabled"`
	Installable     bool   `json:"installable"`
	SizeBytes       int64  `json:"sizeBytes"`
	Version         string `json:"version,omitempty"`
	LatestVersion   string `json:"latestVersion,omitempty"`
	UpdateAvailable bool   `json:"updateAvailable"`
	Status          string `json:"status,omitempty"`
	Error           string `json:"error,omitempty"`
}

var (
	ErrNotFound = errors.New("没有这个功能模块")
	ErrRequired = errors.New("内置能力不能卸载")
	ErrBusy     = errors.New("模块正在安装中")
)

type Service struct {
	mu       sync.RWMutex
	edition  string
	platform string
	defs     []Definition
	bus      *kernel.Bus
	pkg      *Manager
}

func New(defs []Definition, edition, platform string, bus *kernel.Bus) *Service {
	return &Service{defs: defs, edition: edition, platform: platform, bus: bus}
}

// SetPackageOptions 注入包管理器运行所需目录、更新通道与受管运行时回调。
func (s *Service) SetPackageOptions(opts PackageOptions) *Manager {
	opts.OnChange = func(id string) {
		if s.bus != nil {
			s.bus.Publish("modules.changed", map[string]any{"id": id})
		}
	}
	m := NewManager(opts)
	s.mu.Lock()
	s.pkg = m
	s.mu.Unlock()
	return m
}

func (s *Service) manager() *Manager {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.pkg
}

func matchList(list []string, value string) bool {
	if len(list) == 0 {
		return true
	}
	for _, v := range list {
		if v == value {
			return true
		}
	}
	return false
}

func (s *Service) available(d Definition) bool {
	return matchList(d.Editions, s.edition) && matchList(d.Platforms, s.platform)
}

func (s *Service) viewLocked(d Definition) Module {
	if d.Package {
		return s.packageView(d)
	}
	return Module{
		ID: d.ID, Name: d.Name, Description: d.Description,
		Required: d.Required, Enabled: true, Installable: false, Status: "ready",
	}
}

func (s *Service) packageView(d Definition) Module {
	m := Module{
		ID: d.ID, Name: d.Name, Description: d.Description,
		Required: false, Installable: true,
	}
	pkg := s.manager()
	if pkg == nil {
		m.Status = "off"
		return m
	}
	inst, installed := pkg.Installed(d.ID)
	installing := pkg.Installing(d.ID)
	lastErr := pkg.LastError(d.ID)
	latest := pkg.IndexVersion(d.ID)
	m.Version = latest
	m.LatestVersion = latest
	if installed {
		m.SizeBytes = pkg.InstalledSize(d.ID)
		if inst.Version != "" {
			m.Version = inst.Version
		}
		if latest != "" && compareVersions(m.Version, latest) < 0 {
			m.UpdateAvailable = true
		}
	} else {
		m.SizeBytes = pkg.IndexSize(d.ID)
	}
	switch {
	case installing:
		m.Enabled = true
		m.Status = "installing"
	case lastErr != "":
		m.Enabled = installed
		m.Status = "failed"
		m.Error = lastErr
	case installed:
		m.Enabled = true
		if pkg.Missing(d.ID) {
			m.Status = "missing"
		} else {
			m.Status = "ready"
		}
	default:
		m.Status = "off"
	}
	return m
}

// RefreshIndex 在模块列表刷新前拉取更新通道索引，用于未安装包展示真实包大小。
func (s *Service) RefreshIndex(maxAge, timeout time.Duration) error {
	if pkg := s.manager(); pkg != nil {
		return pkg.RefreshIndex(maxAge, timeout)
	}
	return nil
}

func (s *Service) List() []Module {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]Module, 0, len(s.defs))
	for _, d := range s.defs {
		if !s.available(d) {
			continue
		}
		out = append(out, s.viewLocked(d))
	}
	return out
}

// RuntimeGate 判断受管运行时是否允许出现在环境管理并下载：所属包未安装或内置模块不可用时拒绝。
func (s *Service) RuntimeGate(runtimeID string) error {
	s.mu.RLock()
	defer s.mu.RUnlock()
	pkg := s.pkg
	for _, d := range s.defs {
		owns := false
		for _, id := range d.Runtimes {
			if id == runtimeID {
				owns = true
				break
			}
		}
		if !owns {
			continue
		}
		if !s.available(d) {
			return fmt.Errorf("当前设备不提供功能模块「%s」", d.Name)
		}
		if d.Package {
			if pkg != nil && (pkg.Installing(d.ID) || func() bool { _, ok := pkg.Installed(d.ID); return ok }()) {
				return nil
			}
			return fmt.Errorf("功能模块「%s」未安装", d.Name)
		}
		if d.Required {
			return nil
		}
		return nil
	}
	return nil
}

func (s *Service) SetEnabled(id string, enabled bool) (Module, error) {
	s.mu.Lock()
	var def Definition
	found := false
	for _, d := range s.defs {
		if d.ID == id && s.available(d) {
			def, found = d, true
			break
		}
	}
	pkg := s.pkg
	s.mu.Unlock()
	if !found {
		return Module{}, ErrNotFound
	}
	if !def.Package {
		return Module{}, ErrRequired
	}
	if pkg == nil {
		return Module{}, errors.New("模块包管理器未初始化")
	}
	if enabled {
		_, installed := pkg.Installed(id)
		if installed && pkg.LastError(id) == "" && !pkg.Installing(id) {
			return s.moduleView(id), nil
		}
		pkg.startInstallAsync(id)
	} else {
		if pkg.Installing(id) {
			return Module{}, ErrBusy
		}
		if err := pkg.uninstall(id); err != nil {
			pkg.SetError(id, err)
			return Module{}, err
		}
	}
	if s.bus != nil {
		s.bus.Publish("modules.changed", map[string]any{"id": id, "enabled": enabled})
	}
	return s.moduleView(id), nil
}

func (s *Service) moduleView(id string) Module {
	s.mu.RLock()
	defer s.mu.RUnlock()
	for _, d := range s.defs {
		if d.ID == id && s.available(d) {
			return s.viewLocked(d)
		}
	}
	return Module{ID: id}
}

// Mount 把内置能力挂到网关，独立包的路由前缀由包管理器在进程就绪后挂载。
func (s *Service) Mount(gw *gateway.Gateway) {
	for _, d := range s.defs {
		if !s.available(d) || d.ID == "modules" || d.Package {
			continue
		}
		if d.Mount != nil {
			d.Mount(gw.WithModule(d.ID))
		}
	}
	s.Register(gw.WithModule("modules"))
	if pkg := s.manager(); pkg != nil {
		pkg.SetGateway(gw)
		pkg.StartInstalled()
	}
}

func (s *Service) Stop() {
	if pkg := s.manager(); pkg != nil {
		pkg.StopAll()
	}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/modules", "本机功能模块清单与加载状态", s.handleList)
	g.PUT("/api/v1/modules/{id}", "安装或卸载模块包（安装走下载校验解压并启动，卸载停进程删注册删目录）", s.handleSet)
	g.POST("/api/v1/modules/{id}/update", "下载校验并替换模块包到最新版本，只重启该模块进程", s.handleUpdate)
	g.POST("/api/v1/modules/published", "本机发布模块包后刷新索引并分发给子机", s.handlePublished)
	g.POST("/api/v1/modules/apply", "接收主机推送的模块索引并自动更新", s.handleApplyIndex)
	g.GET("/api/v1/modules/events", "模块安装与更新事件流", s.handleEvents)
}

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	list := s.List()
	gateway.OK(w, map[string]any{
		"modules": list, "count": len(list),
		"edition": s.edition, "platform": s.platform,
	})
}

func (s *Service) handlePublished(w http.ResponseWriter, r *http.Request) {
	pkg := s.manager()
	if pkg == nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "modules-unavailable", "模块包管理器未初始化")
		return
	}
	if err := s.RefreshIndex(0, 15*time.Second); err != nil {
		pkg.logf("发布模块后刷新索引失败: %v", err)
	}
	idx, ok := pkg.SnapshotIndex()
	if !ok {
		gateway.Fail(w, http.StatusBadGateway, "index-unavailable", "没有可用的模块索引")
		return
	}
	if s.bus != nil {
		s.bus.Publish("modules.index", map[string]any{"updated": idx.Updated})
	}
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
		defer cancel()
		pkg.distributeIndex(ctx, idx)
	}()
	gateway.OK(w, map[string]any{"started": true, "packages": len(idx.Packages), "updated": idx.Updated})
}

func (s *Service) handleApplyIndex(w http.ResponseWriter, r *http.Request) {
	var idx PackageIndex
	if err := gateway.DecodeJSON(r, &idx); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	if s.manager() == nil {
		gateway.Fail(w, http.StatusServiceUnavailable, "modules-unavailable", "模块包管理器未初始化")
		return
	}
	if err := s.manager().ApplyIndex(idx); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-index", err.Error())
		return
	}
	if s.bus != nil {
		s.bus.Publish("modules.index", map[string]any{"updated": idx.Updated})
	}
	gateway.OK(w, map[string]any{"applied": true, "packages": len(idx.Packages)})
}

func (s *Service) handleEvents(w http.ResponseWriter, r *http.Request) {
	flusher, ok := w.(http.Flusher)
	if !ok {
		gateway.Fail(w, http.StatusInternalServerError, "stream-unsupported", "streaming unsupported")
		return
	}
	w.Header().Set("Content-Type", "text/event-stream; charset=utf-8")
	w.Header().Set("Cache-Control", "no-cache")
	w.Header().Set("Connection", "keep-alive")
	w.WriteHeader(http.StatusOK)
	_, _ = fmt.Fprint(w, ": ok\n\n")
	flusher.Flush()

	events := make(chan map[string]any, 32)
	emit := func(kind string, payload any) {
		select {
		case events <- map[string]any{"type": kind, "payload": payload}:
		default:
		}
	}
	var unsubs []func()
	if s.bus != nil {
		unsubs = append(unsubs, s.bus.Subscribe("modules.changed", func(ev kernel.Event) { emit("modules.changed", ev.Payload) }))
		unsubs = append(unsubs, s.bus.Subscribe("modules.index", func(ev kernel.Event) { emit("modules.index", ev.Payload) }))
	}
	defer func() {
		for _, fn := range unsubs {
			fn()
		}
	}()
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for {
		select {
		case <-r.Context().Done():
			return
		case ev := <-events:
			raw, _ := json.Marshal(ev)
			_, _ = fmt.Fprintf(w, "data: %s\n\n", raw)
			flusher.Flush()
		case <-ticker.C:
			_, _ = fmt.Fprint(w, ": ping\n\n")
			flusher.Flush()
		}
	}
}

// Update 把已安装模块包替换为更新通道最新版本；未安装模块不能走更新，应先安装。
func (s *Service) Update(id string) (Module, error) {
	s.mu.RLock()
	def, found := Definition{}, false
	for _, d := range s.defs {
		if d.ID == id && s.available(d) {
			def, found = d, true
			break
		}
	}
	pkg := s.pkg
	s.mu.RUnlock()
	if !found {
		return Module{}, ErrNotFound
	}
	if !def.Package {
		return Module{}, ErrRequired
	}
	if pkg == nil {
		return Module{}, errors.New("模块包管理器未初始化")
	}
	if _, installed := pkg.Installed(id); !installed {
		return Module{}, errors.New("模块尚未安装")
	}
	if pkg.Installing(id) {
		return s.moduleView(id), nil
	}
	pkg.startInstallAsync(id)
	return s.moduleView(id), nil
}

func (s *Service) handleUpdate(w http.ResponseWriter, r *http.Request) {
	m, err := s.Update(gateway.Param(r, "id"))
	switch {
	case errors.Is(err, ErrNotFound):
		gateway.Fail(w, http.StatusNotFound, "not-found", err.Error())
	case errors.Is(err, ErrRequired):
		gateway.Fail(w, http.StatusBadRequest, "module-required", err.Error())
	case err != nil:
		gateway.Fail(w, http.StatusInternalServerError, "update-failed", err.Error())
	default:
		gateway.OK(w, map[string]any{"module": m})
	}
}

func (s *Service) handleSet(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Enabled *bool `json:"enabled"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil || body.Enabled == nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", "enabled 必填")
		return
	}
	m, err := s.SetEnabled(gateway.Param(r, "id"), *body.Enabled)
	switch {
	case errors.Is(err, ErrNotFound):
		gateway.Fail(w, http.StatusNotFound, "not-found", err.Error())
	case errors.Is(err, ErrRequired):
		gateway.Fail(w, http.StatusBadRequest, "module-required", err.Error())
	case errors.Is(err, ErrBusy):
		gateway.Fail(w, http.StatusConflict, "module-busy", err.Error())
	case err != nil:
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
	default:
		gateway.OK(w, map[string]any{"module": m})
	}
}
