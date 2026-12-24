// Package manju 提供红果漫剧追更：Go 维护追更台账与更新判定，openhongguo Node 取数引擎由 Go 托管。
package manju

import (
	"bufio"
	"bytes"
	"crypto/sha1"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/platform"
)

const (
	followMax      = 300
	batchMax       = 30
	upcomingDays   = 8
	upcomingTTLSec = 20 * 60
	namedLookupMax = 10
)

type ManjuError struct {
	Code    string         `json:"code"`
	Message string         `json:"message"`
	Status  int            `json:"status"`
	Extra   map[string]any `json:"extra,omitempty"`
}

func (e *ManjuError) Error() string { return e.Message }

type Service struct {
	aiRoot        string
	mu            sync.Mutex
	callMu        sync.Mutex
	cmd           *exec.Cmd
	stdin         io.WriteCloser
	reader        *bufio.Reader
	seq           int
	upcomingAt    time.Time
	upcomingItems []map[string]any
}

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

func (s *Service) stateDir() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_STATE_DIR")); v != "" {
		return v
	}
	return filepath.Join(s.aiRoot, "assets", "state")
}

func (s *Service) followFile() string { return filepath.Join(s.stateDir(), "manju-follows.json") }
func (s *Service) runnerDir() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_MANJU_RUNNER_DIR")); v != "" {
		return v
	}
	return filepath.Join(s.aiRoot, "assets", "runtime", "manju-runner")
}
func (s *Service) nodeBin() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_NODE_BIN")); v != "" {
		return v
	}
	if bin, ok := envs.ResolveBin("node"); ok {
		return bin
	}
	p := filepath.Join(s.aiRoot, "assets", "runtime", "node", "v26.13.1", "bin", "node")
	if st, err := os.Stat(p); err == nil && !st.IsDir() {
		return p
	}
	return "node"
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/manju/follows", "红果漫剧追更清单", s.handleFollows)
	g.GET("/api/v1/manju/search", "搜红果漫剧（按游标翻页）", s.handleSearch)
	g.POST("/api/v1/manju/follow", "追更一部漫剧", s.handleFollow)
	g.POST("/api/v1/manju/unfollow", "取消追更", s.handleUnfollow)
	g.POST("/api/v1/manju/ack", "标记一部已看过", s.handleAck)
	g.POST("/api/v1/manju/covers", "按 id 补漫剧封面", s.handleCovers)
	g.POST("/api/v1/manju/check", "立即扫一遍追更清单", s.handleCheck)
}

// ---- runner ----

func (s *Service) stopRunnerLocked() {
	if s.stdin != nil {
		_ = s.stdin.Close()
	}
	if s.cmd != nil && s.cmd.Process != nil {
		_ = s.cmd.Process.Kill()
		_ = s.cmd.Wait()
	}
	s.cmd, s.stdin, s.reader = nil, nil, nil
}

func (s *Service) ensureRunnerLocked() error {
	if s.cmd != nil && s.cmd.Process != nil && s.cmd.ProcessState == nil {
		return nil
	}
	dir := s.runnerDir()
	entry := filepath.Join(dir, "index.mjs")
	if _, err := os.Stat(entry); err != nil {
		return &ManjuError{Code: "runner_missing", Message: "取数模块不存在：" + entry, Status: 500}
	}
	profile := filepath.Join(dir, "anon.json")
	cmd := exec.Command(s.nodeBin(), entry)
	platform.HideConsole(cmd)
	cmd.Dir = dir
	env := append([]string(nil), os.Environ()...)
	env = append(env, "MANJU_PROFILE="+profile)
	cmd.Env = env
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	cmd.Stderr = io.Discard
	if err := cmd.Start(); err != nil {
		return &ManjuError{Code: "runner_not_ready", Message: "红果取数服务没起来，稍后再试", Status: 503}
	}
	s.cmd, s.stdin = cmd, stdin
	s.reader = bufio.NewReaderSize(stdout, 1<<20)
	// 等 ready 事件
	deadline := time.Now().Add(90 * time.Second)
	for time.Now().Before(deadline) {
		line, err := s.reader.ReadString('\n')
		if err != nil {
			s.stopRunnerLocked()
			return &ManjuError{Code: "runner_not_ready", Message: "红果取数服务没起来，稍后再试", Status: 503}
		}
		var msg map[string]any
		if json.Unmarshal([]byte(strings.TrimSpace(line)), &msg) != nil {
			continue
		}
		if msg["event"] == "ready" {
			if ok, _ := msg["ok"].(bool); !ok {
				code := fmt.Sprint(msg["error"])
				message := fmt.Sprint(msg["message"])
				s.stopRunnerLocked()
				return &ManjuError{Code: "runner_not_ready", Message: "红果取数服务预热失败：" + code + ": " + message, Status: 503}
			}
			return nil
		}
	}
	s.stopRunnerLocked()
	return &ManjuError{Code: "runner_not_ready", Message: "红果取数服务没起来，稍后再试", Status: 503}
}

