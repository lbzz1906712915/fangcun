package updates

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

type Release struct {
	Project     string `json:"project"`
	Name        string `json:"name"`
	Platform    string `json:"platform"`
	Edition     string `json:"edition"`
	VersionName string `json:"versionName"`
	Size        int64  `json:"size"`
	SHA256      string `json:"sha256"`
	URL         string `json:"url"`
	DownloadURL string `json:"downloadUrl"`
	PublishedAt string `json:"publishedAt"`
}

type manifest struct {
	Items []Release `json:"items"`
}

type Service struct {
	base      func() string
	project   func() string
	paths     kernel.Paths
	log       *kernel.Logger
	client    *http.Client
	restart   func()
	mu        sync.Mutex
	cacheTime time.Time
	cacheBody map[string]any
}

// SetRestart 注入优雅重启入口：先把响应写完，再由主进程停监听、排空请求并退出。
func (s *Service) SetRestart(fn func()) { s.restart = fn }

func New(base func() string, project func() string, paths kernel.Paths, log *kernel.Logger) *Service {
	return &Service{
		base: base, project: project, paths: paths, log: log,
		client: &http.Client{Timeout: 8 * time.Second},
	}
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/update", "检查方寸更新", s.handleCheck)
	g.POST("/api/v1/update/check", "立即重新检查更新", s.handleCheck)
	g.POST("/api/v1/update/apply", "下载校验并热更新方寸二进制", s.handleApply)
}

func (s *Service) handleCheck(w http.ResponseWriter, r *http.Request) {
	force := r.Method == http.MethodPost
	gateway.OK(w, s.Check(force))
}

func (s *Service) Check(force bool) map[string]any {
	s.mu.Lock()
	if !force && s.cacheBody != nil && time.Since(s.cacheTime) < 5*time.Minute {
		out := cloneMap(s.cacheBody)
		s.mu.Unlock()
		return out
	}
	s.mu.Unlock()

	out := s.fetch()
	s.mu.Lock()
	s.cacheBody = out
	s.cacheTime = time.Now()
	s.mu.Unlock()
	return cloneMap(out)
}

func cloneMap(in map[string]any) map[string]any {
	out := make(map[string]any, len(in))
	for k, v := range in {
		out[k] = v
	}
	return out
}

func (s *Service) fetch() map[string]any {
	base := strings.TrimRight(strings.TrimSpace(s.base()), "/")
	project := strings.TrimSpace(s.project())
	out := map[string]any{
		"supported":       true,
		"currentVersion":  kernel.Version,
		"latestVersion":   kernel.Version,
		"updateAvailable": false,
		"phase":           "idle",
		"message":         "",
		"checkedAt":       time.Now().UTC().Format(time.RFC3339),
		"source":          base + "/dl/versions.json",
		"auto":            true,
	}
	if base == "" {
		out["message"] = "未配置更新通道地址"
		return out
	}
	u := base + "/dl/versions.json"
	resp, err := s.client.Get(u)
	if err != nil {
		out["message"] = "检查更新失败: " + err.Error()
		return out
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		out["message"] = fmt.Sprintf("检查更新失败: HTTP %d", resp.StatusCode)
		return out
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		out["message"] = "检查更新失败: " + err.Error()
		return out
	}
	var doc manifest
	if err := json.Unmarshal(raw, &doc); err != nil {
		out["message"] = "检查更新失败: 清单解析错误 " + err.Error()
		return out
	}
	var found *Release
	for i := range doc.Items {
		if doc.Items[i].Project == project {
			found = &doc.Items[i]
			break
		}
	}
	if found == nil {
		out["message"] = "清单里没有项目 " + project
		return out
	}
	rel := *found
	if rel.URL == "" {
		rel.URL = rel.DownloadURL
	}
	resolved, err := resolve(base, rel.URL)
	if err != nil {
		out["message"] = "检查更新失败: " + err.Error()
		return out
	}
	rel.URL = resolved
	out["latestVersion"] = rel.VersionName
	out["size"] = rel.Size
	out["sha256"] = rel.SHA256
	out["url"] = rel.URL
	out["publishedAt"] = rel.PublishedAt
	out["project"] = rel.Project
	if rel.VersionName != "" && compareVersions(kernel.Version, rel.VersionName) < 0 {
		out["updateAvailable"] = true
		out["message"] = fmt.Sprintf("发现新版本 %s（当前 %s）", rel.VersionName, kernel.Version)
	}
	return out
}

func resolve(base, rel string) (string, error) {
	rel = strings.TrimSpace(rel)
	if rel == "" {
		return "", fmt.Errorf("更新条目没有下载地址")
	}
	ru, err := url.Parse(rel)
	if err != nil {
		return "", err
	}
	if ru.IsAbs() {
		return rel, nil
	}
	bu, err := url.Parse(base + "/")
	if err != nil {
		return "", err
	}
	return bu.ResolveReference(ru).String(), nil
}

func compareVersions(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(strings.TrimSpace(a), "v"), ".")
	pb := strings.Split(strings.TrimPrefix(strings.TrimSpace(b), "v"), ".")
	n := len(pa)
	if len(pb) > n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		var va, vb int
		if i < len(pa) {
			va, _ = strconv.Atoi(pa[i])
		}
		if i < len(pb) {
			vb, _ = strconv.Atoi(pb[i])
		}
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	return 0
}
