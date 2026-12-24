// Package model3d 多角度照片重建：照片上传、后台 worker 队列（同一时间一个任务）、
// 网格定标与模型文件下载。重建跑本机 macOS PhotogrammetrySession，输出 OBJ/STL/USDZ。
package model3d

import (
	"bufio"
	"crypto/rand"
	"encoding/binary"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/platform"
)

const (
	maxPhotos     = 80
	maxPhotoBytes = 40 << 20
	maxVideoBytes = 300 << 20
	maxTotalBytes = 1 << 30
)

type Job struct {
	ID        string     `json:"id"`
	Name      string     `json:"name"`
	Status    string     `json:"status"` // queued | running | done | failed
	Stage     string     `json:"stage"`
	Progress  float64    `json:"progress"`
	Message   string     `json:"message,omitempty"`
	Error     string     `json:"error,omitempty"`
	Detail    string     `json:"detail"`
	Photos    int        `json:"photos"`
	Videos    int        `json:"videos,omitempty"`
	ScaleMM   float64    `json:"scaleMm"`
	Axis      string     `json:"axis,omitempty"`
	Scaled    bool       `json:"scaled"`
	Dims      [3]float64 `json:"dims"`
	RawDims   [3]float64 `json:"rawDims"`
	CreatedAt string     `json:"createdAt"`
	UpdatedAt string     `json:"updatedAt"`
	ElapsedMs int64      `json:"elapsedMs,omitempty"`
	HasSTL    bool       `json:"hasStl"`
	HasOBJ    bool       `json:"hasObj"`
	HasUSDZ   bool       `json:"hasUsdz"`
}

type Service struct {
	root     string
	mu       sync.Mutex
	jobs     map[string]*Job
	procs    map[string]*exec.Cmd
	started  map[string]time.Time
	sem      chan struct{}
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

func New() *Service {
	root := strings.TrimSpace(os.Getenv("FANGCUN_MODEL3D_DIR"))
	if root == "" {
		root = filepath.Join(aiRoot(), "assets", "state", "model3d")
	}
	s := &Service{
		root:    root,
		jobs:    map[string]*Job{},
		procs:   map[string]*exec.Cmd{},
		started: map[string]time.Time{},
		sem:     make(chan struct{}, 1),
	}
	s.load()
	return s
}

func (s *Service) jobsDir() string { return filepath.Join(s.root, "jobs") }

func validID(id string) bool {
	if id == "" || len(id) > 64 {
		return false
	}
	for _, c := range id {
		if (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_' {
			continue
		}
		return false
	}
	return true
}

func (s *Service) jobDir(id string) string { return filepath.Join(s.jobsDir(), id) }

func (s *Service) load() {
	entries, err := os.ReadDir(s.jobsDir())
	if err != nil {
		return
	}
	for _, e := range entries {
		if !e.IsDir() || !validID(e.Name()) {
			continue
		}
		raw, err := os.ReadFile(filepath.Join(s.jobsDir(), e.Name(), "job.json"))
		if err != nil {
			continue
		}
		var j Job
		if json.Unmarshal(raw, &j) != nil || j.ID == "" {
			continue
		}
		if j.Status == "running" || j.Status == "queued" {
			j.Status = "failed"
			j.Error = "方寸服务重启，重建任务已中断"
			j.Stage = "failed"
		}
		s.jobs[j.ID] = &j
	}
}

func (s *Service) persistLocked(j *Job) {
	dir := s.jobDir(j.ID)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return
	}
	raw, err := json.MarshalIndent(j, "", "  ")
	if err != nil {
		return
	}
	tmp := filepath.Join(dir, ".job.json.tmp")
	if os.WriteFile(tmp, raw, 0o644) == nil {
		_ = os.Rename(tmp, filepath.Join(dir, "job.json"))
	}
}

func (s *Service) snapshot(id string) (Job, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	j, ok := s.jobs[id]
	if !ok {
		return Job{}, false
	}
	return *j, true
}

func (s *Service) update(id string, fn func(j *Job)) (Job, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	j, ok := s.jobs[id]
	if !ok {
		return Job{}, false
	}
	fn(j)
	j.UpdatedAt = time.Now().Format(time.RFC3339)
	s.persistLocked(j)
	return *j, true
}

