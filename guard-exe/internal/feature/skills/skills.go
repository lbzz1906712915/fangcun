package skills

import (
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"

	"fangcun-guard/internal/gateway"
)

type BuiltinCatalog func() ([]map[string]any, error)

type Service struct {
	skillRoot string
	builtins  BuiltinCatalog
}

func DefaultRoot() string {
	for _, key := range []string{"FANGCUN_AGENT_ROOT", "GUARD_AGENT_ROOT", "FANGCUN_AI_ROOT", "GUARD_AI_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(key)); v != "" {
			return v
		}
	}
	home, err := os.UserHomeDir()
	if err != nil {
		return "."
	}
	return filepath.Join(home, "Project", "agent")
}

func New(aiRoot string, builtins BuiltinCatalog) *Service {
	if strings.TrimSpace(aiRoot) == "" {
		aiRoot = DefaultRoot()
	}
	return &Service{skillRoot: filepath.Join(aiRoot, "assets", "skill"), builtins: builtins}
}

// Register 注册完整技能接口（Mac 端与 AI 资产工具面共用）。
func (s *Service) Register(g *gateway.Gateway) {
	s.RegisterRead(g)
	g.GET("/v1/skill/{name}", "技能库·读：某技能 SKILL.md", s.handleDetailTool)
	g.POST("/v1/skill/{name}", "技能库·增/改：新建或整篇覆盖某技能", s.handleSkillSet)
	g.POST("/v1/skill/{name}/delete", "技能库·删：删除整个技能", s.handleSkillDelete)
}

// RegisterRead 只注册手机端技能页需要读的两个接口（Windows 精简版使用）。
func (s *Service) RegisterRead(g *gateway.Gateway) {
	g.GET("/api/v1/skills", "技能清单（OpenCode 自带 + 我的资产）", s.handleList)
	g.GET("/api/v1/skills/{name}", "读取技能正文", s.handleDetail)
}

var skillNameRe = regexp.MustCompile(`^[a-z0-9][a-z0-9_-]{0,63}$`)
var fmAnyLineRe = regexp.MustCompile(`^([A-Za-z][A-Za-z0-9_-]*)\s*:\s*(.*)$`)

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	warnings := []string{}
	builtin := []map[string]any{}
	if s.builtins != nil {
		entries, err := s.builtins()
		if err != nil {
			warnings = append(warnings, "OpenCode 自带技能读取失败："+err.Error())
		} else {
			for _, entry := range entries {
				path, _ := entry["path"].(string)
				if !strings.HasPrefix(path, "skill://") {
					continue
				}
				id, _ := entry["id"].(string)
				if strings.TrimSpace(id) == "" {
					continue
				}
				name, _ := entry["name"].(string)
				if strings.TrimSpace(name) == "" {
					name = id
				}
				desc, _ := entry["description"].(string)
				builtin = append(builtin, map[string]any{
					"name": id, "title": name, "description": strings.TrimSpace(desc),
				})
			}
			sort.SliceStable(builtin, func(i, j int) bool {
				return builtin[i]["name"].(string) < builtin[j]["name"].(string)
			})
		}
	}
	local := []map[string]any{}
	if entries, err := os.ReadDir(s.skillRoot); err == nil {
		for _, d := range entries {
			if !d.IsDir() {
				continue
			}
			name := d.Name()
			if strings.HasPrefix(name, ".") || strings.HasPrefix(name, "_") {
				continue
			}
			entry := filepath.Join(s.skillRoot, name, "SKILL.md")
			info, err := os.Stat(entry)
			if err != nil || info.IsDir() {
				continue
			}
			raw, err := os.ReadFile(entry)
			if err != nil {
				continue
			}
			meta := parseFrontmatter(string(raw))
			desc := meta["description"]
			local = append(local, map[string]any{
				"name": name, "title": name, "description": strings.TrimSpace(desc),
				"bytes": info.Size(), "updated": info.ModTime().Format("2006-01-02T15:04:05"),
			})
		}
	}
	sort.SliceStable(local, func(i, j int) bool {
		return local[i]["name"].(string) < local[j]["name"].(string)
	})
	groups := []map[string]any{
		{"source": "builtin", "label": "OpenCode 自带", "count": len(builtin), "skills": builtin},
		{"source": "asset", "label": "我的资产", "count": len(local), "skills": local},
	}
	gateway.OK(w, map[string]any{
		"ok": true, "count": len(builtin) + len(local), "groups": groups, "warnings": warnings,
	})
}

