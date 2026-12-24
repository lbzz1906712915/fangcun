package repos

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"

	"github.com/fsnotify/fsnotify"

	"fangcun-guard/internal/catalog"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

// Repo 是配置表里的一条仓库记录：路径、远端地址、分支都在表里维护，代码不内置任何仓库地址。
type Repo struct {
	ID              string `json:"id"`
	Name            string `json:"name,omitempty"`
	Path            string `json:"path"`
	Remote          string `json:"remote"`
	Branch          string `json:"branch"`
	Enabled         bool   `json:"enabled"`
	DebounceSec     int    `json:"debounceSec,omitempty"`
	PullIntervalSec int    `json:"pullIntervalSec,omitempty"`
	AutoPull        *bool  `json:"autoPull,omitempty"`
	AutoPush        *bool  `json:"autoPush,omitempty"`
	CommitPrefix    string `json:"commitPrefix,omitempty"`
}

func (r Repo) autoPush() bool {
	return r.AutoPush == nil || *r.AutoPush
}

func (r Repo) autoPull() bool {
	return r.AutoPull == nil || *r.AutoPull
}

func (r Repo) debounce() time.Duration {
	if r.DebounceSec > 0 {
		return time.Duration(r.DebounceSec) * time.Second
	}
	return 2 * time.Second
}

func (r Repo) pullInterval() time.Duration {
	if r.PullIntervalSec > 0 {
		return time.Duration(r.PullIntervalSec) * time.Second
	}
	return 60 * time.Second
}

func (r Repo) commitPrefix() string {
	if strings.TrimSpace(r.CommitPrefix) != "" {
		return r.CommitPrefix
	}
	return "chore(sync): "
}

type Status struct {
	State       string `json:"state"`
	LastCheckAt string `json:"lastCheckAt,omitempty"`
	LastSyncAt  string `json:"lastSyncAt,omitempty"`
	LastCommit  string `json:"lastCommit,omitempty"`
	LastAction  string `json:"lastAction,omitempty"`
	LastError   string `json:"lastError,omitempty"`
	Dirty       bool   `json:"dirty,omitempty"`
}

type Service struct {
	store *catalog.File[Repo]
	bus   *kernel.Bus
	log   *kernel.Logger

	ctx     context.Context
	cancel  context.CancelFunc
	wg      sync.WaitGroup
	started bool
	lifeMu  sync.Mutex
	reload  chan struct{}

	statusMu sync.RWMutex
	status   map[string]Status
	locks    sync.Map // repo id -> *sync.Mutex
}