func newJobID() string {
	b := make([]byte, 3)
	if _, err := rand.Read(b); err != nil {
		return time.Now().Format("20060102-150405")
	}
	return time.Now().Format("20060102-150405") + "-" + hex.EncodeToString(b)
}

func (s *Service) Register(g *gateway.Gateway) {
	g.GET("/api/v1/model3d/jobs", "3D 建模任务清单", s.handleList)
	g.POST("/api/v1/model3d/jobs", "3D 建模上传照片并创建任务（multipart，photos=多张图片）", s.handleCreate)
	g.GET("/api/v1/model3d/jobs/{id}", "3D 建模任务详情", s.handleGet)
	g.POST("/api/v1/model3d/jobs/{id}/scale", "3D 模型按已知边长定标（JSON: {axis, mm}）", s.handleScale)
	g.DELETE("/api/v1/model3d/jobs/{id}", "删除 3D 建模任务及其文件", s.handleDelete)
	g.GET("/api/v1/model3d/jobs/{id}/file/{name}", "下载 3D 模型文件（model.stl / model.obj / result.usdz）", s.handleFile)
	g.GET("/api/v1/model3d/jobs/{id}/result", "3D 建模任务结果清单（AI/脚本读取）", s.handleResult)
	g.GET("/api/v1/model3d/result/latest", "最新完成的 3D 建模结果清单", s.handleLatestResult)
}

func (s *Service) handleList(w http.ResponseWriter, _ *http.Request) {
	s.mu.Lock()
	items := make([]Job, 0, len(s.jobs))
	for _, j := range s.jobs {
		items = append(items, *j)
	}
	s.mu.Unlock()
	sort.Slice(items, func(i, k int) bool { return items[i].CreatedAt > items[k].CreatedAt })
	gateway.OK(w, map[string]any{"items": items, "maxPhotos": maxPhotos})
}

func (s *Service) handleGet(w http.ResponseWriter, r *http.Request) {
	j, ok := s.snapshot(gateway.Param(r, "id"))
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个建模任务")
		return
	}
	gateway.OK(w, map[string]any{"job": j})
}