func (s *Service) call(op string, args map[string]any) (map[string]any, *ManjuError) {
	s.callMu.Lock()
	defer s.callMu.Unlock()
	if err := s.ensureRunnerLocked(); err != nil {
		if me, ok := err.(*ManjuError); ok {
			return nil, me
		}
		return nil, &ManjuError{Code: "runner_not_ready", Message: err.Error(), Status: 503}
	}
	s.seq++
	id := s.seq
	raw, _ := json.Marshal(map[string]any{"id": id, "op": op, "args": args})
	if _, err := s.stdin.Write(append(raw, '\n')); err != nil {
		s.stopRunnerLocked()
		return nil, &ManjuError{Code: "runner_exit", Message: "取数进程已断开：" + err.Error(), Status: 503}
	}
	type result struct {
		msg map[string]any
		err error
	}
	ch := make(chan result, 1)
	go func() {
		for {
			line, err := s.reader.ReadString('\n')
			if err != nil {
				ch <- result{nil, err}
				return
			}
			line = strings.TrimSpace(line)
			if line == "" {
				continue
			}
			var msg map[string]any
			if json.Unmarshal([]byte(line), &msg) != nil {
				continue
			}
			if msg["event"] == "ready" {
				continue
			}
			ch <- result{msg, nil}
			return
		}
	}()
	select {
	case r := <-ch:
		if r.err != nil {
			s.stopRunnerLocked()
			return nil, &ManjuError{Code: "runner_exit", Message: "取数进程已退出", Status: 503}
		}
		if r.msg["id"] == nil || int(num(r.msg["id"])) != id {
			return nil, &ManjuError{Code: "runner_exit", Message: "取数进程回包错位", Status: 503}
		}
		if ok, _ := r.msg["ok"].(bool); ok {
			data, _ := r.msg["data"].(map[string]any)
			if data == nil {
				data = map[string]any{}
			}
			return data, nil
		}
		code := str(r.msg["error"])
		if code == "" {
			code = "upstream"
		}
		return nil, &ManjuError{Code: code, Message: str(r.msg["message"]), Status: 502}
	case <-time.After(90 * time.Second):
		return nil, &ManjuError{Code: "timeout", Message: "红果那边没在时限内回话", Status: 504}
	}
}

func str(v any) string {
	if v == nil {
		return ""
	}
	if s, ok := v.(string); ok {
		return s
	}
	return fmt.Sprint(v)
}

func num(v any) float64 {
	switch x := v.(type) {
	case float64:
		return x
	case int:
		return float64(x)
	case int64:
		return float64(x)
	case json.Number:
		f, _ := x.Float64()
		return f
	case string:
		var f float64
		fmt.Sscanf(x, "%g", &f)
		return f
	}
	return 0
}

func integer(v any) int { return int(num(v)) }

// ---- ledger ----

func nowStr() string { return time.Now().Format("2006-01-02T15:04:05") }

func (s *Service) loadLedger() (map[string]any, error) {
	doc := map[string]any{"version": 1, "updatedAt": "", "follows": map[string]any{}}
	raw, err := os.ReadFile(s.followFile())
	if err != nil {
		return doc, nil
	}
	var in map[string]any
	if json.Unmarshal(raw, &in) != nil || in == nil {
		return doc, nil
	}
	if f, ok := in["follows"].(map[string]any); ok {
		doc["follows"] = f
	}
	if u, ok := in["updatedAt"]; ok {
		doc["updatedAt"] = u
	}
	return doc, nil
}

func (s *Service) saveLedger(doc map[string]any) error {
	doc["updatedAt"] = nowStr()
	p := s.followFile()
	if err := os.MkdirAll(filepath.Dir(p), 0o755); err != nil {
		return err
	}
	raw, _ := json.MarshalIndent(doc, "", "  ")
	tmp := filepath.Join(filepath.Dir(p), ".manju-follows.json.part")
	if err := os.WriteFile(tmp, raw, 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, p)
}

func cover(url string) string {
	marker := "/novel-pic/"
	if !strings.Contains(url, marker) {
		return url
	}
	rest := strings.SplitN(url, marker, 2)[1]
	rest = strings.SplitN(rest, "~", 2)[0]
	rest = strings.SplitN(rest, "?", 2)[0]
	if rest == "" {
		return url
	}
	return "https://p3-novel.byteimg.com/novel-pic/" + rest + "~tplv-shrink:400:0.image"
}