var (
	idRe     = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._-]*$`)
	branchRe = regexp.MustCompile(`^[A-Za-z0-9._/-]+$`)
	secretRe = []*regexp.Regexp{
		regexp.MustCompile(`-----BEGIN [A-Z ]*PRIVATE KEY-----`),
		regexp.MustCompile(`\b(ghp|gho|ghs|github_pat)_[A-Za-z0-9_]{20,}\b`),
		regexp.MustCompile(`\bAKIA[0-9A-Z]{16}\b`),
		regexp.MustCompile(`\bxox[baprs]-[A-Za-z0-9-]{20,}\b`),
	}
)

func validate(r Repo) error {
	if !idRe.MatchString(r.ID) {
		return errors.New("仓库 id 只能包含字母、数字、点、下划线和短横线")
	}
	if strings.TrimSpace(r.Path) == "" || !filepath.IsAbs(r.Path) {
		return errors.New("仓库 path 必须是绝对路径")
	}
	if strings.TrimSpace(r.Remote) == "" {
		return errors.New("仓库 remote 不能为空，请在配置表填写仓库地址")
	}
	if strings.ContainsAny(r.Remote, " \t\r\n") {
		return errors.New("仓库 remote 不能包含空白字符")
	}
	if !branchRe.MatchString(r.Branch) {
		return errors.New("仓库 branch 不能为空且只能包含字母、数字、._/-")
	}
	if r.DebounceSec < 0 || r.PullIntervalSec < 0 {
		return errors.New("debounceSec / pullIntervalSec 不能为负数")
	}
	return nil
}

func New(statePath string, bus *kernel.Bus, logger *kernel.Logger) (*Service, error) {
	store, err := catalog.Open(statePath, 1, []Repo{}, func(r Repo) string { return r.ID }, validate)
	if err != nil {
		return nil, err
	}
	return &Service{
		store:  store,
		bus:    bus,
		log:    logger,
		reload: make(chan struct{}, 1),
		status: map[string]Status{},
	}, nil
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/repos", "已对接仓库配置与同步状态", s.handleList)
	g.GET("/api/v1/repos/{id}", "读取单个仓库配置", s.handleGet)
	g.POST("/api/v1/repos", "新增或修改仓库配置（路径、远端地址、分支与同步开关）", s.handleUpsert)
	g.DELETE("/api/v1/repos/{id}", "移除仓库配置", s.handleDelete)
	g.POST("/api/v1/repos/{id}/sync", "立即同步仓库（拉取、提交并推送）", s.handleSync)
}

func (s *Service) Start() {
	s.lifeMu.Lock()
	if s.started {
		s.lifeMu.Unlock()
		return
	}
	s.ctx, s.cancel = context.WithCancel(context.Background())
	s.started = true
	ctx := s.ctx
	s.wg.Add(1)
	s.lifeMu.Unlock()
	go s.supervise(ctx)
}

func (s *Service) Stop() {
	s.lifeMu.Lock()
	if !s.started {
		s.lifeMu.Unlock()
		return
	}
	s.started = false
	cancel := s.cancel
	s.lifeMu.Unlock()
	if cancel != nil {
		cancel()
	}
	s.wg.Wait()
}

func (s *Service) supervise(ctx context.Context) {
	defer s.wg.Done()
	var wg sync.WaitGroup
	var cancel context.CancelFunc
	startWorkers := func() {
		if cancel != nil {
			cancel()
			wg.Wait()
		}
		wctx, c := context.WithCancel(ctx)
		cancel = c
		for _, repo := range s.store.List() {
			if !repo.Enabled {
				continue
			}
			wg.Add(1)
			go func(r Repo) {
				defer wg.Done()
				s.worker(wctx, r)
			}(repo)
		}
	}
	for {
		startWorkers()
		select {
		case <-ctx.Done():
			if cancel != nil {
				cancel()
			}
			wg.Wait()
			return
		case <-s.reload:
		}
	}
}

func (s *Service) signalReload() {
	select {
	case s.reload <- struct{}{}:
	default:
	}
}

func (s *Service) worker(ctx context.Context, repo Repo) {
	var watcher *fsnotify.Watcher
	if repo.autoPush() {
		if w, err := fsnotify.NewWatcher(); err == nil {
			if err := addWatchDirs(w, repo.Path); err != nil {
				s.logf("监听仓库目录失败 %s: %v", repo.ID, err)
				_ = w.Close()
			} else {
				watcher = w
				defer watcher.Close()
			}
		}
	}

	var events <-chan fsnotify.Event
	var errs <-chan error
	if watcher != nil {
		events = watcher.Events
		errs = watcher.Errors
	}

	// 启动即对齐一次：补推离线期间留下的提交，也吸收远端新提交。
	s.syncAndStore(ctx, repo, true)

	var timer *time.Timer
	var timerC <-chan time.Time
	resetTimer := func() {
		d := repo.debounce()
		if timer == nil {
			timer = time.NewTimer(d)
		} else {
			if !timer.Stop() {
				select {
				case <-timer.C:
				default:
				}
			}
			timer.Reset(d)
		}
		timerC = timer.C
	}
	defer func() {
		if timer != nil {
			timer.Stop()
		}
	}()

	poll := time.NewTicker(2 * time.Second)
	defer poll.Stop()
	pull := time.NewTicker(repo.pullInterval())
	defer pull.Stop()

	for {
		select {
		case <-ctx.Done():
			return
		case ev, ok := <-events:
			if !ok {
				events = nil
				continue
			}
			if ev.Op&(fsnotify.Write|fsnotify.Create|fsnotify.Remove|fsnotify.Rename) == 0 {
				continue
			}
			if ignoredEvent(ev.Name) {
				continue
			}
			if ev.Op&fsnotify.Create != 0 && watcher != nil {
				if info, err := os.Stat(ev.Name); err == nil && info.IsDir() {
					_ = addWatchDirs(watcher, ev.Name)
				}
			}
			resetTimer()
		case err, ok := <-errs:
			if !ok {
				errs = nil
				continue
			}
			s.logf("仓库监听出错 %s: %v", repo.ID, err)
		case <-timerC:
			timerC = nil
			s.syncAndStore(ctx, repo, true)
		case <-poll.C:
			// 监听建不起来（目录暂时缺失等）时用轮询兜底本地改动；正常监听走事件。
			if repo.autoPush() && watcher == nil && s.hasLocalChanges(ctx, repo.Path) {
				s.syncAndStore(ctx, repo, false)
			}
		case <-pull.C:
			if repo.autoPull() {
				s.syncAndStore(ctx, repo, true)
			}
		}
	}
}

func ignoredEvent(path string) bool {
	clean := filepath.ToSlash(path)
	return strings.Contains(clean, "/.git/") || strings.HasSuffix(clean, "/.git")
}

func skipWatchDir(name string) bool {
	switch name {
	case ".git", "node_modules", "__pycache__", ".venv", ".venv314", ".venv314s", "dist", "build", "target", "out":
		return true
	}
	return false
}

func addWatchDirs(w *fsnotify.Watcher, root string) error {
	return filepath.WalkDir(root, func(path string, d os.DirEntry, err error) error {
		if err != nil {
			return nil
		}
		if !d.IsDir() {
			return nil
		}
		if path != root && skipWatchDir(d.Name()) {
			return filepath.SkipDir
		}
		if err := w.Add(path); err != nil {
			return nil
		}
		return nil
	})
}

func (s *Service) lockFor(id string) *sync.Mutex {
	v, _ := s.locks.LoadOrStore(id, &sync.Mutex{})
	return v.(*sync.Mutex)
}

func (s *Service) syncAndStore(ctx context.Context, repo Repo, allowPull bool) {
	lock := s.lockFor(repo.ID)
	lock.Lock()
	defer lock.Unlock()
	if ctx.Err() != nil {
		return
	}
	st := s.syncRepo(ctx, repo, allowPull)
	s.setStatus(repo.ID, st)
	if s.bus != nil {
		if st.State == "error" {
			s.bus.Publish("repos.error", map[string]any{"id": repo.ID, "error": st.LastError})
		} else if st.LastAction != "" {
			s.bus.Publish("repos.synced", map[string]any{"id": repo.ID, "action": st.LastAction, "commit": st.LastCommit})
		}
	}
}

func (s *Service) syncRepo(ctx context.Context, repo Repo, allowPull bool) Status {
	now := func() string { return time.Now().Format(time.RFC3339) }
	st := Status{State: "syncing", LastCheckAt: now()}
	fail := func(msg string) Status {
		st.State = "error"
		st.LastError = truncate(msg, 500)
		st.LastCheckAt = now()
		return st
	}

	info, err := os.Stat(repo.Path)
	if err != nil || !info.IsDir() {
		return fail("仓库目录不存在或不是文件夹: " + repo.Path)
	}
	if _, err := os.Stat(filepath.Join(repo.Path, ".git")); err != nil {
		return fail("不是 Git 仓库: " + repo.Path)
	}
	branchOut, branchErrOut, gerr := git(ctx, repo.Path, 15*time.Second, "branch", "--show-current")
	if gerr != nil {
		return fail("读取当前分支失败: " + gitErr(gerr, branchOut, branchErrOut))
	}
	branch := strings.TrimSpace(branchOut)
	if branch == "" {
		return fail("仓库处于游离 HEAD，无法自动推送")
	}
	if branch != repo.Branch {
		return fail(fmt.Sprintf("当前分支 %s 与配置分支 %s 不一致", branch, repo.Branch))
	}

	var actions []string
	var fetchErr string
	remoteSHA := ""
	didFetch := false
	if allowPull && repo.autoPull() {
		didFetch = true
		out, errb, err := git(ctx, repo.Path, 60*time.Second, "fetch", "--quiet", repo.Remote, "refs/heads/"+repo.Branch)
		if err != nil {
			low := strings.ToLower(out + " " + errb)
			if !strings.Contains(low, "couldn't find remote ref") && !strings.Contains(low, "could not find remote ref") {
				fetchErr = "拉取远端失败: " + gitErr(err, out, errb)
			}
		} else if sha, _, e := git(ctx, repo.Path, 10*time.Second, "rev-parse", "--verify", "FETCH_HEAD"); e == nil {
			remoteSHA = strings.TrimSpace(sha)
		}
	}

	dirty, gerr := s.hasLocalChangesErr(ctx, repo.Path)
	if gerr != nil {
		return fail("读取工作区状态失败: " + gerr.Error())
	}
	st.Dirty = dirty
	commitMade := false
	if dirty && repo.autoPush() {
		if out, errb, err := git(ctx, repo.Path, 30*time.Second, "add", "-A"); err != nil {
			return fail("暂存改动失败: " + gitErr(err, out, errb))
		}
		stagedRaw, _, _ := git(ctx, repo.Path, 30*time.Second, "diff", "--cached", "--name-only", "-z")
		files := splitNul(stagedRaw)
		if len(files) == 0 {
			st.Dirty = false
		} else {
			if reason := s.blockedFiles(repo.Path, files); reason != "" {
				_, _, _ = git(ctx, repo.Path, 15*time.Second, "reset", "-q")
				return fail(reason)
			}
			msg := repo.commitPrefix() + time.Now().Format("2006-01-02 15:04:05") + fmt.Sprintf(" 自动同步 %d 个文件", len(files))
			args := []string{}
			if name, _, _ := git(ctx, repo.Path, 10*time.Second, "config", "user.name"); strings.TrimSpace(name) == "" {
				args = append(args, "-c", "user.name=方寸")
			}
			if email, _, _ := git(ctx, repo.Path, 10*time.Second, "config", "user.email"); strings.TrimSpace(email) == "" {
				args = append(args, "-c", "user.email=fangcun@local")
			}
			args = append(args, "commit", "-m", msg)
			out, errb, err := git(ctx, repo.Path, 30*time.Second, args...)
			if err != nil {
				low := strings.ToLower(out + " " + errb)
				if !strings.Contains(low, "nothing to commit") {
					_, _, _ = git(ctx, repo.Path, 15*time.Second, "reset", "-q")
					return fail("提交失败: " + gitErr(err, out, errb))
				}
			} else {
				commitMade = true
				st.Dirty = false
				actions = append(actions, "commit")
			}
		}
	}

	headSHA, _, _ := git(ctx, repo.Path, 10*time.Second, "rev-parse", "HEAD")
	headSHA = strings.TrimSpace(headSHA)
	if remoteSHA != "" && headSHA != "" && headSHA != remoteSHA {
		if _, _, err := git(ctx, repo.Path, 15*time.Second, "merge-base", "--is-ancestor", remoteSHA, "HEAD"); err == nil {
			// 本地领先远端，下面推送。
		} else if _, _, err := git(ctx, repo.Path, 15*time.Second, "merge-base", "--is-ancestor", "HEAD", remoteSHA); err == nil {
			if out, errb, err := git(ctx, repo.Path, 30*time.Second, "merge", "--ff-only", remoteSHA); err != nil {
				return fail("快进远端更新失败: " + gitErr(err, out, errb))
			}
			actions = append(actions, "pull")
			headSHA, _, _ = git(ctx, repo.Path, 10*time.Second, "rev-parse", "HEAD")
			headSHA = strings.TrimSpace(headSHA)
			remoteSHA = headSHA
		} else {
			if !repo.autoPush() {
				return fail("本地与远端分叉，跳过自动拉取")
			}
			if out, errb, err := git(ctx, repo.Path, 30*time.Second, "rebase", remoteSHA); err != nil {
				_, _, _ = git(ctx, repo.Path, 15*time.Second, "rebase", "--abort")
				return fail("与远端分叉且自动 rebase 失败（可能有冲突），请手工处理: " + gitErr(err, out, errb))
			}
			actions = append(actions, "rebase")
			headSHA, _, _ = git(ctx, repo.Path, 10*time.Second, "rev-parse", "HEAD")
			headSHA = strings.TrimSpace(headSHA)
		}
	}

	needPush := false
	if commitMade {
		needPush = true
	}
	if didFetch && remoteSHA != "" && headSHA != "" && headSHA != remoteSHA {
		needPush = true
	}
	if !didFetch && commitMade {
		needPush = true
	}
	if didFetch && remoteSHA == "" && headSHA != "" {
		// 远端还没有这个分支（新仓库首推）。
		needPush = true
	}
	if needPush && repo.autoPush() {
		out, errb, err := git(ctx, repo.Path, 90*time.Second, "push", "--quiet", repo.Remote, "HEAD:refs/heads/"+repo.Branch)
		if err != nil {
			msg := "推送失败: " + gitErr(err, out, errb)
			if fetchErr != "" {
				msg = fetchErr + "; " + msg
			}
			return fail(msg)
		}
		actions = append(actions, "push")
	}
	if len(actions) == 0 && fetchErr != "" {
		return fail(fetchErr)
	}

	if len(actions) > 0 {
		st.State = "synced"
		st.LastAction = strings.Join(actions, "+")
		st.LastSyncAt = now()
	} else {
		st.State = "idle"
	}
	if headSHA != "" {
		st.LastCommit = headSHA
		if len(headSHA) > 12 {
			st.LastCommit = headSHA[:12]
		}
	}
	st.LastError = ""
	st.LastCheckAt = now()
	return st
}

func (s *Service) hasLocalChanges(ctx context.Context, dir string) bool {
	dirty, err := s.hasLocalChangesErr(ctx, dir)
	return err == nil && dirty
}

func (s *Service) hasLocalChangesErr(ctx context.Context, dir string) (bool, error) {
	out, errb, err := git(ctx, dir, 20*time.Second, "status", "--porcelain=v1", "--untracked-files=all")
	if err != nil {
		return false, errors.New(gitErr(err, out, errb))
	}
	return strings.TrimSpace(out) != "", nil
}

func (s *Service) blockedFiles(dir string, files []string) string {
	for _, rel := range files {
		full := filepath.Join(dir, filepath.FromSlash(rel))
		info, err := os.Stat(full)
		if err != nil || info.IsDir() {
			continue
		}
		if info.Size() > 100*1024*1024 {
			return "文件超过 GitHub 单文件上限 100MB，已阻止提交: " + rel
		}
		if info.Size() > 400*1024 {
			continue
		}
		raw, err := os.ReadFile(full)
		if err != nil || bytes.IndexByte(raw[:minInt(len(raw), 4096)], 0) >= 0 {
			continue
		}
		for _, re := range secretRe {
			if re.Match(raw) {
				return "检测到疑似密钥内容，已阻止提交: " + rel
			}
		}
	}
	return ""
}

func minInt(a, b int) int {
	if a < b {
		return a
	}
	return b
}

func splitNul(raw string) []string {
	parts := strings.Split(raw, "\x00")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if p != "" {
			out = append(out, p)
		}
	}
	return out
}

func truncate(s string, n int) string {
	r := []rune(strings.TrimSpace(s))
	if len(r) <= n {
		return string(r)
	}
	return string(r[:n]) + "…"
}

func gitErr(err error, out, errb string) string {
	if strings.TrimSpace(errb) != "" {
		return truncate(errb, 400)
	}
	if strings.TrimSpace(out) != "" {
		return truncate(out, 400)
	}
	if err != nil {
		return err.Error()
	}
	return ""
}

func git(ctx context.Context, dir string, timeout time.Duration, args ...string) (string, string, error) {
	cctx, cancel := context.WithTimeout(ctx, timeout)
	defer cancel()
	cmdArgs := append([]string{"-C", dir}, args...)
	cmd := exec.CommandContext(cctx, "git", cmdArgs...)
	platform.HideConsole(cmd)
	cmd.Env = append(os.Environ(), "GIT_TERMINAL_PROMPT=0", "LC_ALL=C")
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

func (s *Service) logf(format string, args ...any) {
	if s.log != nil {
		s.log.Printf(format, args...)
	}
}

func (s *Service) setStatus(id string, st Status) {
	s.statusMu.Lock()
	s.status[id] = st
	s.statusMu.Unlock()
}

func (s *Service) getStatus(id string) Status {
	s.statusMu.RLock()
	st, ok := s.status[id]
	s.statusMu.RUnlock()
	if !ok {
		return Status{State: "idle"}
	}
	return st
}

func (s *Service) view(repo Repo) map[string]any {
	return map[string]any{
		"id":              repo.ID,
		"name":            repo.Name,
		"path":            repo.Path,
		"remote":          repo.Remote,
		"branch":          repo.Branch,
		"enabled":         repo.Enabled,
		"debounceSec":     int(repo.debounce() / time.Second),
		"pullIntervalSec": int(repo.pullInterval() / time.Second),
		"autoPull":        repo.autoPull(),
		"autoPush":        repo.autoPush(),
		"commitPrefix":    repo.commitPrefix(),
		"status":          s.getStatus(repo.ID),
	}
}

func (s *Service) ListViews() []map[string]any {
	items := s.store.List()
	out := make([]map[string]any, 0, len(items))
	for _, r := range items {
		out = append(out, s.view(r))
	}
	return out
}

func (s *Service) View(id string) (map[string]any, bool) {
	r, ok := s.store.Get(id)
	if !ok {
		return nil, false
	}
	return s.view(r), true
}

func (s *Service) SyncNow(ctx context.Context, id string) (map[string]any, error) {
	repo, ok := s.store.Get(id)
	if !ok {
		return nil, errors.New("没有这个仓库配置")
	}
	lock := s.lockFor(id)
	lock.Lock()
	defer lock.Unlock()
	st := s.syncRepo(ctx, repo, true)
	s.setStatus(id, st)
	if s.bus != nil && st.State != "error" && st.LastAction != "" {
		s.bus.Publish("repos.synced", map[string]any{"id": id, "action": st.LastAction, "commit": st.LastCommit})
	}
	if st.State == "error" {
		return s.view(repo), errors.New(st.LastError)
	}
	return s.view(repo), nil
}

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	items := s.ListViews()
	gateway.OK(w, map[string]any{"repos": items, "count": len(items)})
}

func (s *Service) handleGet(w http.ResponseWriter, r *http.Request) {
	v, ok := s.View(gateway.Param(r, "id"))
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个仓库配置")
		return
	}
	gateway.OK(w, map[string]any{"repo": v})
}

func (s *Service) handleUpsert(w http.ResponseWriter, r *http.Request) {
	var in Repo
	if err := gateway.DecodeJSON(r, &in); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-json", err.Error())
		return
	}
	in.ID = strings.TrimSpace(in.ID)
	in.Path = filepath.Clean(strings.TrimSpace(in.Path))
	in.Remote = strings.TrimSpace(in.Remote)
	in.Branch = strings.TrimSpace(in.Branch)
	in.Name = strings.TrimSpace(in.Name)
	if old, ok := s.store.Get(in.ID); ok {
		if in.Name == "" {
			in.Name = old.Name
		}
		if in.Path == "." || in.Path == "" {
			in.Path = old.Path
		}
		if in.Remote == "" {
			in.Remote = old.Remote
		}
		if in.Branch == "" {
			in.Branch = old.Branch
		}
		if in.AutoPull == nil {
			in.AutoPull = old.AutoPull
		}
		if in.AutoPush == nil {
			in.AutoPush = old.AutoPush
		}
		if in.DebounceSec == 0 {
			in.DebounceSec = old.DebounceSec
		}
		if in.PullIntervalSec == 0 {
			in.PullIntervalSec = old.PullIntervalSec
		}
		if in.CommitPrefix == "" {
			in.CommitPrefix = old.CommitPrefix
		}
	}
	if in.Name == "" {
		in.Name = in.ID
	}
	if in.Branch == "" {
		in.Branch = "main"
	}
	if in.DebounceSec == 0 {
		in.DebounceSec = 2
	}
	if in.PullIntervalSec == 0 {
		in.PullIntervalSec = 60
	}
	if err := validate(in); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "invalid-repo", err.Error())
		return
	}
	if err := s.store.Upsert(in); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
		return
	}
	s.statusMu.Lock()
	delete(s.status, in.ID)
	s.statusMu.Unlock()
	s.signalReload()
	if s.bus != nil {
		s.bus.Publish("repos.changed", map[string]any{"id": in.ID})
	}
	gateway.OK(w, map[string]any{"repo": s.view(in)})
}

func (s *Service) handleDelete(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	removed, err := s.store.Delete(id)
	if err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
		return
	}
	if !removed {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个仓库配置")
		return
	}
	s.statusMu.Lock()
	delete(s.status, id)
	s.statusMu.Unlock()
	s.signalReload()
	if s.bus != nil {
		s.bus.Publish("repos.changed", map[string]any{"id": id})
	}
	gateway.OK(w, map[string]any{"id": id})
}

func (s *Service) handleSync(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	view, err := s.SyncNow(r.Context(), id)
	if view == nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", err.Error())
		return
	}
	if err != nil {
		gateway.OK(w, map[string]any{"repo": view, "synced": false, "message": err.Error()})
		return
	}
	gateway.OK(w, map[string]any{"repo": view, "synced": true})
}