func (s *Service) handleCreate(w http.ResponseWriter, r *http.Request) {
	mr, err := r.MultipartReader()
	if err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-upload", "需要 multipart/form-data 上传照片")
		return
	}
	id := newJobID()
	dir := s.jobDir(id)
	photosDir := filepath.Join(dir, "photos")
	if err := os.MkdirAll(photosDir, 0o755); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
		return
	}
	cleanup := true
	defer func() {
		if cleanup {
			_ = os.RemoveAll(dir)
		}
	}()

	detail := "medium"
	name := ""
	axis := "max"
	scaleMM := 0.0
	photos := 0
	videos := 0
	var total int64
	for {
		part, err := mr.NextPart()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			gateway.Fail(w, http.StatusBadRequest, "bad-upload", "上传流中断："+err.Error())
			return
		}
		formName := part.FormName()
		if (formName == "photos" || formName == "videos") && part.FileName() != "" {
			if photos+videos >= maxPhotos {
				part.Close()
				gateway.Fail(w, http.StatusBadRequest, "too-many-photos", fmt.Sprintf("最多上传 %d 个照片或视频", maxPhotos))
				return
			}
			ext := strings.ToLower(filepath.Ext(part.FileName()))
			isVideo := false
			switch ext {
			case ".jpg", ".jpeg", ".png", ".heic", ".heif", ".tif", ".tiff":
			case ".mp4", ".mov", ".m4v":
				isVideo = true
			default:
				ct := strings.ToLower(part.Header.Get("Content-Type"))
				switch {
				case strings.Contains(ct, "video/"):
					isVideo = true
					if strings.Contains(ct, "quicktime") {
						ext = ".mov"
					} else {
						ext = ".mp4"
					}
				case strings.Contains(ct, "png"):
					ext = ".png"
				case strings.Contains(ct, "heic"), strings.Contains(ct, "heif"):
					ext = ".heic"
				default:
					ext = ".jpg"
				}
			}
			limit := int64(maxPhotoBytes)
			if isVideo {
				limit = maxVideoBytes
			}
			idx := photos + videos + 1
			dst := filepath.Join(photosDir, fmt.Sprintf("%03d%s", idx, ext))
			f, err := os.Create(dst)
			if err != nil {
				part.Close()
				gateway.Fail(w, http.StatusInternalServerError, "save-failed", err.Error())
				return
			}
			n, copyErr := io.Copy(f, io.LimitReader(part, limit+1))
			f.Close()
			part.Close()
			if copyErr != nil {
				gateway.Fail(w, http.StatusBadRequest, "bad-upload", "文件写入失败："+copyErr.Error())
				return
			}
			if n == 0 || n > limit {
				if isVideo {
					gateway.Fail(w, http.StatusBadRequest, "video-too-large", "单段视频不能超过 300MB")
				} else {
					gateway.Fail(w, http.StatusBadRequest, "photo-too-large", "单张照片不能超过 40MB")
				}
				return
			}
			total += n
			if total > maxTotalBytes {
				gateway.Fail(w, http.StatusBadRequest, "upload-too-large", "照片和视频总大小超过 1GB")
				return
			}
			if isVideo {
				videos++
			} else {
				photos++
			}
			continue
		}
		raw, _ := io.ReadAll(io.LimitReader(part, 4096))
		part.Close()
		val := strings.TrimSpace(string(raw))
		switch formName {
		case "detail":
			if val == "reduced" || val == "medium" || val == "full" {
				detail = val
			}
		case "name":
			name = val
		case "axis":
			if val == "max" || val == "x" || val == "y" || val == "z" {
				axis = val
			}
		case "scale_mm":
			if f, err := strconv.ParseFloat(val, 64); err == nil {
				scaleMM = f
			}
		}
	}
	if photos == 0 && videos == 0 {
		gateway.Fail(w, http.StatusBadRequest, "too-few-photos", "至少上传照片或一段视频")
		return
	}
	if videos == 0 && photos < 4 {
		gateway.Fail(w, http.StatusBadRequest, "too-few-photos", "至少需要 4 张不同角度的照片（或改为上传一段视频）")
		return
	}
	if scaleMM < 0 || math.IsNaN(scaleMM) || math.IsInf(scaleMM, 0) {
		gateway.Fail(w, http.StatusBadRequest, "bad-scale", "定标尺寸必须是正数（毫米）")
		return
	}
	if name == "" {
		if videos > 0 && photos == 0 {
			name = time.Now().Format("01-02 15:04") + " 视频扫描"
		} else {
			name = time.Now().Format("01-02 15:04") + " 扫描"
		}
	}
	if len([]rune(name)) > 40 {
		name = string([]rune(name)[:40])
	}
	now := time.Now().Format(time.RFC3339)
	j := &Job{
		ID: id, Name: name, Status: "queued", Stage: "queued", Detail: detail,
		Photos: photos, Videos: videos, ScaleMM: scaleMM, Axis: axis, CreatedAt: now, UpdatedAt: now,
	}
	s.mu.Lock()
	s.jobs[id] = j
	s.persistLocked(j)
	s.mu.Unlock()
	cleanup = false
	gateway.OK(w, map[string]any{"job": *j})
	go s.launch(id)
}

func (s *Service) launch(id string) {
	s.sem <- struct{}{}
	defer func() { <-s.sem }()
	if _, ok := s.snapshot(id); !ok {
		return
	}
	s.runWorker(id)
}

func (s *Service) workerPath() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_MODEL3D_WORKER")); v != "" {
		return v
	}
	candidates := []string{}
	if exe, err := os.Executable(); err == nil {
		candidates = append(candidates, filepath.Join(filepath.Dir(exe), "model3d-worker"))
	}
	candidates = append(candidates,
		filepath.Join(aiRoot(), "assets", "runtime", "model3d", "bin", "model3d-worker"),
	)
	for _, p := range candidates {
		if st, err := os.Stat(p); err == nil && !st.IsDir() {
			return p
		}
	}
	return candidates[len(candidates)-1]
}