func cleanTitle(text string) string {
	var b strings.Builder
	for _, ch := range text {
		if strings.ContainsRune("，。！？、：；“”‘’（）【】《》·—…～", ch) {
			b.WriteRune(' ')
		} else {
			b.WriteRune(ch)
		}
	}
	return strings.Join(strings.Fields(b.String()), " ")
}

func normTitle(text string) string { return strings.ReplaceAll(cleanTitle(text), " ", "") }

var cnDigit = []rune("零一二三四五六七八九")

func seasonNamed(title string, idx int) bool {
	stripped := strings.TrimRight(title, " \t\r\n")
	tight := strings.ReplaceAll(stripped, " ", "")
	names := []string{fmt.Sprintf("第%d季", idx), fmt.Sprintf("第%d", idx)}
	if idx < 10 {
		names = append(names, fmt.Sprintf("第%c季", cnDigit[idx]))
	} else if idx == 10 {
		names = append(names, "第十季")
	} else if idx < 20 {
		names = append(names, fmt.Sprintf("第十%c季", cnDigit[idx-10]))
	}
	for _, n := range names {
		if strings.Contains(tight, n) {
			return true
		}
	}
	return strings.HasSuffix(stripped, fmt.Sprint(idx)) && !strings.HasSuffix(stripped, fmt.Sprintf("第%d", idx))
}

func bilipaiKeyword(entry map[string]any, seasonIndex int) string {
	title := cleanTitle(str(entry["title"]))
	idx := seasonIndex
	if idx == 0 {
		idx = integer(entry["seasonIndex"])
	}
	if idx <= 1 {
		return title
	}
	if seasonNamed(title, idx) {
		return cleanTitle(title)
	}
	base := str(entry["albumTitle"])
	if base == "" {
		base = title
	}
	return fmt.Sprintf("%s 第%d季", cleanTitle(base), idx)
}

func decorate(entry map[string]any) map[string]any {
	lastSeason := integer(entry["lastSeasonIndex"])
	if lastSeason == 0 {
		lastSeason = 1
	}
	lastEps := integer(entry["lastEpisodeCount"])
	curSeason := integer(entry["seasonIndex"])
	if curSeason == 0 {
		curSeason = 1
	}
	curEps := integer(entry["episodeCount"])
	hasNew, _ := entry["hasNew"].(bool)
	viewed, _ := entry["viewed"].(bool)
	kind := ""
	if hasNew {
		if lastEps <= 0 && curEps > 0 {
			kind = "premiere"
		} else if curSeason > lastSeason {
			kind = "new-season"
		} else if curEps > lastEps {
			kind = "new-episodes"
		} else {
			kind = "ended"
		}
	}
	nextSeason := integer(entry["nextSeasonIndex"])
	displaySeason := curSeason
	if viewed && nextSeason != 0 && !hasNew {
		displaySeason = nextSeason
	}
	kw := bilipaiKeyword(entry, displaySeason)
	seasonLabel := ""
	if curSeason > 1 {
		seasonLabel = fmt.Sprintf("第%d季", curSeason)
	}
	nextLabel := ""
	if nextSeason > 1 {
		nextLabel = fmt.Sprintf("第%d季", nextSeason)
	}
	newEps := 0
	if curSeason == lastSeason && curEps > lastEps {
		newEps = curEps - lastEps
	}
	return map[string]any{
		"id": entry["id"], "albumId": entry["albumId"], "title": entry["title"], "cover": cover(str(entry["cover"])),
		"seasonIndex": curSeason, "seasonLabel": seasonLabel, "episodeCount": curEps,
		"nextSeasonIndex": nextSeason, "nextSeasonLabel": nextLabel, "nextSeasonTitle": entry["nextSeasonTitle"],
		"displaySeasonIndex": displaySeason, "lastSeasonIndex": lastSeason, "lastEpisodeCount": lastEps,
		"seasonCount": func() int {
			n := integer(entry["seasonCount"])
			if n == 0 {
				return 1
			}
			return n
		}(),
		"status": entry["status"], "hasNew": hasNew, "viewed": viewed, "change": kind,
		"newEpisodes": newEps, "checkedAt": entry["checkedAt"],
		"pending": entry["pending"] == true, "needLookup": entry["needLookup"] == true,
		"premiereAt": entry["premiereAt"], "reserveCount": entry["reserveCount"], "keyword": kw,
		"bilipai":  "bilipai://search?keyword=" + url.QueryEscape(kw),
		"fallback": "https://search.bilibili.com/all?keyword=" + url.QueryEscape(kw),
	}
}

