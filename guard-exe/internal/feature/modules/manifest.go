package modules

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"

	"fangcun-guard/internal/kernel"
)

// PackageBuild 是某个平台构建的下载信息；URL 可以是相对更新通道的地址。
type PackageBuild struct {
	URL    string `json:"url"`
	Size   int64  `json:"size"`
	SHA256 string `json:"sha256"`
}

// PackageManifest 是模块包的唯一描述：安装包 zip 里带一份元数据，更新通道也发布同名清单。
type PackageManifest struct {
	SchemaVersion int                     `json:"schemaVersion,omitempty"`
	ID            string                  `json:"id"`
	Name          string                  `json:"name"`
	Description   string                  `json:"description,omitempty"`
	Version       string                  `json:"version"`
	Entry         string                  `json:"entry"`
	Args          []string                `json:"args,omitempty"`
	RoutePrefixes []string                `json:"routePrefixes,omitempty"`
	RoutePrefix   string                  `json:"routePrefix,omitempty"`
	HealthPath    string                  `json:"healthPath,omitempty"`
	Runtimes      []string                `json:"runtimes,omitempty"`
	Platforms     []string                `json:"platforms,omitempty"`
	Builds        map[string]PackageBuild `json:"builds,omitempty"`
}

func (m PackageManifest) prefixes() []string {
	var out []string
	seen := map[string]bool{}
	add := func(p string) {
		p = strings.TrimSuffix(strings.TrimSpace(p), "/")
		if p == "" || !strings.HasPrefix(p, "/") || seen[p] {
			return
		}
		seen[p] = true
		out = append(out, p)
	}
	for _, p := range m.RoutePrefixes {
		add(p)
	}
	add(m.RoutePrefix)
	return out
}

func (m PackageManifest) healthPath() string {
	p := strings.TrimSpace(m.HealthPath)
	if p == "" {
		return "/health"
	}
	if !strings.HasPrefix(p, "/") {
		p = "/" + p
	}
	return p
}

type PackageIndex struct {
	SchemaVersion int               `json:"schemaVersion"`
	Updated       string            `json:"updated,omitempty"`
	Packages      []PackageManifest `json:"packages"`
}

// InstalledPackage 是注册表里的一条包记录。
type InstalledPackage struct {
	ID          string          `json:"id"`
	Name        string          `json:"name"`
	Version     string          `json:"version"`
	Manifest    PackageManifest `json:"manifest"`
	Entry       string          `json:"entry"`
	Dir         string          `json:"dir"`
	SizeBytes   int64           `json:"sizeBytes"`
	SHA256      string          `json:"sha256,omitempty"`
	InstalledAt string          `json:"installedAt"`
}

type registryDoc struct {
	SchemaVersion int                         `json:"schemaVersion"`
	Packages      map[string]InstalledPackage `json:"packages"`
}

func platformKey() string { return runtime.GOOS + "-" + runtime.GOARCH }

// compareVersions 按数字段比较模块版本；缺段按 0 处理，忽略后缀与 v 前缀。
func compareVersions(a, b string) int {
	parse := func(v string) []int {
		v = strings.TrimPrefix(strings.TrimSpace(v), "v")
		if i := strings.IndexAny(v, "-+"); i >= 0 {
			v = v[:i]
		}
		parts := strings.Split(v, ".")
		out := make([]int, len(parts))
		for i, p := range parts {
			n, _ := strconv.Atoi(strings.TrimSpace(p))
			out[i] = n
		}
		return out
	}
	pa, pb := parse(a), parse(b)
	n := len(pa)
	if len(pb) > n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		var va, vb int
		if i < len(pa) {
			va = pa[i]
		}
		if i < len(pb) {
			vb = pb[i]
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

func pickBuild(m PackageManifest) (PackageBuild, string, error) {
	keys := []string{platformKey(), runtime.GOOS}
	for _, k := range keys {
		if b, ok := m.Builds[k]; ok && strings.TrimSpace(b.URL) != "" {
			return b, k, nil
		}
	}
	// 兼容 platforms 列表与 builds 键同时用 GOOS 的场景。
	for _, p := range m.Platforms {
		if p == runtime.GOOS || p == platformKey() {
			if b, ok := m.Builds[p]; ok && strings.TrimSpace(b.URL) != "" {
				return b, p, nil
			}
		}
	}
	return PackageBuild{}, "", fmt.Errorf("包 %s 没有 %s 的构建", m.ID, platformKey())
}

func resolvePackageURL(base, raw string) (string, error) {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return "", errors.New("缺少下载地址")
	}
	u, err := url.Parse(raw)
	if err != nil {
		return "", err
	}
	if u.IsAbs() {
		return u.String(), nil
	}
	b, err := url.Parse(base)
	if err != nil {
		return "", err
	}
	return b.ResolveReference(u).String(), nil
}

func dirSize(root string) int64 {
	var total int64
	_ = filepath.WalkDir(root, func(path string, d os.DirEntry, err error) error {
		if err != nil || d == nil || d.IsDir() {
			return nil
		}
		if info, ierr := d.Info(); ierr == nil && !info.IsDir() {
			total += info.Size()
		}
		return nil
	})
	return total
}

func writeJSONAtomic(path string, v any, perm os.FileMode) error {
	return kernel.WriteJSONAtomic(path, v, perm)
}

func readJSON(path string, v any) error {
	return kernel.ReadJSON(path, v)
}

func httpGetJSON(client *http.Client, u string, v any) error {
	resp, err := client.Get(u)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return err
	}
	return json.Unmarshal(raw, v)
}

func packageManifestURL(base, id string) string {
	return strings.TrimRight(base, "/") + "/dl/modules/" + url.PathEscape(id) + "/manifest.json"
}

func packageIndexURL(base string) string {
	return strings.TrimRight(base, "/") + "/dl/modules/index.json"
}