func (s *Service) runWorker(id string) {
	dir := s.jobDir(id)
	photosDir := filepath.Join(dir, "photos")
	job, ok := s.snapshot(id)
	if !ok {
		return
	}
	start := time.Now()
	s.mu.Lock()
	s.started[id] = start
	s.mu.Unlock()
	if _, ok := s.update(id, func(j *Job) {
		j.Status = "running"
		j.Stage = "preparing"
		j.Progress = 0
		j.Error = ""
	}); !ok {
		return
	}
	logFile, _ := os.Create(filepath.Join(dir, "worker.log"))
	if logFile != nil {
		defer logFile.Close()
	}
	worker := s.workerPath()
	cmd := exec.Command(worker, photosDir, dir, job.Detail)
	platform.HideConsole(cmd)
	cmd.Dir = dir
	if logFile != nil {
		cmd.Stderr = logFile
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		s.fail(id, "启动重建进程失败："+err.Error(), start)
		return
	}
	if err := cmd.Start(); err != nil {
		s.fail(id, "启动重建进程失败："+err.Error(), start)
		return
	}
	s.mu.Lock()
	s.procs[id] = cmd
	s.mu.Unlock()

	var workerErr string
	scanner := bufio.NewScanner(stdout)
	scanner.Buffer(make([]byte, 64*1024), 4*1024*1024)
	for scanner.Scan() {
		var ev map[string]any
		if json.Unmarshal(scanner.Bytes(), &ev) != nil {
			continue
		}
		kind, _ := ev["event"].(string)
		switch kind {
		case "stage":
			stage, _ := ev["stage"].(string)
			var eta float64
			if v, ok := ev["etaSeconds"].(float64); ok {
				eta = v
			}
			s.update(id, func(j *Job) {
				j.Stage = stage
				if v, ok := ev["progress"].(float64); ok && v > j.Progress {
					j.Progress = v
				}
				if eta > 0 {
					j.Message = fmt.Sprintf("预计剩余 %d 秒", int(eta+0.5))
				} else if stage == "converting" {
					j.Message = "正在导出模型文件…"
				}
			})
		case "progress":
			if v, ok := ev["progress"].(float64); ok {
				s.update(id, func(j *Job) {
					if v > j.Progress {
						j.Progress = v
					}
				})
			}
		case "log":
			if msg, _ := ev["message"].(string); msg != "" {
				s.update(id, func(j *Job) { j.Message = msg })
			}
		case "error":
			workerErr, _ = ev["message"].(string)
		}
	}
	waitErr := cmd.Wait()
	s.mu.Lock()
	delete(s.procs, id)
	s.mu.Unlock()
	if _, ok := s.snapshot(id); !ok {
		return
	}
	if waitErr != nil || workerErr != "" {
		if workerErr == "" {
			workerErr = "重建进程退出：" + waitErr.Error()
		}
		s.fail(id, workerErr, start)
		return
	}
	s.finish(id, start)
}

func (s *Service) fail(id, msg string, start time.Time) {
	s.update(id, func(j *Job) {
		j.Status = "failed"
		j.Stage = "failed"
		j.Error = msg
		j.Message = ""
		j.ElapsedMs = time.Since(start).Milliseconds()
	})
}

func (s *Service) finish(id string, start time.Time) {
	dir := s.jobDir(id)
	rawSTL := filepath.Join(dir, "raw.stl")
	rawOBJ := filepath.Join(dir, "raw.obj")
	usdz := filepath.Join(dir, "result.usdz")
	lo, hi, err := stlBBox(rawSTL)
	if err != nil {
		s.fail(id, "读取重建网格失败："+err.Error(), start)
		return
	}
	if _, err := os.Stat(rawOBJ); err != nil {
		s.fail(id, "重建没有生成 OBJ 网格", start)
		return
	}
	job, ok := s.snapshot(id)
	if !ok {
		return
	}
	rawDims := [3]float64{hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]}
	axis := job.Axis
	if axis == "" {
		axis = "max"
	}
	target := job.ScaleMM
	if target <= 0 {
		axis = "unit"
		target = 0
	}
	idx := axisIndex(axis, rawDims)
	factor := 1.0
	if target > 0 {
		if rawDims[idx] <= 0 {
			s.fail(id, "模型尺寸无效，无法定标", start)
			return
		}
		factor = target / rawDims[idx]
	}
	if err := writeModelFiles(dir, rawOBJ, rawSTL, factor); err != nil {
		s.fail(id, "导出模型失败："+err.Error(), start)
		return
	}
	dims := [3]float64{rawDims[0] * factor, rawDims[1] * factor, rawDims[2] * factor}
	if _, ok := s.update(id, func(j *Job) {
		j.Status = "done"
		j.Stage = "done"
		j.Progress = 1
		j.Message = ""
		j.Error = ""
		j.RawDims = rawDims
		j.Dims = dims
		j.Scaled = target > 0
		j.Axis = axis
		if target > 0 {
			j.ScaleMM = target
		}
		j.ElapsedMs = time.Since(start).Milliseconds()
		j.HasSTL = true
		j.HasOBJ = true
		_, statErr := os.Stat(usdz)
		j.HasUSDZ = statErr == nil
	}); ok {
		s.writeResult(id)
	}
}

