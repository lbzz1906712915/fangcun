package agentrepo

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"time"

	"fangcun-guard/internal/platform"
)

const (
	DefaultRemote = "git@github.com:lbzz1906712915/Agent.git"
	DefaultBranch = "main"
)

type Config struct {
	GitBin     string
	RepoDir    string
	Remote     string
	Branch     string
	KeyPath    string
	KnownHosts string
	Home       string
}

func (c Config) sshCommand() string {
	root := filepath.Dir(filepath.Dir(c.GitBin))
	sshExe := filepath.Join(root, "usr", "bin", "ssh.exe")
	if _, err := os.Stat(sshExe); err != nil {
		sshExe = "ssh"
	}
	q := func(p string) string {
		p = filepath.ToSlash(p)
		return "'" + strings.ReplaceAll(p, "'", `'\''`) + "'"
	}
	parts := []string{
		q(sshExe),
		"-i", q(c.KeyPath),
		"-o", "IdentitiesOnly=yes",
		"-o", "StrictHostKeyChecking=accept-new",
		"-o", "UserKnownHostsFile=" + q(c.KnownHosts),
	}
	return strings.Join(parts, " ")
}

func (c Config) env() []string {
	env := append([]string{}, os.Environ()...)
	drop := map[string]bool{"GIT_TERMINAL_PROMPT": true, "GIT_SSH_COMMAND": true, "LC_ALL": true}
	out := env[:0]
	for _, kv := range env {
		key := kv
		if i := strings.IndexByte(kv, '='); i >= 0 {
			key = kv[:i]
		}
		if drop[key] {
			continue
		}
		out = append(out, kv)
	}
	out = append(out, "GIT_TERMINAL_PROMPT=0", "LC_ALL=C", "GIT_SSH_COMMAND="+c.sshCommand())
	if c.Home != "" {
		out = append(out, "HOME="+c.Home)
	}
	return out
}

func (c Config) git(ctx context.Context, timeout time.Duration, dir string, args ...string) (string, string, error) {
	cctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	all := []string{"-c", "core.quotepath=false"}
	if dir != "" {
		all = append(all, "-C", dir)
	}
	all = append(all, args...)
	cmd := exec.CommandContext(cctx, c.GitBin, all...)
	platform.HideConsole(cmd)
	cmd.Env = c.env()
	var out, errb bytes.Buffer
	cmd.Stdout = &out
	cmd.Stderr = &errb
	cmd.Stdin = nil
	err := cmd.Run()
	if cctx.Err() == context.DeadlineExceeded {
		err = errors.New("git 命令超时")
	}
	return strings.TrimRight(out.String(), "\r\n"), strings.TrimRight(errb.String(), "\r\n"), err
}

func shortErr(err error, out, errb string) string {
	msg := strings.TrimSpace(errb)
	if msg == "" {
		msg = strings.TrimSpace(out)
	}
	if msg == "" && err != nil {
		msg = err.Error()
	}
	r := []rune(msg)
	if len(r) > 400 {
		msg = string(r[:400]) + "…"
	}
	return msg
}

func headSHA(ctx context.Context, c Config) string {
	out, _, err := c.git(ctx, 10*time.Second, c.RepoDir, "rev-parse", "HEAD")
	if err != nil {
		return ""
	}
	return strings.TrimSpace(out)
}

func Pull(ctx context.Context, c Config) (bool, error) {
	if strings.TrimSpace(c.GitBin) == "" {
		return false, errors.New("内置 Git 尚未安装")
	}
	if strings.TrimSpace(c.RepoDir) == "" {
		return false, errors.New("Agent 仓库目录为空")
	}
	if strings.TrimSpace(c.Remote) == "" {
		c.Remote = DefaultRemote
	}
	if strings.TrimSpace(c.Branch) == "" {
		c.Branch = DefaultBranch
	}
	if c.Home == "" {
		c.Home, _ = os.UserHomeDir()
	}
	if c.KnownHosts == "" {
		c.KnownHosts = filepath.Join(filepath.Dir(c.RepoDir), "assets", "state", "agent-known-hosts")
	}
	if err := os.MkdirAll(filepath.Dir(c.KnownHosts), 0o755); err != nil {
		return false, err
	}
	if st, err := os.Stat(filepath.Join(c.RepoDir, ".git")); err != nil || st.IsDir() == false {
		if _, statErr := os.Stat(c.RepoDir); statErr == nil {
			backup := c.RepoDir + ".legacy-" + time.Now().Format("20060102-150405")
			if err := os.Rename(c.RepoDir, backup); err != nil {
				return false, fmt.Errorf("备份旧 Agent 目录失败: %v", err)
			}
		}
		if err := os.MkdirAll(filepath.Dir(c.RepoDir), 0o755); err != nil {
			return false, err
		}
		out, errb, err := c.git(ctx, 180*time.Second, "", "clone", "--branch", c.Branch, "--single-branch", c.Remote, c.RepoDir)
		if err != nil {
			return false, fmt.Errorf("克隆 Agent 仓库失败: %s", shortErr(err, out, errb))
		}
		_, _, _ = c.git(ctx, 10*time.Second, c.RepoDir, "config", "user.name", "方寸子机")
		_, _, _ = c.git(ctx, 10*time.Second, c.RepoDir, "config", "user.email", "submachine@local")
		return true, nil
	}
	before := headSHA(ctx, c)
	out, errb, err := c.git(ctx, 120*time.Second, c.RepoDir, "pull", "--rebase", "--autostash", "origin", c.Branch)
	if err != nil {
		_, _, _ = c.git(ctx, 10*time.Second, c.RepoDir, "rebase", "--abort")
		return false, fmt.Errorf("拉取 Agent 仓库失败: %s", shortErr(err, out, errb))
	}
	after := headSHA(ctx, c)
	return before != after, nil
}