func (s *Service) followsPayload() map[string]any {
	s.mu.Lock()
	doc, _ := s.loadLedger()
	s.mu.Unlock()
	follows, _ := doc["follows"].(map[string]any)
	items := []map[string]any{}
	for _, v := range follows {
		if m, ok := v.(map[string]any); ok {
			items = append(items, decorate(m))
		}
	}
	sort.SliceStable(items, func(i, j int) bool {
		ai, aj := str(items[i]["checkedAt"]), str(items[j]["checkedAt"])
		if ai != aj {
			return ai > aj
		}
		return false
	})
	sort.SliceStable(items, func(i, j int) bool {
		vi, _ := items[i]["viewed"].(bool)
		vj, _ := items[j]["viewed"].(bool)
		return !vi && vj
	})
	fresh, unviewed := 0, 0
	for _, it := range items {
		if hn, _ := it["hasNew"].(bool); hn {
			fresh++
		}
		if v, _ := it["viewed"].(bool); !v {
			unviewed++
		}
	}
	return map[string]any{"items": items, "count": len(items), "freshCount": fresh, "unviewedCount": unviewed,
		"updatedAt": doc["updatedAt"], "serverTime": time.Now().UnixMilli()}
}

func (s *Service) handleFollows(w http.ResponseWriter, _ *http.Request) {
	gateway.OK(w, s.followsPayload())
}

func pickSeries(series map[string]any) map[string]any {
	curEps := integer(series["episodeCount"])
	curSeason := integer(series["seasonIndex"])
	if curSeason == 0 {
		curSeason = 1
	}
	album, _ := series["album"].(map[string]any)
	seasons, _ := album["seasons"].([]any)
	seasonCount := 1
	if len(seasons) > 0 {
		seasonCount = len(seasons)
	}
	title := str(series["title"])
	if album != nil {
		if t := str(album["title"]); t != "" {
			// keep series title initially
		}
	}
	bestSeasonIdx, bestSeasonEps := 0, 0
	var nxt map[string]any
	var seasonIds []string
	if len(seasons) > 0 {
		for _, it := range seasons {
			sm, ok := it.(map[string]any)
			if !ok {
				continue
			}
			idx := integer(sm["index"])
			if idx == 0 {
				idx = 1
			}
			if eps := integer(sm["episodeCount"]); eps > 0 && (idx > bestSeasonIdx || (idx == bestSeasonIdx && eps > bestSeasonEps)) {
				bestSeasonIdx, bestSeasonEps = idx, eps
			}
			if sid := str(sm["seriesId"]); sid != "" {
				seasonIds = append(seasonIds, sid)
			}
		}
		if bestSeasonIdx > 0 {
			curSeason, curEps = bestSeasonIdx, bestSeasonEps
			for _, it := range seasons {
				sm, _ := it.(map[string]any)
				if integer(sm["index"]) == bestSeasonIdx {
					if t := str(sm["title"]); t != "" {
						title = t
					}
				}
			}
		}
		for _, it := range seasons {
			sm, ok := it.(map[string]any)
			if !ok {
				continue
			}
			idx := integer(sm["index"])
			if idx > curSeason && integer(sm["episodeCount"]) <= 0 {
				if nxt == nil || idx < integer(nxt["index"]) {
					nxt = sm
				}
			}
		}
	}
	albumId := str(series["albumId"])
	if albumId == "" && album != nil {
		albumId = str(album["albumId"])
	}
	albumTitle := str(series["albumTitle"])
	if albumTitle == "" && album != nil {
		albumTitle = str(album["title"])
	}
	if albumTitle == "" {
		albumTitle = str(series["title"])
	}
	nextIdx, nextTitle := 0, ""
	if nxt != nil {
		nextIdx, nextTitle = integer(nxt["index"]), str(nxt["title"])
	}
	return map[string]any{
		"title": title, "albumTitle": albumTitle, "cover": cover(str(series["cover"])),
		"albumId": albumId, "seasonIndex": curSeason, "episodeCount": curEps,
		"seasonCount": seasonCount, "status": series["status"], "nextSeasonIndex": nextIdx,
		"nextSeasonTitle": nextTitle, "seasonIds": seasonIds,
	}
}

func (s *Service) upcoming(force bool) ([]map[string]any, *ManjuError) {
	s.mu.Lock()
	if !force && len(s.upcomingItems) > 0 && time.Since(s.upcomingAt) < upcomingTTLSec*time.Second {
		items := s.upcomingItems
		s.mu.Unlock()
		return items, nil
	}
	s.mu.Unlock()
	data, err := s.call("upcoming", map[string]any{"days": upcomingDays})
	if err != nil {
		return nil, err
	}
	raw, _ := data["items"].([]any)
	items := []map[string]any{}
	for _, it := range raw {
		if m, ok := it.(map[string]any); ok && str(m["id"]) != "" {
			items = append(items, m)
		}
	}
	s.mu.Lock()
	s.upcomingAt = time.Now()
	s.upcomingItems = items
	s.mu.Unlock()
	return items, nil
}

