package h5

import (
	"archive/zip"
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"io"
	"mime"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
)

var depRe = regexp.MustCompile(`(?:\.\./|/)(_[A-Za-z0-9_\-]+)/`)

type Service struct{ root string }

func New() *Service { return &Service{root: filepath.Join(kernel.AIRoot(), "assets", "h5")} }

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/h5/tools", "扩展工具资源清点", s.handleTools)
	g.GET("/api/v1/h5/pull", "扩展工具离线包", s.handlePull)
	g.GET("/h5/{path...}", "H5 扩展插件静态托管（含子目录）", s.handleStatic)
}

func skip(name string) bool { return name == ".DS_Store" || strings.HasPrefix(name, "._") }

func dirStats(dir string) (int, int64) {
	files := 0
	var total int64
	_ = filepath.WalkDir(dir, func(p string, d os.DirEntry, err error) error {
		if err != nil || d.IsDir() || skip(d.Name()) {
			return nil
		}
		if info, err := d.Info(); err == nil {
			files++
			total += info.Size()
		}
		return nil
	})
	return files, total
}

func sharedDirs(root string) []string {
	entries, err := os.ReadDir(root)
	if err != nil {
		return nil
	}
	var out []string
	for _, e := range entries {
		if e.IsDir() && strings.HasPrefix(e.Name(), "_") {
			out = append(out, e.Name())
		}
	}
	sort.Strings(out)
	return out
}

func deps(root, name string, shared []string) []string {
	all := map[string]bool{}
	for _, sd := range shared {
		all[sd] = true
	}
	used := map[string]bool{}
	_ = filepath.WalkDir(filepath.Join(root, name), func(p string, d os.DirEntry, err error) error {
		if err != nil || d.IsDir() || skip(d.Name()) {
			return nil
		}
		switch strings.ToLower(filepath.Ext(d.Name())) {
		case ".html", ".htm", ".js", ".mjs", ".css", ".json":
			raw, err := os.ReadFile(p)
			if err != nil {
				return nil
			}
			for _, m := range depRe.FindAllStringSubmatch(string(raw), -1) {
				if all[m[1]] {
					used[m[1]] = true
				}
			}
		}
		return nil
	})
	out := make([]string, 0, len(used))
	for k := range used {
		out = append(out, k)
	}
	sort.Strings(out)
	return out
}

func dirVersion(dir string) string {
	h := sha256.New()
	var paths []string
	_ = filepath.WalkDir(dir, func(p string, d os.DirEntry, err error) error {
		if err != nil || d.IsDir() || skip(d.Name()) {
			return nil
		}
		paths = append(paths, p)
		return nil
	})
	sort.Slice(paths, func(i, j int) bool {
		ri, _ := filepath.Rel(dir, paths[i])
		rj, _ := filepath.Rel(dir, paths[j])
		return filepath.ToSlash(ri) < filepath.ToSlash(rj)
	})
	for _, p := range paths {
		rel, _ := filepath.Rel(dir, p)
		h.Write([]byte(filepath.ToSlash(rel)))
		h.Write([]byte{0})
		if f, err := os.Open(p); err == nil {
			_, _ = io.Copy(h, f)
			f.Close()
		}
	}
	return hex.EncodeToString(h.Sum(nil))
}

// handleTools 现在只托管共享算法库（供原生模块的 WebView 页面取 three.js 等静态资源）；
// 浏览器「应用」里的 H5 扩展已迁到方寸原生热更模块，不再从清单里下发页面包。
func (s *Service) handleTools(w http.ResponseWriter, _ *http.Request) {
	shared := sharedDirs(s.root)
	sharedItems := make([]map[string]any, 0, len(shared))
	for _, sd := range shared {
		f, b := dirStats(filepath.Join(s.root, sd))
		sharedItems = append(sharedItems, map[string]any{
			"name": sd, "files": f, "bytes": b, "usedBy": []string{},
		})
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{"ok": true, "items": []any{}, "shared": sharedItems})
}

func safePlugin(name string) bool {
	if name == "" || name == "." || name == ".." || strings.ContainsAny(name, `/\`) {
		return false
	}
	if strings.Contains(name, "..") {
		return false
	}
	return true
}

func (s *Service) handlePull(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(r.URL.Query().Get("plugin"))
	if !safePlugin(name) {
		gateway.WriteJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": "plugin-not-found", "plugin": name, "message": "没有这个扩展工具，或它的资源目录不在位"})
		return
	}
	dir := filepath.Join(s.root, name)
	if info, err := os.Stat(dir); err != nil || !info.IsDir() {
		gateway.WriteJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": "plugin-not-found", "plugin": name, "message": "没有这个扩展工具，或它的资源目录不在位"})
		return
	}
	shared := sharedDirs(s.root)
	rels := append([]string{name}, deps(s.root, name, shared)...)
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	count := 0
	for _, rel := range rels {
		base := filepath.Join(s.root, rel)
		_ = filepath.WalkDir(base, func(p string, d os.DirEntry, err error) error {
			if err != nil || d.IsDir() || skip(d.Name()) {
				return nil
			}
			rp, err := filepath.Rel(s.root, p)
			if err != nil {
				return nil
			}
			f, err := os.Open(p)
			if err != nil {
				return nil
			}
			defer f.Close()
			fw, err := zw.Create(filepath.ToSlash(rp))
			if err != nil {
				return nil
			}
			_, _ = io.Copy(fw, f)
			count++
			return nil
		})
	}
	_ = zw.Close()
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s.zip"; filename*=UTF-8''%s`, name, url.QueryEscape(name+".zip")))
	w.Header().Set("X-Bundle-Files", fmt.Sprintf("%d", count))
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write(buf.Bytes())
}

func (s *Service) handleStatic(w http.ResponseWriter, r *http.Request) {
	rel := gateway.Param(r, "path")
	if rel == "" {
		rel = strings.Trim(gateway.Param(r, "plugin")+"/"+gateway.Param(r, "file"), "/")
	}
	rel = strings.Trim(rel, "/")
	decoded, err := url.PathUnescape(rel)
	if err != nil {
		decoded = rel
	}
	root, err := filepath.Abs(s.root)
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	target, err := filepath.Abs(filepath.Join(root, filepath.FromSlash(decoded)))
	if err != nil || (target != root && !strings.HasPrefix(target, root+string(filepath.Separator))) {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	if info, err := os.Stat(target); err == nil && info.IsDir() {
		target = filepath.Join(target, "index.html")
	}
	f, err := os.Open(target)
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || info.IsDir() {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	ctype := mime.TypeByExtension(filepath.Ext(target))
	if ctype == "" {
		ctype = "application/octet-stream"
	}
	if strings.HasPrefix(ctype, "text/") || strings.Contains(ctype, "javascript") || strings.Contains(ctype, "json") {
		ctype += "; charset=utf-8"
	}
	w.Header().Set("Content-Type", ctype)
	w.Header().Set("Cache-Control", "no-cache")
	http.ServeContent(w, r, filepath.Base(target), info.ModTime(), f)
}
