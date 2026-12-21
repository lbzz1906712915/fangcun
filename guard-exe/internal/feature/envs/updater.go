package envs

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"
)

// UpdateJob 是独立更新进程 env-update 的输入：只负责下载校验并原子落盘，
// 不修改 envs.json，也不碰正在运行的进程；状态切换由守护进程在拿到成功结果后完成。
type UpdateJob struct {
	ManifestURL string `json:"manifestUrl"`
	ID          string `json:"id"`
	Version     string `json:"version,omitempty"`
	Bin         string `json:"bin"`
	RuntimeDir  string `json:"runtimeDir"`
	UpdateDir   string `json:"updateDir"`
}

type UpdateResult struct {
	OK      bool   `json:"ok"`
	ID      string `json:"id"`
	Version string `json:"version"`
	SHA256  string `json:"sha256"`
	BinPath string `json:"binPath"`
	Dir     string `json:"dir"`
	Error   string `json:"error,omitempty"`
}

func RunUpdateJob(job UpdateJob) UpdateResult {
	res := UpdateResult{ID: job.ID}
	fail := func(err error) UpdateResult {
		res.Error = err.Error()
		return res
	}
	client := &http.Client{Timeout: 30 * time.Minute}
	resp, err := client.Get(job.ManifestURL)
	if err != nil {
		return fail(err)
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	resp.Body.Close()
	if err != nil {
		return fail(err)
	}
	if resp.StatusCode != http.StatusOK {
		return fail(fmt.Errorf("manifest HTTP %d", resp.StatusCode))
	}
	var m Manifest
	if err := json.Unmarshal(body, &m); err != nil {
		return fail(fmt.Errorf("manifest 解析失败: %w", err))
	}
	if m.ID != "" && m.ID != job.ID {
		return fail(fmt.Errorf("manifest id=%q 与环境 %q 不一致", m.ID, job.ID))
	}
	rel, err := pickRelease(m, strings.TrimSpace(job.Version))
	if err != nil {
		return fail(err)
	}
	if rel.SHA256 == "" {
		return fail(errors.New("release 缺少 sha256，拒绝安装"))
	}
	rawURL := strings.TrimSpace(rel.URL)
	if rawURL == "" {
		return fail(errors.New("release 缺少下载地址"))
	}
	u, err := url.Parse(rawURL)
	if err != nil {
		return fail(err)
	}
	if !u.IsAbs() {
		base, err := url.Parse(job.ManifestURL)
		if err != nil {
			return fail(err)
		}
		rawURL = base.ResolveReference(u).String()
	}
	if err := os.MkdirAll(job.UpdateDir, 0o755); err != nil {
		return fail(err)
	}
	archive := filepath.Join(job.UpdateDir, fmt.Sprintf("%s-%s.download", job.ID, rel.Version))
	part := archive + ".part"
	h := sha256.New()
	dlResp, err := client.Get(rawURL)
	if err != nil {
		return fail(err)
	}
	if dlResp.StatusCode != http.StatusOK {
		dlResp.Body.Close()
		return fail(fmt.Errorf("下载 HTTP %d", dlResp.StatusCode))
	}
	f, err := os.OpenFile(part, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		dlResp.Body.Close()
		return fail(err)
	}
	n, cpErr := io.Copy(io.MultiWriter(f, h), dlResp.Body)
	dlResp.Body.Close()
	closeErr := f.Close()
	if cpErr != nil || closeErr != nil {
		_ = os.Remove(part)
		if cpErr != nil {
			return fail(cpErr)
		}
		return fail(closeErr)
	}
	sum := hex.EncodeToString(h.Sum(nil))
	if !strings.EqualFold(sum, rel.SHA256) {
		_ = os.Remove(part)
		return fail(fmt.Errorf("sha256 不匹配：期望 %s 实际 %s", rel.SHA256, sum))
	}
	if rel.Size > 0 && n != rel.Size {
		_ = os.Remove(part)
		return fail(fmt.Errorf("包大小不匹配：期望 %d 实际 %d", rel.Size, n))
	}
	if err := os.Rename(part, archive); err != nil {
		_ = os.Remove(part)
		return fail(err)
	}
	defer os.Remove(archive)
	binRel := filepath.ToSlash(strings.TrimSpace(rel.BinPath))
	if binRel == "" {
		binRel = filepath.ToSlash(job.Bin)
	}
	staging := filepath.Join(job.RuntimeDir, job.ID, fmt.Sprintf(".staging-%s-%d", rel.Version, time.Now().UnixNano()))
	if err := os.MkdirAll(staging, 0o755); err != nil {
		return fail(err)
	}
	defer os.RemoveAll(staging)
	if err := extractArchive(archive, staging); err != nil {
		return fail(err)
	}
	binAbs := filepath.Join(staging, filepath.FromSlash(binRel))
	if st, err := os.Stat(binAbs); err != nil || st.IsDir() {
		// 不同发布包顶层目录名可能变化；按需要二进制名在解压结果内兜底查找唯一匹配。
		want := filepath.Base(filepath.FromSlash(job.Bin))
		var matches []string
		_ = filepath.WalkDir(staging, func(p string, d os.DirEntry, err error) error {
			if err == nil && !d.IsDir() && d.Name() == want {
				matches = append(matches, p)
			}
			return nil
		})
		if len(matches) != 1 {
			return fail(fmt.Errorf("安装包里找不到可执行文件 %s", binRel))
		}
		if rel, err := filepath.Rel(staging, matches[0]); err == nil {
			binRel = filepath.ToSlash(rel)
			binAbs = matches[0]
		}
	}
	if err := os.Chmod(binAbs, 0o755); err != nil {
		return fail(err)
	}
	target := filepath.Join(job.RuntimeDir, job.ID, rel.Version)
	if _, err := os.Stat(target); err == nil {
		if err := os.RemoveAll(target); err != nil {
			return fail(err)
		}
	}
	if err := os.Rename(staging, target); err != nil {
		return fail(err)
	}
	res.OK = true
	res.Version = rel.Version
	res.SHA256 = rel.SHA256
	res.BinPath = binRel
	res.Dir = filepath.ToSlash(filepath.Join(job.ID, rel.Version))
	return res
}

func updaterExecutable() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_UPDATER_BIN")); v != "" {
		return v
	}
	exe, err := os.Executable()
	if err != nil {
		return ""
	}
	if resolved, err := filepath.EvalSymlinks(exe); err == nil {
		exe = resolved
	}
	if strings.Contains(filepath.Base(exe), "fangcun-backend") {
		return exe
	}
	return ""
}

// runUpdater 启动独立 env-update 子进程执行下载/校验/落盘。
func runUpdater(exe string, job UpdateJob) (UpdateResult, error) {
	var res UpdateResult
	raw, _ := json.Marshal(job)
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Minute)
	defer cancel()
	cmd := exec.CommandContext(ctx, exe, "env-update")
	cmd.Stdin = bytes.NewReader(raw)
	var out, errb bytes.Buffer
	cmd.Stdout = &out
	cmd.Stderr = &errb
	detachProcess(cmd)
	err := cmd.Run()
	text := strings.TrimSpace(out.String())
	if text != "" {
		if jsonErr := json.Unmarshal([]byte(text), &res); jsonErr == nil {
			if res.OK {
				return res, nil
			}
			if res.Error != "" {
				return res, errors.New(res.Error)
			}
		}
	}
	if err != nil {
		msg := strings.TrimSpace(errb.String())
		if msg == "" {
			msg = err.Error()
		}
		return res, errors.New("独立更新进程失败: " + msg)
	}
	return res, errors.New("独立更新进程返回无效结果")
}