func (s *Service) follow(body map[string]any) (map[string]any, *ManjuError) {
	seriesID := strings.TrimSpace(str(body["id"]))
	wantTitle := cleanTitle(str(body["title"]))
	if seriesID == "" && wantTitle == "" {
		return nil, &ManjuError{Code: "invalid", Message: "缺少剧 id 或剧名", Status: 400}
	}
	publishedAt := str(body["premiereAt"])
	reserve := str(body["reserveCount"])
	if seriesID == "" {
		var hit map[string]any
		if items, err := s.upcoming(false); err == nil {
			for _, it := range items {
				if normTitle(str(it["title"])) == normTitle(wantTitle) {
					hit = it
					break
				}
			}
		}
		if hit == nil {
			return s.followByTitle(wantTitle)
		}
		seriesID = str(hit["id"])
		if v := str(hit["publishAt"]); v != "" {
			publishedAt = v
		}
		if v := str(hit["heat"]); v != "" {
			reserve = v
		}
	}
	s.mu.Lock()
	doc, _ := s.loadLedger()
	follows, _ := doc["follows"].(map[string]any)
	if existing, ok := follows[seriesID].(map[string]any); ok {
		s.mu.Unlock()
		return map[string]any{"ok": true, "item": decorate(existing), "existed": true}, nil
	}
	for _, old := range follows {
		if oldm, ok := old.(map[string]any); ok && wantTitle != "" && normTitle(str(oldm["title"])) == normTitle(wantTitle) {
			s.mu.Unlock()
			return map[string]any{"ok": true, "item": decorate(oldm), "existed": true}, nil
		}
	}
	if len(follows) >= followMax {
		s.mu.Unlock()
		return nil, &ManjuError{Code: "too_many", Message: fmt.Sprintf("追更清单满了（上限 %d 部）", followMax), Status: 409}
	}
	s.mu.Unlock()
	data, err := s.call("detail", map[string]any{"ids": []string{seriesID}, "withSeasons": true})
	if err != nil {
		return nil, err
	}
	items, _ := data["items"].([]any)
	if len(items) == 0 {
		return nil, &ManjuError{Code: "not_found", Message: "红果那边查不到这部剧", Status: 404}
	}
	item0, _ := items[0].(map[string]any)
	snap := pickSeries(item0)
	entry := map[string]any{}
	for k, v := range snap {
		entry[k] = v
	}
	entry["id"] = seriesID
	entry["lastSeasonIndex"] = snap["seasonIndex"]
	entry["lastEpisodeCount"] = snap["episodeCount"]
	entry["lastStatus"] = snap["status"]
	entry["hasNew"] = false
	entry["viewed"] = false
	entry["pending"] = integer(snap["episodeCount"]) <= 0
	entry["premiereAt"] = publishedAt
	entry["reserveCount"] = reserve
	entry["checkedAt"] = nowStr()
	entry["followedAt"] = nowStr()
	s.mu.Lock()
	doc, _ = s.loadLedger()
	follows, _ = doc["follows"].(map[string]any)
	if follows == nil {
		follows = map[string]any{}
		doc["follows"] = follows
	}
	for _, old := range follows {
		if oldm, ok := old.(map[string]any); ok {
			if snap["albumId"] != "" && str(oldm["albumId"]) == str(snap["albumId"]) {
				s.mu.Unlock()
				return map[string]any{"ok": true, "item": decorate(oldm), "existed": true}, nil
			}
			if ids, ok := oldm["seasonIds"].([]string); ok {
				for _, sid := range ids {
					if sid == seriesID {
						s.mu.Unlock()
						return map[string]any{"ok": true, "item": decorate(oldm), "existed": true}, nil
					}
				}
			}
		}
	}
	follows[seriesID] = entry
	_ = s.saveLedger(doc)
	s.mu.Unlock()
	return map[string]any{"ok": true, "item": decorate(entry), "existed": false}, nil
}