func (s *Service) handleDetail(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(gateway.Param(r, "name"))
	if name == "" {
		gateway.Fail(w, http.StatusNotFound, "not-found", "技能不存在：")
		return
	}
	// 资产技能优先：它是可改的本地真相；没命中再查 OpenCode 自带。
	if base, err := filepath.Abs(s.skillRoot); err == nil {
		target := filepath.Join(base, name)
		if rel, err := filepath.Rel(base, target); err == nil && rel != ".." && !strings.HasPrefix(rel, ".."+string(os.PathSeparator)) {
			entry := filepath.Join(target, "SKILL.md")
			if info, err := os.Stat(entry); err == nil && !info.IsDir() {
				raw, err := os.ReadFile(entry)
				if err == nil {
					text := string(raw)
					meta := parseFrontmatter(text)
					files := []string{}
					_ = filepath.WalkDir(target, func(path string, d os.DirEntry, walkErr error) error {
						if walkErr != nil || d.IsDir() || d.Name() == "SKILL.md" || len(files) >= 100 {
							return nil
						}
						if rel, err := filepath.Rel(target, path); err == nil {
							files = append(files, filepath.ToSlash(rel))
						}
						return nil
					})
					sort.Strings(files)
					if len(text) > 256*1024 {
						text = text[:256*1024]
					}
					gateway.OK(w, map[string]any{
						"ok": true, "name": name, "source": "asset",
						"description": meta["description"], "content": text, "files": files,
					})
					return
				}
			}
		}
	}
	if s.builtins != nil {
		entries, err := s.builtins()
		if err == nil {
			for _, entry := range entries {
				id, _ := entry["id"].(string)
				path, _ := entry["path"].(string)
				if id != name || !strings.HasPrefix(path, "skill://") {
					continue
				}
				content, _ := entry["content"].(string)
				desc, _ := entry["description"].(string)
				gateway.OK(w, map[string]any{
					"ok": true, "name": name, "source": "builtin",
					"description": desc, "content": content, "files": []string{},
				})
				return
			}
		}
	}
	gateway.Fail(w, http.StatusNotFound, "not-found", "技能不存在："+name)
}

var fmLineRe = regexp.MustCompile(`^([A-Za-z][A-Za-z0-9_-]*)\s*:\s*(.*)$`)

func parseFrontmatter(text string) map[string]string {
	meta := map[string]string{}
	if !strings.HasPrefix(text, "---") {
		return meta
	}
	rest := text[3:]
	idx := strings.Index(rest, "\n---")
	if idx < 0 {
		return meta
	}
	for _, line := range strings.Split(rest[:idx], "\n") {
		m := fmLineRe.FindStringSubmatch(strings.TrimSpace(line))
		if len(m) != 3 {
			continue
		}
		val := strings.TrimSpace(m[2])
		val = strings.Trim(val, `"'`)
		if val != "" {
			meta[m[1]] = val
		}
	}
	return meta
}

func (s *Service) handleDetailTool(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(gateway.Param(r, "name"))
	if !skillNameRe.MatchString(name) {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "技能名只能是小写字母开头的 1-64 位小写字母/数字/连字符/下划线")
		return
	}
	entry := filepath.Join(s.skillRoot, name, "SKILL.md")
	raw, err := os.ReadFile(entry)
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "NOT_FOUND", "技能不存在："+name)
		return
	}
	text := string(raw)
	meta := parseFrontmatter(text)
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "exists": true, "name": name, "description": meta["description"], "content": text,
	})
}

func (s *Service) handleSkillSet(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(gateway.Param(r, "name"))
	if !skillNameRe.MatchString(name) {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "技能名只能是小写字母开头的 1-64 位小写字母/数字/连字符/下划线")
		return
	}
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	content, _ := body["content"].(string)
	if strings.TrimSpace(content) == "" {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "content 必填：完整 SKILL.md 文本")
		return
	}
	if len(content) > 256*1024 {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "SKILL.md 超过 256KB 上限")
		return
	}
	if !strings.HasPrefix(content, "---") {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "SKILL.md 必须以 --- frontmatter 开头（含 name 与 description）")
		return
	}
	meta := parseFrontmatter(content)
	if meta["name"] == "" || meta["description"] == "" {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "frontmatter 缺少 name 或 description")
		return
	}
	if meta["name"] != name {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "frontmatter name 与寻址技能名不一致")
		return
	}
	dir := filepath.Join(s.skillRoot, name)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "INTERNAL_ERROR", "技能目录创建失败")
		return
	}
	entry := filepath.Join(dir, "SKILL.md")
	created := true
	if _, err := os.Stat(entry); err == nil {
		created = false
	}
	tmp := filepath.Join(dir, ".SKILL.md.tmp")
	if err := os.WriteFile(tmp, []byte(content), 0o644); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "INTERNAL_ERROR", "技能写入失败")
		return
	}
	if err := os.Rename(tmp, entry); err != nil {
		_ = os.Remove(tmp)
		gateway.Fail(w, http.StatusInternalServerError, "INTERNAL_ERROR", "技能写入失败")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "name": name, "created": created, "bytes": len(content), "description": meta["description"],
	})
}

func (s *Service) handleSkillDelete(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(gateway.Param(r, "name"))
	if !skillNameRe.MatchString(name) {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "技能名不合法")
		return
	}
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	confirm, _ := body["confirm"].(string)
	if strings.TrimSpace(confirm) != name {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "confirm 必须逐字等于技能名（防误删）")
		return
	}
	dir := filepath.Join(s.skillRoot, name)
	entry := filepath.Join(dir, "SKILL.md")
	raw, err := os.ReadFile(entry)
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "NOT_FOUND", "技能不存在："+name)
		return
	}
	meta := parseFrontmatter(string(raw))
	files := 0
	_ = filepath.WalkDir(dir, func(p string, d os.DirEntry, err error) error {
		if err == nil && !d.IsDir() {
			files++
		}
		return nil
	})
	if err := os.RemoveAll(dir); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "INTERNAL_ERROR", "技能删除失败")
		return
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": true, "name": name, "deleted": true, "files": files, "description": meta["description"],
	})
}
