package modules

import (
	"context"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

// PackageOptions 是包管理器运行时需要的目录、更新通道与受管运行时回调。
type PackageOptions struct {
	ModulesDir     string
	UpdateDir      string
	LogsDir        string
	StateDir       string
	DataDir        string
	RuntimeDir     string
	BaseURL        func() string
	LocalBaseURL   string
	Logger         *kernel.Logger
	InstallRuntime func(runtimeID string) error
	RemoveRuntime  func(runtimeID string) error
	RuntimeBin     func(runtimeID string) (string, bool)
	PeerBases      func(ctx context.Context) ([]string, error)
	PeerToken      func(ctx context.Context, base string) string
	OnChange       func(id string)
	ControlPort    int
}

type managedProc struct {
	mu       sync.Mutex
	cmd      *exec.Cmd
	port     int
	token    string
	prefixes []string
	logFile  *os.File
	stopCh   chan struct{}
	doneCh   chan struct{}
	stopped  bool
}

// Manager 负责模块包下载、校验、解压、注册表、进程托管、路由反代与卸载。
type Manager struct {
	mu         sync.Mutex
	opts       PackageOptions
	registry   map[string]InstalledPackage
	procs      map[string]*managedProc
	starting   map[string]bool
	installing map[string]bool
	lastErr    map[string]string
	index      *PackageIndex
	indexAt    time.Time
	gw         *gateway.Gateway
	stopped    bool
	client     *http.Client
}

func NewManager(opts PackageOptions) *Manager {
	m := &Manager{
		opts:       opts,
		registry:   map[string]InstalledPackage{},
		procs:      map[string]*managedProc{},
		starting:   map[string]bool{},
		installing: map[string]bool{},
		lastErr:    map[string]string{},
		client:     &http.Client{Timeout: 10 * time.Minute},
	}
	_ = os.MkdirAll(opts.ModulesDir, 0o755)
	m.loadRegistry()
	m.loadIndexCache()
	return m
}

func (m *Manager) registryPath() string {
	return filepath.Join(m.opts.ModulesDir, "registry.json")
}

func (m *Manager) indexPath() string {
	return filepath.Join(m.opts.StateDir, "module-index.json")
}

func (m *Manager) logf(format string, args ...any) {
	if m.opts.Logger != nil {
		m.opts.Logger.Printf(format, args...)
	}
}

func (m *Manager) loadRegistry() {
	var doc registryDoc
	if err := readJSON(m.registryPath(), &doc); err != nil {
		return
	}
	if doc.Packages != nil {
		m.registry = doc.Packages
	}
}

func (m *Manager) saveRegistryLocked() error {
	doc := registryDoc{SchemaVersion: 1, Packages: m.registry}
	return writeJSONAtomic(m.registryPath(), doc, 0o600)
}

func (m *Manager) loadIndexCache() {
	var idx PackageIndex
	if err := readJSON(m.indexPath(), &idx); err != nil {
		return
	}
	m.index = &idx
	if st, err := os.Stat(m.indexPath()); err == nil {
		m.indexAt = st.ModTime()
	}
}

func (m *Manager) baseURL() string {
	if m.opts.BaseURL == nil {
		return ""
	}
	return strings.TrimRight(strings.TrimSpace(m.opts.BaseURL()), "/")
}

func (m *Manager) SetGateway(gw *gateway.Gateway) {
	m.mu.Lock()
	m.gw = gw
	m.mu.Unlock()
}

func (m *Manager) Installed(id string) (InstalledPackage, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	inst, ok := m.registry[id]
	return inst, ok
}

func (m *Manager) Installing(id string) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.installing[id]
}

func (m *Manager) LastError(id string) string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.lastErr[id]
}

func (m *Manager) Dir(id string) string {
	return filepath.Join(m.opts.ModulesDir, id)
}

func (m *Manager) InstalledSize(id string) int64 {
	m.mu.Lock()
	inst, ok := m.registry[id]
	m.mu.Unlock()
	if !ok {
		return 0
	}
	if size := dirSize(m.Dir(id)); size > 0 {
		return size
	}
	return inst.SizeBytes
}

func (m *Manager) Missing(id string) bool {
	m.mu.Lock()
	inst, ok := m.registry[id]
	m.mu.Unlock()
	if !ok {
		return false
	}
	_, err := os.Stat(filepath.Join(inst.Dir, filepath.FromSlash(inst.Entry)))
	return err != nil
}

func (m *Manager) InstalledVersion(id string) string {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.registry[id].Version
}

func (m *Manager) IndexSize(id string) int64 {
	m.mu.Lock()
	idx := m.index
	m.mu.Unlock()
	if idx == nil {
		return 0
	}
	for _, p := range idx.Packages {
		if p.ID != id {
			continue
		}
		if b, _, err := pickBuild(p); err == nil {
			return b.Size
		}
	}
	return 0
}

func (m *Manager) IndexVersion(id string) string {
	m.mu.Lock()
	idx := m.index
	m.mu.Unlock()
	if idx == nil {
		return ""
	}
	for _, p := range idx.Packages {
		if p.ID == id {
			return p.Version
		}
	}
	return ""
}

func (m *Manager) indexFresh(maxAge time.Duration) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.index != nil && time.Since(m.indexAt) <= maxAge
}

func (m *Manager) SetError(id string, err error) {
	m.mu.Lock()
	if err != nil {
		m.lastErr[id] = err.Error()
	} else {
		delete(m.lastErr, id)
	}
	m.mu.Unlock()
}
