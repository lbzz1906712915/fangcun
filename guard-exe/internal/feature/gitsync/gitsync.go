// Package gitsync 是 /v1/git/sync 的 Go 实现：资产仓库盘点、提交与推送。
package gitsync

import (
	"bytes"
	"errors"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/platform"
)

const owner = "lbzz1906712915"

var secretPatterns = []*regexp.Regexp{
	regexp.MustCompile(`-----BEGIN [A-Z ]*PRIVATE KEY-----`),
	regexp.MustCompile(`\b(ghp|gho|ghs|github_pat)_[A-Za-z0-9_]{20,}\b`),
	regexp.MustCompile(`\bAKIA[0-9A-Z]{16}\b`),
	regexp.MustCompile(`\bxox[baprs]-[A-Za-z0-9-]{20,}\b`),
}

type Service struct{ aiRoot string }

func aiRoot() string {
	for _, k := range []string{"FANGCUN_AI_ROOT", "GUARD_AI_ROOT"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Project")
}

func New() *Service { return &Service{aiRoot: aiRoot()} }

func (s *Service) Register(g *gateway.Gateway) {
	g.POST("/v1/git/sync", "Git 资产盘点 / 提交 / 推送", s.handleSync)
}

func git(repo string, args ...string) (string, string, error) {
	cmd := exec.Command("git", args...)
	platform.HideConsole(cmd)
	cmd.Dir = repo
	var out, errb bytes.Buffer
	cmd.Stdout, cmd.Stderr = &out, &errb
	err := cmd.Run()
	return out.String(), errb.String(), err
}

func hasPrefix(s string) string { return strings.TrimSpace(s) }

func resolve(aiRoot, spec string) (string, string, string) {
	spec = strings.TrimSpace(spec)
	if spec == "" {
		return "", "", "空仓库名"
	}
	if spec == "agent" {
		p := filepath.Join(aiRoot, "agent")
		if st, err := os.Stat(p); err == nil && st.IsDir() {
			return "agent", p, ""
		}
		return "agent", "", "目录不存在"
	}
	if filepath.IsAbs(spec) || strings.HasPrefix(spec, ".") {
		p := spec
		if strings.HasPrefix(p, "~") {
			home, _ := os.UserHomeDir()
			p = filepath.Join(home, strings.TrimPrefix(p, "~"))
		}
		if st, err := os.Stat(p); err == nil && st.IsDir() {
			return filepath.Base(p), p, ""
		}
		return filepath.Base(p), "", "目录不存在"
	}
	return spec, "", "未知仓库别名"
}

func preflight(name, repo string, item map[string]any) string {
	if _, err := os.Stat(filepath.Join(repo, ".git")); err != nil {
		item["reason"] = "不是 Git 仓库"
		return ""
	}
	branch, _, _ := git(repo, "branch", "--show-current")
	branch = strings.TrimSpace(branch)
	item["branch"] = branch
	if branch == "" {
		item["reason"] = "当前不在可推送分支（游离 HEAD）"
		return ""
	}
	remote, _, _ := git(repo, "remote", "get-url", "origin")
	item["remote"] = strings.TrimSpace(remote)
	if !strings.Contains(item["remote"].(string), owner+"/") {
		item["status"] = "blocked"
		item["reason"] = "origin 不属于 " + owner + "，拒绝推送"
		return ""
	}
	return branch
}

func changedPaths(repo string) ([]string, []string, error) {
	out, errb, err := git(repo, "status", "--porcelain=v1", "-z", "--untracked-files=all")
	if err != nil {
		return nil, nil, errors.New(strings.TrimSpace(errb + " " + err.Error()))
	}
	records := strings.Split(out, "\x00")
	var changed, added []string
	for i := 0; i < len(records); i++ {
		r := records[i]
		if len(r) < 4 {
			continue
		}
		code, path := r[:2], r[3:]
		changed = append(changed, path)
		if strings.Contains(code, "A") || strings.Contains(code, "?") {
			added = append(added, path)
		}
		if len(code) > 0 && (code[0] == 'R' || code[0] == 'C') {
			i++
		}
	}
	return changed, added, nil
}

func isBackup(path string) bool {
	low := strings.ToLower(path)
	for _, suf := range []string{".bak", ".backup", ".old", ".save", ".orig", ".rej", "~"} {
		if strings.HasSuffix(low, suf) {
			return true
		}
	}
	parts := strings.Split(low, "/")
	for _, seg := range parts[:maxInt(0, len(parts)-1)] {
		if seg == "backup" || seg == "backups" {
			return true
		}
	}
	leaf := parts[len(parts)-1]
	ext := filepath.Ext(leaf)
	stem := strings.TrimSuffix(leaf, ext)
	source := map[string]bool{".py": true, ".js": true, ".mjs": true, ".cjs": true, ".ts": true, ".tsx": true,
		".jsx": true, ".css": true, ".scss": true, ".html": true, ".sh": true, ".md": true, ".txt": true,
		".json": true, ".yaml": true, ".yml": true, ".toml": true, ".ini": true, ".kt": true, ".kts": true,
		".java": true, ".swift": true, ".go": true, ".rs": true, ".rb": true, ".sql": true, ".pyi": true}
	if source[ext] {
		return false
	}
	return stem == "backup" || strings.HasSuffix(stem, "backup") || strings.Contains(stem, "backup")
}

func maxInt(a, b int) int {
	if a > b {
		return a
	}
	return b
}

func scanNewSecrets(repo string, paths []string) []string {
	var hits []string
	for _, rel := range paths {
		full := filepath.Join(repo, filepath.FromSlash(rel))
		st, err := os.Stat(full)
		if err != nil || st.IsDir() || st.Size() > 400_000 {
			continue
		}
		raw, err := os.ReadFile(full)
		if err != nil {
			continue
		}
		limit := len(raw)
		if limit > 4096 {
			limit = 4096
		}
		if bytes.IndexByte(raw[:limit], 0) >= 0 {
			continue
		}
		text := string(raw)
		for _, re := range secretPatterns {
			if re.MatchString(text) {
				hits = append(hits, rel)
				break
			}
		}
	}
	return hits
}

func push(repo, branch string, item map[string]any) map[string]any {
	_, errb, err := git(repo, "push", "-u", "origin", "HEAD")
	if err != nil {
		item["status"] = "failed"
		item["stage"] = "push"
		msg := strings.TrimSpace(errb)
		if len(msg) > 400 {
			msg = msg[len(msg)-400:]
		}
		item["reason"] = msg
		return item
	}
	left, _, _ := git(repo, "rev-list", "--count", "origin/"+branch+"..HEAD")
	item["synced"] = strings.TrimSpace(left) == "0"
	if item["synced"].(bool) {
		item["status"] = "pushed"
	} else {
		item["status"] = "failed"
		item["reason"] = "推送后仍有 " + strings.TrimSpace(left) + " 个提交未同步"
	}
	return item
}

func inspect(name, repo string, apply, force bool, message string) map[string]any {
	item := map[string]any{"repo": name, "path": repo, "status": "failed", "warnings": []any{}}
	branch := preflight(name, repo, item)
	if branch == "" {
		return item
	}
	changed, added, err := changedPaths(repo)
	if err != nil {
		item["reason"] = err.Error()
		return item
	}
	item["changed"] = changed
	item["count"] = len(changed)
	if out, _, e := git(repo, "rev-list", "--left-right", "--count", "origin/"+branch+"...HEAD"); e == nil {
		parts := strings.Fields(out)
		if len(parts) == 2 {
			behind, _ := strconv.Atoi(parts[0])
			ahead, _ := strconv.Atoi(parts[1])
			item["behind"], item["ahead"] = behind, ahead
		}
	} else {
		aheadOut, _, _ := git(repo, "rev-list", "--count", "HEAD")
		ahead, _ := strconv.Atoi(strings.TrimSpace(aheadOut))
		item["ahead"] = ahead
		item["upstream"] = "origin/" + branch + " 不存在，推送时以 -u 建立"
	}
	backups := []string{}
	for _, p := range changed {
		if isBackup(p) {
			backups = append(backups, p)
		}
	}
	if !apply {
		if len(changed) > 0 {
			item["status"] = "ready"
		} else if a, _ := item["ahead"].(int); a > 0 {
			item["status"] = "ready"
		} else {
			item["status"] = "clean"
		}
		if len(backups) > 0 {
			item["excluded"] = backups
		}
		return item
	}
	if len(changed) == 0 {
		if a, _ := item["ahead"].(int); a > 0 {
			return push(repo, branch, item)
		}
		item["status"] = "clean"
		item["reason"] = "无改动"
		return item
	}
	if !force {
		if hits := scanNewSecrets(repo, added); len(hits) > 0 {
			item["status"] = "blocked"
			item["reason"] = "新增文件含高置信密钥特征"
			item["secretPaths"] = hits
			return item
		}
	}
	if _, errb, err := git(repo, "add", "-A"); err != nil {
		item["reason"] = "add 失败：" + strings.TrimSpace(errb)
		return item
	}
	if len(backups) > 0 {
		args := append([]string{"reset", "-q", "--"}, backups...)
		_, _, _ = git(repo, args...)
		item["excluded"] = backups
	}
	stagedOut, _, _ := git(repo, "diff", "--cached", "--name-only", "-z")
	staged := []string{}
	for _, p := range strings.Split(stagedOut, "\x00") {
		if p != "" {
			staged = append(staged, p)
		}
	}
	if len(staged) == 0 {
		item["status"] = "clean"
		item["reason"] = "无可提交改动（全部被忽略）"
		return item
	}
	item["staged"] = len(staged)
	if email, _, _ := git(repo, "config", "user.email"); strings.TrimSpace(email) == "" {
		item["status"] = "blocked"
		item["reason"] = "仓库未配置 user.email"
		return item
	}
	if out, errb, err := git(repo, "commit", "-m", message); err != nil {
		msg := strings.TrimSpace(errb + " " + out)
		if len(msg) > 300 {
			msg = msg[:300]
		}
		item["reason"] = "commit 失败：" + msg
		return item
	}
	hash, _, _ := git(repo, "rev-parse", "--short", "HEAD")
	item["commit"] = strings.TrimSpace(hash)
	return push(repo, branch, item)
}

func (s *Service) handleSync(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil || body == nil {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	var specs []string
	switch v := body["repos"].(type) {
	case []any:
		for _, it := range v {
			if sv, ok := it.(string); ok && strings.TrimSpace(sv) != "" {
				specs = append(specs, strings.TrimSpace(sv))
			}
		}
	case string:
		for _, it := range strings.Split(v, ",") {
			if it = strings.TrimSpace(it); it != "" {
				specs = append(specs, it)
			}
		}
	}
	if len(specs) < 1 || len(specs) > 10 {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_REPOS", "repos 必须是 1-10 个仓库别名或绝对路径")
		return
	}
	apply, _ := body["apply"].(bool)
	force, _ := body["force"].(bool)
	message, _ := body["message"].(string)
	if apply && strings.TrimSpace(message) == "" {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_MESSAGE", "apply=true 时 message 必填")
		return
	}
	results := make([]map[string]any, 0, len(specs))
	tally := map[string]int{}
	ok := true
	for _, spec := range specs {
		name, path, errMsg := resolve(s.aiRoot, spec)
		if path == "" {
			results = append(results, map[string]any{"repo": name, "status": "skipped", "reason": errMsg})
			tally["skipped"]++
			continue
		}
		res := inspect(name, path, apply, force, strings.TrimSpace(message))
		results = append(results, res)
		st, _ := res["status"].(string)
		tally[st]++
		if st != "ready" && st != "clean" && st != "pushed" && st != "skipped" {
			ok = false
		}
	}
	gateway.WriteJSON(w, http.StatusOK, map[string]any{
		"ok": ok, "apply": apply, "daily": false, "repos": results, "summary": tally,
	})
}