func (s *Service) followByTitle(title string) (map[string]any, *ManjuError) {
	h := sha1.Sum([]byte(normTitle(title)))
	key := "wait:" + hex.EncodeToString(h[:])[:16]
	s.mu.Lock()
	defer s.mu.Unlock()
	doc, _ := s.loadLedger()
	follows, _ := doc["follows"].(map[string]any)
	if follows == nil {
		follows = map[string]any{}
		doc["follows"] = follows
	}
	for _, old := range follows {
		if oldm, ok := old.(map[string]any); ok && normTitle(str(oldm["title"])) == normTitle(title) {
			return map[string]any{"ok": true, "item": decorate(oldm), "existed": true}, nil
		}
	}
	if existing, ok := follows[key].(map[string]any); ok {
		return map[string]any{"ok": true, "item": decorate(existing), "existed": true}, nil
	}
	if len(follows) >= followMax {
		return nil, &ManjuError{Code: "too_many", Message: fmt.Sprintf("追更清单满了（上限 %d 部）", followMax), Status: 409}
	}
	entry := map[string]any{
		"id": key, "title": title, "albumTitle": title, "cover": "", "albumId": "",
		"seasonIndex": 1, "episodeCount": 0, "seasonCount": 1, "status": nil, "seasonIds": []string{},
		"lastSeasonIndex": 1, "lastEpisodeCount": 0, "lastStatus": nil, "hasNew": false, "viewed": false,
		"pending": true, "needLookup": true, "premiereAt": "", "reserveCount": "",
		"checkedAt": nowStr(), "followedAt": nowStr(),
	}
	follows[key] = entry
	_ = s.saveLedger(doc)
	return map[string]any{"ok": true, "item": decorate(entry), "existed": false}, nil
}

func (s *Service) unfollow(id string) map[string]any {
	s.mu.Lock()
	defer s.mu.Unlock()
	doc, _ := s.loadLedger()
	follows, _ := doc["follows"].(map[string]any)
	if _, ok := follows[id]; !ok {
		return map[string]any{"ok": true, "removed": false}
	}
	delete(follows, id)
	_ = s.saveLedger(doc)
	return map[string]any{"ok": true, "removed": true}
}

func diffEntry(entry, snap map[string]any) {
	oldSeason := integer(entry["lastSeasonIndex"])
	if oldSeason == 0 {
		oldSeason = 1
	}
	oldEps := integer(entry["lastEpisodeCount"])
	newSeason := integer(snap["seasonIndex"])
	if newSeason == 0 {
		newSeason = 1
	}
	newEps := integer(snap["episodeCount"])
	for k, v := range snap {
		entry[k] = v
	}
	entry["checkedAt"] = nowStr()
	if newEps > 0 {
		entry["pending"] = false
	} else if entry["needLookup"] != true {
		entry["pending"] = true
	}
	hasNew, _ := entry["hasNew"].(bool)
	if newSeason > oldSeason || (newSeason == oldSeason && newEps > oldEps) {
		hasNew = true
	}
	if newEps > 0 && !hasNew && integer(entry["status"]) == 1 && integer(entry["lastStatus"]) == 0 && newEps == oldEps {
		hasNew = true
	}
	entry["hasNew"] = hasNew
	if hasNew {
		entry["viewed"] = false
	} else {
		entry["lastStatus"] = entry["status"]
	}
}

func (s *Service) adoptNamed(ids map[string]bool) {
	s.mu.Lock()
	doc, _ := s.loadLedger()
	follows, _ := doc["follows"].(map[string]any)
	var waiting []string
	for k, v := range follows {
		if m, ok := v.(map[string]any); ok && m["needLookup"] == true && (len(ids) == 0 || ids[k]) {
			waiting = append(waiting, k)
		}
	}
	s.mu.Unlock()
	if len(waiting) > namedLookupMax {
		waiting = waiting[:namedLookupMax]
	}
	for _, key := range waiting {
		s.mu.Lock()
		doc, _ := s.loadLedger()
		follows, _ := doc["follows"].(map[string]any)
		entry, _ := follows[key].(map[string]any)
		s.mu.Unlock()
		if entry == nil {
			continue
		}
		title := str(entry["title"])
		if title == "" {
			continue
		}
		data, err := s.call("search", map[string]any{"q": title, "cursor": ""})
		if err != nil {
			continue
		}
		want := normTitle(title)
		items, _ := data["items"].([]any)
		var hit map[string]any
		for _, it := range items {
			if m, ok := it.(map[string]any); ok && normTitle(str(m["title"])) == want && str(m["id"]) != "" {
				hit = m
				break
			}
		}
		if hit == nil {
			continue
		}
		got, err := s.call("detail", map[string]any{"ids": []string{str(hit["id"])}, "withSeasons": true})
		if err != nil {
			continue
		}
		gitems, _ := got["items"].([]any)
		if len(gitems) == 0 {
			continue
		}
		series, _ := gitems[0].(map[string]any)
		snap := pickSeries(series)
		s.mu.Lock()
		liveDoc, _ := s.loadLedger()
		liveFollows, _ := liveDoc["follows"].(map[string]any)
		live, ok := liveFollows[key].(map[string]any)
		if ok {
			delete(liveFollows, key)
			for k, v := range snap {
				live[k] = v
			}
			live["id"] = str(hit["id"])
			live["needLookup"] = false
			live["pending"] = integer(snap["episodeCount"]) <= 0
			live["foundAt"] = nowStr()
			liveFollows[str(hit["id"])] = live
			_ = s.saveLedger(liveDoc)
		}
		s.mu.Unlock()
	}
}