func axisIndex(axis string, dims [3]float64) int {
	switch axis {
	case "x":
		return 0
	case "y":
		return 1
	case "z":
		return 2
	default:
		idx := 0
		for i := 1; i < 3; i++ {
			if dims[i] > dims[idx] {
				idx = i
			}
		}
		return idx
	}
}

func writeModelFiles(dir, rawOBJ, rawSTL string, factor float64) error {
	objOut := filepath.Join(dir, "model.obj")
	stlOut := filepath.Join(dir, "model.stl")
	if err := scaleOBJ(rawOBJ, objOut, factor); err != nil {
		return err
	}
	if err := scaleSTL(rawSTL, stlOut, factor); err != nil {
		return err
	}
	return nil
}

func stlBBox(path string) ([3]float64, [3]float64, error) {
	var lo, hi [3]float64
	data, err := os.ReadFile(path)
	if err != nil {
		return lo, hi, err
	}
	if len(data) < 84 {
		return lo, hi, errors.New("STL 文件过短")
	}
	n := int(binary.LittleEndian.Uint32(data[80:84]))
	if n <= 0 || len(data) < 84+n*50 {
		return lo, hi, errors.New("STL 三角面数量无效")
	}
	first := true
	for i := 0; i < n; i++ {
		base := 84 + i*50
		for v := 0; v < 3; v++ {
			off := base + 12 + v*12
			for a := 0; a < 3; a++ {
				f := float64(math.Float32frombits(binary.LittleEndian.Uint32(data[off+a*4:])))
				if first {
					lo[a], hi[a] = f, f
				} else {
					if f < lo[a] {
						lo[a] = f
					}
					if f > hi[a] {
						hi[a] = f
					}
				}
			}
			first = false
		}
	}
	return lo, hi, nil
}

func scaleSTL(rawPath, outPath string, factor float64) error {
	data, err := os.ReadFile(rawPath)
	if err != nil {
		return err
	}
	if len(data) < 84 {
		return errors.New("STL 文件过短")
	}
	n := int(binary.LittleEndian.Uint32(data[80:84]))
	if n <= 0 || len(data) < 84+n*50 {
		return errors.New("STL 三角面数量无效")
	}
	out := make([]byte, len(data))
	copy(out, data)
	for i := 0; i < n; i++ {
		base := 84 + i*50
		for v := 0; v < 3; v++ {
			off := base + 12 + v*12
			for a := 0; a < 3; a++ {
				f := float64(math.Float32frombits(binary.LittleEndian.Uint32(out[off+a*4:])))
				bits := math.Float32bits(float32(f * factor))
				binary.LittleEndian.PutUint32(out[off+a*4:], bits)
			}
		}
	}
	return os.WriteFile(outPath, out, 0o644)
}

func scaleOBJ(rawPath, outPath string, factor float64) error {
	in, err := os.Open(rawPath)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(outPath)
	if err != nil {
		return err
	}
	defer out.Close()
	bw := bufio.NewWriterSize(out, 256*1024)
	defer bw.Flush()
	scanner := bufio.NewScanner(in)
	scanner.Buffer(make([]byte, 64*1024), 4*1024*1024)
	for scanner.Scan() {
		line := scanner.Text()
		switch {
		case strings.HasPrefix(line, "mtllib "), strings.HasPrefix(line, "usemtl "), strings.HasPrefix(line, "map_"):
			continue
		case strings.HasPrefix(line, "v "):
			fields := strings.Fields(line)
			if len(fields) >= 4 {
				x, e1 := strconv.ParseFloat(fields[1], 64)
				y, e2 := strconv.ParseFloat(fields[2], 64)
				z, e3 := strconv.ParseFloat(fields[3], 64)
				if e1 == nil && e2 == nil && e3 == nil {
					fmt.Fprintf(bw, "v %.7g %.7g %.7g\n", x*factor, y*factor, z*factor)
					continue
				}
			}
			bw.WriteString(line)
			bw.WriteByte('\n')
		default:
			bw.WriteString(line)
			bw.WriteByte('\n')
		}
	}
	return scanner.Err()
}

