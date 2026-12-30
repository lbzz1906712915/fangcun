package updates

import (
	"context"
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
	peerBases func(ctx context.Context) ([]string, error)
	peerToken func(ctx context.Context, base string) string
	autoCheck func() bool
	notify    func(title, msg string)
	mu        sync.Mutex
	cacheTime time.Time
	cacheBody map[string]any
}

// SetRestart 注入优雅重启入口：先把响应写完，再由主进程停监听、排空请求并退出。
func (s *Service) SetRestart(fn func()) { s.restart = fn }

// SetPeerBases 注入子机入口发现：只有主机注入后才会把更新通知推给子机。
func (s *Service) SetPeerBases(fn func(ctx context.Context) ([]string, error)) {
	s.peerBases = fn
}

func (s *Service) SetPeerTokenProvider(fn func(ctx context.Context, base string) string) {
	s.peerToken = fn
}

func (s *Service) SetPushPolicy(autoCheck func() bool, notify func(title, msg string)) {
	s.autoCheck = autoCheck
	s.notify = notify
}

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
	g.POST("/api/v1/update/published", "本机发布新版本后把更新通知分发给子机", s.handlePublished)
	g.POST("/api/v1/update/push", "接收主机推送的更新通知", s.handlePush)
}

func (s *Service) logf(format string, args ...any) {
	if s.log != nil {
		s.log.Printf(format, args...)
	}
}

func (s *Service) handlePublished(w http.ResponseWriter, _ *http.Request) {
	info := s.Check(true)
	if s.peerBases != nil {
		go func() {
			ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
			defer cancel()
			bases, err := s.peerBases(ctx)
			if err != nil {
				s.logf("更新通知分发：列举子机失败: %v", err)
				return
			}
			client := &http.Client{Timeout: 20 * time.Second}
			for _, base := range bases {
				target := strings.TrimRight(strings.TrimSpace(base), "/") + "/api/v1/update/push"
				req, err := http.NewRequestWithContext(ctx, http.MethodPost, target, strings.NewReader("{}"))
				if err != nil {
					s.logf("更新通知分发失败 %s: %v", base, err)
					continue
				}
				req.Header.Set("Content-Type", "application/json")
				if s.peerToken != nil {
					if tok := strings.TrimSpace(s.peerToken(ctx, base)); tok != "" {
						req.Header.Set("Authorization", "Bearer "+tok)
					}
				}
				resp, err := client.Do(req)
				if err != nil {
					s.logf("更新通知分发失败 %s: %v", base, err)
					continue
				}
				_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 4096))
				resp.Body.Close()
				if resp.StatusCode < 200 || resp.StatusCode >= 300 {
					s.logf("更新通知分发失败 %s: HTTP %d", base, resp.StatusCode)
					continue
				}
				s.logf("更新通知已分发给子机 %s", base)
			}
		}()
	}
	gateway.OK(w, map[string]any{
		"started": true, "latestVersion": info["latestVersion"],
		"updateAvailable": info["updateAvailable"],
	})
}

func (s *Service) handlePush(w http.ResponseWriter, _ *http.Request) {
	if s.autoCheck != nil && !s.autoCheck() {
		gateway.OK(w, map[string]any{"skipped": true})
		return
	}
	info := s.Check(true)
	avail, _ := info["updateAvailable"].(bool)
	msg, _ := info["message"].(string)
	if avail {
		s.logf("收到主机更新通知: %s", msg)
		if s.notify != nil {
			s.notify("方寸更新", msg)
		}
	}
	gateway.OK(w, map[string]any{
		"updateAvailable": avail, "latestVersion": info["latestVersion"],
		"currentVersion": info["currentVersion"], "message": msg,
	})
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