func (s *Service) check(ids map[string]bool) (map[string]any, *ManjuError) {
	s.adoptNamed(ids)
	s.mu.Lock()
	doc, _ := s.loadLedger()
	follows, _ := doc["follows"].(map[string]any)
	targets := []string{}
	snapshot := map[string]map[string]any{}
	for k, v := range follows {
		m, ok := v.(map[string]any)
		if !ok || (len(ids) > 0 && !ids[k]) {
			continue
		}
		targets = append(targets, k)
		cp := map[string]any{}
		for kk, vv := range m {
			cp[kk] = vv
		}
		snapshot[k] = cp
	}
	s.mu.Unlock()
	if len(snapshot) == 0 {
		return map[string]any{"ok": true, "checked": 0, "freshCount": 0, "items": []any{}}, nil
	}
	var wanted []string
	for k, v := range snapshot {
		if v["needLookup"] != true {
			wanted = append(wanted, k)
		}
	}
	got := map[string]map[string]any{}
	for i := 0; i < len(wanted); i += batchMax {
		chunk := wanted[i:]
		if len(chunk) > batchMax {
			chunk = chunk[:batchMax]
		}
		data, err := s.call("detail", map[string]any{"ids": chunk, "withSeasons": true})
		if err != nil {
			return nil, err
		}
		items, _ := data["items"].([]any)
		for _, it := range items {
			if m, ok := it.(map[string]any); ok {
				got[str(m["id"])] = m
			}
		}
	}
	fresh := 0
	s.mu.Lock()
	doc, _ = s.loadLedger()
	follows, _ = doc["follows"].(map[string]any)
	for sid, series := range got {
		live, ok := follows[sid].(map[string]any)
		if !ok {
			continue
		}
		diffEntry(live, pickSeries(series))
		if hn, _ := live["hasNew"].(bool); hn {
			fresh++
		}
	}
	_ = s.saveLedger(doc)
	items := []map[string]any{}
	for k, v := range follows {
		if _, ok := snapshot[k]; !ok {
			continue
		}
		if m, ok := v.(map[string]any); ok {
			items = append(items, decorate(m))
		}
	}
	s.mu.Unlock()
	return map[string]any{"ok": true, "checked": len(snapshot), "freshCount": fresh, "items": items}, nil
}

func (s *Service) ack(id string) (map[string]any, *ManjuError) {
	s.mu.Lock()
	defer s.mu.Unlock()
	doc, _ := s.loadLedger()
	follows, _ := doc["follows"].(map[string]any)
	entry, ok := follows[id].(map[string]any)
	if !ok {
		return nil, &ManjuError{Code: "not_found", Message: "不在追更清单里", Status: 404}
	}
	entry["lastSeasonIndex"] = integer(entry["seasonIndex"])
	if integer(entry["lastSeasonIndex"]) == 0 {
		entry["lastSeasonIndex"] = 1
	}
	entry["lastEpisodeCount"] = integer(entry["episodeCount"])
	entry["lastStatus"] = entry["status"]
	entry["hasNew"] = false
	entry["viewed"] = true
	entry["viewedAt"] = nowStr()
	_ = s.saveLedger(doc)
	return map[string]any{"ok": true, "item": decorate(entry)}, nil
}

func followKeys(s *Service) (map[string]bool, map[string]bool, map[string]bool) {
	ids, albums, titles := map[string]bool{}, map[string]bool{}, map[string]bool{}
	s.mu.Lock()
	doc, _ := s.loadLedger()
	s.mu.Unlock()
	follows, _ := doc["follows"].(map[string]any)
	for k, v := range follows {
		ids[k] = true
		m, _ := v.(map[string]any)
		if m == nil {
			continue
		}
		if a := str(m["albumId"]); a != "" {
			albums[a] = true
		}
		if t := str(m["title"]); t != "" {
			titles[normTitle(t)] = true
		}
		switch sids := m["seasonIds"].(type) {
		case []string:
			for _, sid := range sids {
				ids[sid] = true
			}
		case []any:
			for _, sid := range sids {
				ids[str(sid)] = true
			}
		}
	}
	return ids, albums, titles
}

func isFollowed(series map[string]any, ids, albums, titles map[string]bool) bool {
	if ids[str(series["id"])] {
		return true
	}
	if a := str(series["albumId"]); a != "" && albums[a] {
		return true
	}
	name := normTitle(str(series["title"]))
	return name != "" && titles[name]
}