func (s *Service) handleScale(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	var body struct {
		Axis string  `json:"axis"`
		MM   float64 `json:"mm"`
	}
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "bad-request", "要 {axis: max|x|y|z, mm: 毫米}")
		return
	}
	if body.MM <= 0 || math.IsNaN(body.MM) || math.IsInf(body.MM, 0) {
		gateway.Fail(w, http.StatusBadRequest, "bad-scale", "定标尺寸必须是正数（毫米）")
		return
	}
	axis := body.Axis
	switch axis {
	case "max", "x", "y", "z":
	default:
		gateway.Fail(w, http.StatusBadRequest, "bad-axis", "axis 只能是 max / x / y / z")
		return
	}
	j, ok := s.snapshot(id)
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个建模任务")
		return
	}
	if j.Status != "done" {
		gateway.Fail(w, http.StatusConflict, "not-ready", "任务还没完成，暂时不能定标")
		return
	}
	dir := s.jobDir(id)
	idx := axisIndex(axis, j.RawDims)
	if j.RawDims[idx] <= 0 {
		gateway.Fail(w, http.StatusConflict, "no-geometry", "模型尺寸无效，无法定标")
		return
	}
	factor := body.MM / j.RawDims[idx]
	if err := writeModelFiles(dir, filepath.Join(dir, "raw.obj"), filepath.Join(dir, "raw.stl"), factor); err != nil {
		gateway.Fail(w, http.StatusInternalServerError, "export-failed", err.Error())
		return
	}
	dims := [3]float64{j.RawDims[0] * factor, j.RawDims[1] * factor, j.RawDims[2] * factor}
	updated, _ := s.update(id, func(j *Job) {
		j.Axis = axis
		j.ScaleMM = body.MM
		j.Scaled = true
		j.Dims = dims
		j.HasSTL = true
		j.HasOBJ = true
	})
	if updated.ID != "" {
		s.writeResult(id)
	}
	gateway.OK(w, map[string]any{"job": updated})
}

func (s *Service) handleDelete(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	s.mu.Lock()
	_, ok := s.jobs[id]
	if ok {
		delete(s.jobs, id)
	}
	cmd := s.procs[id]
	delete(s.procs, id)
	delete(s.started, id)
	s.mu.Unlock()
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个建模任务")
		return
	}
	if cmd != nil && cmd.Process != nil {
		_ = cmd.Process.Kill()
	}
	_ = os.RemoveAll(s.jobDir(id))
	gateway.OK(w, map[string]any{"deleted": id})
}

func (s *Service) handleFile(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	name := gateway.Param(r, "name")
	if !validID(id) {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	allowed := name == "model.obj" || name == "model.stl" || name == "result.usdz"
	isPreview := false
	if strings.HasPrefix(name, "preview_") && strings.HasSuffix(name, ".jpg") {
		digits := strings.TrimSuffix(strings.TrimPrefix(name, "preview_"), ".jpg")
		if len(digits) == 2 {
			if n, err := strconv.Atoi(digits); err == nil && n >= 0 && n < 64 {
				isPreview = true
			}
		}
	}
	if !allowed && !isPreview {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个文件")
		return
	}
	f, err := os.Open(filepath.Join(s.jobDir(id), name))
	if err != nil {
		gateway.Fail(w, http.StatusNotFound, "not-found", "模型文件还没生成")
		return
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil || info.IsDir() {
		gateway.Fail(w, http.StatusNotFound, "not-found", "模型文件还没生成")
		return
	}
	download := r.URL.Query().Get("dl") == "1"
	switch {
	case isPreview:
		w.Header().Set("Content-Type", "image/jpeg")
		w.Header().Set("Content-Disposition", fmt.Sprintf(`inline; filename="%s"`, name))
	case download:
		if name == "result.usdz" {
			w.Header().Set("Content-Type", "model/vnd.usdz+zip")
		} else {
			w.Header().Set("Content-Type", "application/octet-stream")
		}
		w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s-%s"`, id, name))
	case name == "model.obj":
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		w.Header().Set("Content-Disposition", `inline; filename="model.obj"`)
	default:
		w.Header().Set("Content-Type", "model/vnd.usdz+zip")
		w.Header().Set("Content-Disposition", fmt.Sprintf(`inline; filename="%s"`, name))
	}
	w.Header().Set("Cache-Control", "no-cache")
	http.ServeContent(w, r, name, info.ModTime(), f)
}

func (s *Service) manifest(j *Job) map[string]any {
	dir := s.jobDir(j.ID)
	files := map[string]string{
		"stl":  fmt.Sprintf("/api/v1/model3d/jobs/%s/file/model.stl", j.ID),
		"obj":  fmt.Sprintf("/api/v1/model3d/jobs/%s/file/model.obj", j.ID),
		"usdz": fmt.Sprintf("/api/v1/model3d/jobs/%s/file/result.usdz", j.ID),
	}
	localFiles := map[string]string{
		"dir": dir,
		"stl": filepath.Join(dir, "model.stl"),
		"obj": filepath.Join(dir, "model.obj"),
	}
	previews := make([]string, 0, 16)
	localPreviews := make([]string, 0, 16)
	for i := 0; i < 16; i++ {
		name := fmt.Sprintf("preview_%02d.jpg", i)
		previews = append(previews, fmt.Sprintf("/api/v1/model3d/jobs/%s/file/%s", j.ID, name))
		localPreviews = append(localPreviews, filepath.Join(dir, name))
	}
	return map[string]any{
		"jobId":         j.ID,
		"name":          j.Name,
		"status":        j.Status,
		"createdAt":     j.CreatedAt,
		"updatedAt":     j.UpdatedAt,
		"elapsedMs":     j.ElapsedMs,
		"photos":        j.Photos,
		"videos":        j.Videos,
		"scaled":        j.Scaled,
		"scaleMm":       j.ScaleMM,
		"axis":          j.Axis,
		"dims":          j.Dims,
		"rawDims":       j.RawDims,
		"files":         files,
		"localFiles":    localFiles,
		"previews":      previews,
		"localPreviews": localPreviews,
	}
}

func (s *Service) writeResult(id string) {
	j, ok := s.snapshot(id)
	if !ok || j.Status != "done" || !validID(id) {
		return
	}
	raw, err := json.MarshalIndent(s.manifest(&j), "", "  ")
	if err != nil {
		return
	}
	dir := s.jobDir(id)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return
	}
	tmp := filepath.Join(dir, ".result.json.tmp")
	if os.WriteFile(tmp, append(raw, '\n'), 0o644) == nil {
		_ = os.Rename(tmp, filepath.Join(dir, "result.json"))
	}
}

func (s *Service) handleResult(w http.ResponseWriter, r *http.Request) {
	id := gateway.Param(r, "id")
	j, ok := s.snapshot(id)
	if !ok {
		gateway.Fail(w, http.StatusNotFound, "not-found", "没有这个建模任务")
		return
	}
	if j.Status != "done" {
		gateway.Fail(w, http.StatusConflict, "not-ready", "任务还没完成，暂时没有结果")
		return
	}
	s.writeResult(id)
	gateway.OK(w, map[string]any{"result": s.manifest(&j)})
}

func (s *Service) handleLatestResult(w http.ResponseWriter, _ *http.Request) {
	s.mu.Lock()
	var latest *Job
	for _, j := range s.jobs {
		if j.Status != "done" || !validID(j.ID) {
			continue
		}
		if latest == nil || j.UpdatedAt > latest.UpdatedAt {
			cp := *j
			latest = &cp
		}
	}
	s.mu.Unlock()
	if latest == nil {
		gateway.Fail(w, http.StatusNotFound, "no-result", "还没有已完成的建模任务")
		return
	}
	s.writeResult(latest.ID)
	gateway.OK(w, map[string]any{"result": s.manifest(latest)})
}