func (s *Service) search(q, cursor string) (map[string]any, *ManjuError) {
	data, err := s.call("search", map[string]any{"q": q, "cursor": cursor})
	if err != nil {
		return nil, err
	}
	ids, albums, titles := followKeys(s)
	items := []map[string]any{}
	raw, _ := data["items"].([]any)
	have := map[string]bool{}
	for _, it := range raw {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		items = append(items, map[string]any{
			"id": m["id"], "title": str(m["title"]), "cover": cover(str(m["cover"])),
			"episodeCount": integer(m["episodeCount"]), "rightText": str(m["rightText"]),
			"followed": isFollowed(m, ids, albums, titles),
		})
		have[str(m["id"])] = true
	}
	if cursor == "" {
		kw := normTitle(q)
		pending := []map[string]any{}
		if kw != "" {
			if upcoming, err := s.upcoming(false); err == nil {
				for _, it := range upcoming {
					sid := str(it["id"])
					if sid == "" || have[sid] || !strings.Contains(normTitle(str(it["title"])), kw) {
						continue
					}
					pending = append(pending, map[string]any{
						"id": sid, "title": str(it["title"]), "cover": cover(str(it["cover"])),
						"episodeCount": 0, "rightText": "待播", "upcoming": true,
						"premiereAt": it["publishAt"], "reserveCount": it["heat"],
						"followed": isFollowed(it, ids, albums, titles),
					})
					have[sid] = true
				}
			}
		}
		items = append(pending, items...)
	}
	return map[string]any{"items": items, "count": len(items), "cursor": str(data["cursor"]), "hasMore": data["hasMore"] == true}, nil
}

// ---- handlers ----

func (s *Service) writeErr(w http.ResponseWriter, err *ManjuError) {
	if err == nil {
		err = &ManjuError{Code: "manju_failed", Message: "漫剧接口失败", Status: 502}
	}
	body := map[string]any{"ok": false, "error": err.Code, "message": err.Message}
	for k, v := range err.Extra {
		body[k] = v
	}
	gateway.WriteJSON(w, err.Status, body)
}

func decodeBody(r *http.Request) map[string]any {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	if body == nil {
		body = map[string]any{}
	}
	return body
}

func (s *Service) handleSearch(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	cursor := strings.TrimSpace(r.URL.Query().Get("cursor"))
	res, err := s.search(q, cursor)
	if err != nil {
		s.writeErr(w, err)
		return
	}
	gateway.WriteJSON(w, 200, res)
}

func (s *Service) handleFollow(w http.ResponseWriter, r *http.Request) {
	res, err := s.follow(decodeBody(r))
	if err != nil {
		s.writeErr(w, err)
		return
	}
	gateway.WriteJSON(w, 200, res)
}

func (s *Service) handleUnfollow(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(str(decodeBody(r)["id"]))
	if id == "" {
		s.writeErr(w, &ManjuError{Code: "invalid", Message: "缺少剧 id", Status: 400})
		return
	}
	gateway.WriteJSON(w, 200, s.unfollow(id))
}

func (s *Service) handleAck(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(str(decodeBody(r)["id"]))
	if id == "" {
		s.writeErr(w, &ManjuError{Code: "invalid", Message: "缺少剧 id", Status: 400})
		return
	}
	res, err := s.ack(id)
	if err != nil {
		s.writeErr(w, err)
		return
	}
	gateway.WriteJSON(w, 200, res)
}

func (s *Service) handleCovers(w http.ResponseWriter, r *http.Request) {
	body := decodeBody(r)
	raw, _ := body["ids"].([]any)
	wanted := []string{}
	for _, it := range raw {
		if sid := str(it); sid != "" && len(wanted) < 60 {
			wanted = append(wanted, sid)
		}
	}
	if len(wanted) == 0 {
		gateway.OK(w, map[string]any{"items": []any{}})
		return
	}
	data, err := s.call("covers", map[string]any{"ids": wanted})
	if err != nil {
		s.writeErr(w, err)
		return
	}
	items := []map[string]any{}
	rawItems, _ := data["items"].([]any)
	for _, it := range rawItems {
		if m, ok := it.(map[string]any); ok && str(m["id"]) != "" {
			items = append(items, map[string]any{"id": m["id"], "cover": cover(str(m["cover"]))})
		}
	}
	gateway.OK(w, map[string]any{"items": items})
}

func (s *Service) handleCheck(w http.ResponseWriter, r *http.Request) {
	ids := map[string]bool{}
	if body := decodeBody(r); body != nil {
		if arr, ok := body["ids"].([]any); ok {
			for _, it := range arr {
				if v := str(it); v != "" {
					ids[v] = true
				}
			}
		}
	}
	res, err := s.check(ids)
	if err != nil {
		s.writeErr(w, err)
		return
	}
	gateway.WriteJSON(w, 200, res)
}

var _ = bytes.NewBuffer
