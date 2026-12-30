// Package android 提供 Android 构建装机、无线配对与重连。
package android

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"sync"
	"time"

	"fangcun-guard/internal/feature/envs"
	"fangcun-guard/internal/gateway"
	"fangcun-guard/internal/kernel"
	"fangcun-guard/internal/platform"
)

type project struct {
	Key, Name, Root, APK, PackageName, Script, GradleTask string
}

type Service struct {
	aiRoot   string
	mu       sync.Mutex
	lastScan time.Time
}

func New() *Service { return &Service{aiRoot: kernel.AIRoot()} }

func (s *Service) Register(g *gateway.Gateway) {
	g.POST("/v1/android/pair", "无线调试配对并连接", s.handlePair)
	g.POST("/v1/android/reconnect", "无线调试自动重连", s.handleReconnect)
	g.POST("/v1/android/build", "构建并安装 Android APK", s.handleBuild)
}

func (s *Service) adbBin() string {
	for _, k := range []string{"FANGCUN_ADB_BIN", "GUARD_ADB_BIN"} {
		if v := strings.TrimSpace(os.Getenv(k)); v != "" {
			return v
		}
	}
	if bin, ok := envs.ResolveBin("android-sdk"); ok {
		return bin
	}
	runtimeDir := filepath.Join(s.aiRoot, "assets", "runtime", "android-sdk")
	if entries, err := os.ReadDir(runtimeDir); err == nil {
		for _, e := range entries {
			if !e.IsDir() || strings.Contains(e.Name(), ".prev-") {
				continue
			}
			p := filepath.Join(runtimeDir, e.Name(), "platform-tools", "adb")
			if st, err := os.Stat(p); err == nil && !st.IsDir() {
				return p
			}
		}
	}
	return "adb"
}

func (s *Service) projects() map[string]project {
	root := filepath.Join(s.aiRoot, "fangcun", "android")
	music := filepath.Join(s.aiRoot, "music")
	script, task := "build-install-debug.sh", ""
	if runtime.GOOS == "windows" {
		// Windows 没有构建机上的 zsh 包装脚本，直接走 Gradle；版本号推进与安装由本服务负责。
		script, task = "", ":app:assembleDebug"
	}
	return map[string]project{
		"service-manager": {Key: "service-manager", Name: "守护 服务管理器", Root: root,
			APK: "app/build/outputs/apk/debug/app-debug.apk", PackageName: "com.lbzz.servicemanager",
			Script: script, GradleTask: task},
		"music": {Key: "music", Name: "音乐（洛雪音源播放器）", Root: music,
			APK: "app/build/outputs/apk/debug/app-debug.apk", PackageName: "com.lbzz.music",
			GradleTask: ":app:assembleDebug"},
		"component-library": {Key: "component-library", Name: "组件库", Root: root,
			APK: "gallery/build/outputs/apk/debug/gallery-debug.apk", PackageName: "com.lbzz.componentlibrary",
			GradleTask: ":gallery:assembleDebug"},
		"browser": {Key: "browser", Name: "浏览器", Root: root,
			APK: "browser/build/outputs/apk/debug/browser-debug.apk", PackageName: "com.lbzz.browser",
			GradleTask: ":browser:assembleDebug"},
	}
}

func (s *Service) run(name string, args ...string) (string, string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	cmd := exec.CommandContext(ctx, name, args...)
	platform.HideConsole(cmd)
	var out, errb bytes.Buffer
	cmd.Stdout, cmd.Stderr = &out, &errb
	err := cmd.Run()
	return out.String(), errb.String(), err
}

func parseTransports(out string) []string {
	var list []string
	for _, line := range strings.Split(out, "\n") {
		line = strings.TrimSpace(line)
		if line == "" || strings.HasPrefix(line, "*") || strings.HasPrefix(line, "List of") {
			continue
		}
		fields := strings.Fields(line)
		if len(fields) >= 2 && fields[1] == "device" {
			list = append(list, fields[0])
		}
	}
	return list
}

func (s *Service) devices() ([]string, string, error) {
	out, errb, err := s.run(s.adbBin(), "devices")
	if err != nil {
		return nil, out + errb, err
	}
	return s.dedupeTransports(parseTransports(out)), out, nil
}

// dedupeTransports 同一台手机既在 IP:port 又在 mDNS 名称上在线时统一用 mDNS 名称，
// 并断开多余的 IP 连接，所有无线设备按同一套标识展示和装机。
func (s *Service) dedupeTransports(list []string) []string {
	if len(list) <= 1 {
		return list
	}
	type transportEntry struct {
		transport string
		serial    string
		mdns      bool
	}
	entries := make([]transportEntry, 0, len(list))
	for _, transport := range list {
		serial := transport
		if out, _, err := s.run(s.adbBin(), "-s", transport, "shell", "getprop", "ro.serialno"); err == nil {
			if cleaned := strings.TrimSpace(out); cleaned != "" {
				serial = cleaned
			}
		}
		entries = append(entries, transportEntry{transport: transport, serial: serial, mdns: isMDNSTransport(transport)})
	}
	chosen := map[string]transportEntry{}
	order := make([]string, 0, len(entries))
	for _, e := range entries {
		if cur, ok := chosen[e.serial]; !ok {
			chosen[e.serial] = e
			order = append(order, e.serial)
		} else if e.mdns && !cur.mdns {
			chosen[e.serial] = e
		}
	}
	out := make([]string, 0, len(order))
	for _, serial := range order {
		out = append(out, chosen[serial].transport)
	}
	for _, e := range entries {
		keep := chosen[e.serial]
		if e.transport == keep.transport || !keep.mdns {
			continue
		}
		if strings.Contains(e.transport, ":") && !isMDNSTransport(e.transport) {
			_, _, _ = s.run(s.adbBin(), "disconnect", e.transport)
		}
	}
	return out
}

func isMDNSTransport(transport string) bool {
	return strings.HasPrefix(transport, "adb-") && strings.Contains(transport, "._adb-tls-connect")
}

var hostRe = regexp.MustCompile(`^[A-Za-z0-9.:-]+$`)
var codeRe = regexp.MustCompile(`^\d{6}$`)

func (s *Service) handlePair(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	if err := gateway.DecodeJSON(r, &body); err != nil {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "请求体要是一段 JSON")
		return
	}
	str := func(keys ...string) string {
		for _, k := range keys {
			switch v := body[k].(type) {
			case string:
				if strings.TrimSpace(v) != "" {
					return strings.TrimSpace(v)
				}
			case float64:
				if v != 0 {
					return fmt.Sprintf("%.0f", v)
				}
			}
		}
		return ""
	}
	host, ppRaw, cpRaw, code := str("host", "address"), str("pairPort"), str("connectPort", "wirelessPort"), str("code", "pairCode")
	if host == "" || ppRaw == "" || cpRaw == "" || code == "" {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "host、pairPort、connectPort、code 均必填")
		return
	}
	if !hostRe.MatchString(host) {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "主机地址或端口无效")
		return
	}
	var pp, cp int
	if _, err := fmt.Sscanf(ppRaw, "%d", &pp); err != nil || pp < 1 || pp > 65535 {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "主机地址或端口无效")
		return
	}
	if _, err := fmt.Sscanf(cpRaw, "%d", &cp); err != nil || cp < 1 || cp > 65535 {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "主机地址或端口无效")
		return
	}
	if !codeRe.MatchString(code) {
		gateway.Fail(w, http.StatusBadRequest, "INVALID_ARGUMENT", "配对码必须是 6 位数字")
		return
	}
	pairOut, pairErr, pairRunErr := s.run(s.adbBin(), "pair", fmt.Sprintf("%s:%d", host, pp), code)
	if pairRunErr != nil {
		msg := strings.TrimSpace(pairErr + pairOut)
		if msg == "" {
			msg = "无线调试配对失败"
		}
		gateway.WriteJSON(w, http.StatusConflict, map[string]any{"ok": false, "error": map[string]any{"code": "PAIR_FAILED", "message": msg, "retryable": true, "details": map[string]any{"phase": "pair", "host": host, "port": pp}}})
		return
	}
	connOut, connErr, connRunErr := s.run(s.adbBin(), "connect", fmt.Sprintf("%s:%d", host, cp))
	if connRunErr != nil {
		msg := strings.TrimSpace(connErr + connOut)
		if msg == "" {
			msg = "无线调试连接失败"
		}
		gateway.WriteJSON(w, http.StatusConflict, map[string]any{"ok": false, "error": map[string]any{"code": "CONNECT_FAILED", "message": msg, "retryable": true, "details": map[string]any{"phase": "connect", "host": host, "port": cp}}})
		return
	}
	devices, _, _ := s.devices()
	gateway.OK(w, map[string]any{
		"ok": true, "paired": true, "connected": true, "host": host,
		"pairPort": pp, "connectPort": cp,
		"output": strings.TrimSpace(pairOut + connOut), "devices": devices,
	})
}

func (s *Service) handleReconnect(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	force := true
	if v, ok := body["force"].(bool); ok {
		force = v
	}
	_ = force
	s.mu.Lock()
	s.lastScan = time.Now()
	s.mu.Unlock()
	mdnsOut, _, _ := s.run(s.adbBin(), "mdns", "services")
	services := []string{}
	connected, failed, results := []string{}, []map[string]any{}, []map[string]any{}
	re := regexp.MustCompile(`(adb-[A-Za-z0-9]+-[A-Za-z0-9]+)\._adb-tls-connect\._tcp`)
	seen := map[string]bool{}
	for _, line := range strings.Split(mdnsOut, "\n") {
		m := re.FindAllStringSubmatch(line, -1)
		for _, g := range m {
			name := g[1]
			if seen[name] {
				continue
			}
			seen[name] = true
			services = append(services, name)
		}
	}
	for _, name := range services {
		out, errb, err := s.run(s.adbBin(), "connect", name)
		text := strings.TrimSpace(out + errb)
		if err == nil && strings.Contains(strings.ToLower(text), "connected") && !strings.Contains(strings.ToLower(text), "cannot") {
			connected = append(connected, name)
			results = append(results, map[string]any{"service": name, "endpoint": name, "ok": true, "detail": text})
		} else {
			if text != "" {
				failed = append(failed, map[string]any{"service": name, "reason": text})
			}
			results = append(results, map[string]any{"service": name, "endpoint": name, "ok": false, "detail": text})
		}
	}
	devices, raw, _ := s.devices()
	// 端口可能漂移：尝试 adb reconnect offline
	if len(devices) == 0 {
		_, _, _ = s.run(s.adbBin(), "reconnect")
		devices, raw, _ = s.devices()
	}
	version, _, _ := s.run(s.adbBin(), "version")
	gateway.OK(w, map[string]any{
		"ok": len(connected) > 0 || len(devices) > 0, "scanned": len(services), "services": services,
		"connected": connected, "failed": failed, "results": results, "mdnsRaw": strings.TrimSpace(mdnsOut),
		"adbServerRestarted": false, "adbVersion": strings.TrimSpace(version),
		"tcpProbe":  map[string]any{"ok": false, "error": "no endpoint"},
		"diagnosis": "", "adbDevicesRaw": strings.TrimSpace(raw)[:min(600, len(strings.TrimSpace(raw)))],
		"needsPairing": false, "at": time.Now().Format(time.RFC3339), "devices": devices,
		"note": "未授权/未配对时需要手机「使用配对码配对设备」的一次性配对码",
	})
}

func min(a, b int) int {
	if a < b {
		return a
	}
	return b
}

var versionCodeRe = regexp.MustCompile(`(?m)^(\s*versionCode\s*=\s*)(\d+)`)
var versionNameRe = regexp.MustCompile(`(?m)^(\s*versionName\s*=\s*")([^"]*)(")`)
var stampRe = regexp.MustCompile(`\.\d{12}$`)

func bumpVersion(root, apkRel, level string) (map[string]any, string, error) {
	module := strings.Split(apkRel, "/")[0]
	var file string
	for _, name := range []string{"build.gradle.kts", "build.gradle"} {
		p := filepath.Join(root, module, name)
		if st, err := os.Stat(p); err == nil && !st.IsDir() {
			file = p
			break
		}
	}
	if file == "" {
		return map[string]any{"bumped": false, "reason": "no-gradle-file"}, "", nil
	}
	raw, err := os.ReadFile(file)
	if err != nil {
		return nil, "", err
	}
	text := string(raw)
	cm := versionCodeRe.FindStringSubmatch(text)
	nm := versionNameRe.FindStringSubmatch(text)
	if cm == nil || nm == nil {
		return map[string]any{"bumped": false, "reason": "no-version-declaration"}, "", nil
	}
	var oldCode, major, minor, patch int
	fmt.Sscanf(cm[2], "%d", &oldCode)
	base := stampRe.ReplaceAllString(nm[2], "")
	var a, b, c int
	parts := strings.Split(base, ".")
	fmt.Sscanf(partOf(parts, 0), "%d", &a)
	fmt.Sscanf(partOf(parts, 1), "%d", &b)
	fmt.Sscanf(partOf(parts, 2), "%d", &c)
	major, minor, patch = a, b, c
	switch level {
	case "major":
		major, minor, patch = major+1, 0, 0
	case "minor":
		minor, patch = minor+1, 0
	default:
		patch++
	}
	newBase := fmt.Sprintf("%d.%d.%d", major, minor, patch)
	newName := fmt.Sprintf("%s.%s", newBase, time.Now().Format("200601021504"))
	newText := versionCodeRe.ReplaceAllString(text, "${1}"+fmt.Sprint(oldCode+1))
	newText = versionNameRe.ReplaceAllString(newText, "${1}"+newName+"${3}")
	if err := os.WriteFile(file, []byte(newText), 0o644); err != nil {
		return nil, "", err
	}
	return map[string]any{"bumped": true, "file": file, "versionCode": oldCode + 1, "versionName": newName,
		"base": newBase, "previousCode": oldCode, "previousName": nm[2]}, file, nil
}

func partOf(parts []string, i int) string {
	if i < len(parts) {
		return parts[i]
	}
	return "0"
}

func restoreVersion(file string, prev map[string]any) {
	if file == "" || prev == nil || prev["bumped"] != true {
		return
	}
	raw, err := os.ReadFile(file)
	if err != nil {
		return
	}
	text := string(raw)
	text = regexp.MustCompile(`(?m)^(\s*versionCode\s*=)\s*\d+`).ReplaceAllString(text, "${1} "+fmt.Sprint(intVal(prev["previousCode"])))
	prevName := fmt.Sprint(prev["previousName"])
	text = regexp.MustCompile(`(?m)^(\s*versionName\s*=\s*")[^"]*(")`).ReplaceAllString(text, "${1}"+prevName+"${2}")
	_ = os.WriteFile(file, []byte(text), 0o644)
}

func intVal(v any) int {
	switch x := v.(type) {
	case int:
		return x
	case float64:
		return int(x)
	}
	return 0
}

func publishAPK(aiRoot, key, name, pkg string, apk string, version map[string]any, level, updateType string) map[string]any {
	root := filepath.Join(aiRoot, "assets", "dl")
	_ = os.MkdirAll(root, 0o755)
	raw, err := os.ReadFile(apk)
	if err != nil {
		return map[string]any{"ok": false, "error": "artifact-not-found", "message": "构建产物不存在: " + apk}
	}
	latest := filepath.Join(root, key+"-latest.apk")
	tmp := latest + ".part"
	if err := os.WriteFile(tmp, raw, 0o644); err != nil {
		return map[string]any{"ok": false, "error": "publish-failed", "message": err.Error()}
	}
	if err := os.Rename(tmp, latest); err != nil {
		return map[string]any{"ok": false, "error": "publish-failed", "message": err.Error()}
	}
	sum := sha256.Sum256(raw)
	manifest := filepath.Join(root, "versions.json")
	var doc map[string]any
	if b, err := os.ReadFile(manifest); err == nil {
		_ = json.Unmarshal(b, &doc)
	}
	if doc == nil {
		doc = map[string]any{"schemaVersion": 1, "items": []any{}}
	}
	items, _ := doc["items"].([]any)
	entry := map[string]any{"project": key, "name": name, "packageName": pkg, "url": "/dl/" + key + "-latest.apk",
		"size": len(raw), "sha256": hex.EncodeToString(sum[:]),
		"publishedAt": time.Now().Format("2006-01-02T15:04:05-0700")}
	// 版本号与校验值必须以本次构建为准，更新通道才认得出新包；其余旧字段照留
	if code := intVal(version["versionCode"]); code > 0 {
		entry["versionCode"] = code
		entry["updateType"] = updateType
		if updateType == "optional" {
			// 非强制：旧客户端只认 minVersionCode，写成 1 才不会把老版本整屏拦住
			entry["minVersionCode"] = 1
		} else {
			entry["minVersionCode"] = code
		}
		if vn, _ := version["versionName"].(string); vn != "" {
			entry["versionName"] = vn
		}
		if level != "" {
			entry["bumpLevel"] = level
		}
	}
	for i, it := range items {
		if m, ok := it.(map[string]any); ok && m["project"] == key {
			for k, v := range m {
				if _, exists := entry[k]; !exists {
					entry[k] = v
				}
			}
			items = append(items[:i], items[i+1:]...)
			break
		}
	}
	items = append(items, entry)
	doc["items"] = items
	doc["updated"] = time.Now().Format("2006-01-02T15:04:05-0700")
	if out, err := json.MarshalIndent(doc, "", "  "); err == nil {
		_ = os.WriteFile(manifest+".part", append(out, '\n'), 0o644)
		_ = os.Rename(manifest+".part", manifest)
	}
	return map[string]any{"ok": true, "path": latest, "url": "/dl/" + key + "-latest.apk", "size": len(raw), "updateType": updateType}
}

func (s *Service) buildEnv(root string) []string {
	env := os.Environ()
	if bin, ok := envs.ResolveBin("jdk"); ok {
		env = append(env, "JAVA_HOME="+filepath.Dir(filepath.Dir(bin)))
	} else {
		javaHome := filepath.Join(s.aiRoot, "assets", "runtime", "jdk")
		if entries, err := os.ReadDir(javaHome); err == nil {
			for _, e := range entries {
				if e.IsDir() && !strings.Contains(e.Name(), ".prev-") {
					env = append(env, "JAVA_HOME="+filepath.Join(javaHome, e.Name(), "Contents", "Home"))
					break
				}
			}
		}
	}
	if bin, ok := envs.ResolveBin("android-sdk"); ok {
		env = append(env, "ANDROID_HOME="+filepath.Dir(filepath.Dir(bin)))
	} else {
		androidHome := filepath.Join(s.aiRoot, "assets", "runtime", "android-sdk")
		if entries, err := os.ReadDir(androidHome); err == nil {
			for _, e := range entries {
				if e.IsDir() && !strings.Contains(e.Name(), ".prev-") {
					env = append(env, "ANDROID_HOME="+filepath.Join(androidHome, e.Name()))
					break
				}
			}
		}
	}
	env = append(env, "GUARD_BUILD_ALLOW=1", "ADB="+s.adbBin())
	return env
}

func (s *Service) gradleBin() string {
	if bin, ok := envs.ResolveBin("gradle"); ok {
		return bin
	}
	name := "gradle"
	if runtime.GOOS == "windows" {
		name = "gradle.bat"
	}
	return filepath.Join(s.aiRoot, "assets", "runtime", "gradle", "9.9.2", "bin", name)
}

func manageableCommand(bin string, args ...string) (string, []string) {
	ext := strings.ToLower(filepath.Ext(bin))
	if runtime.GOOS == "windows" && (ext == ".bat" || ext == ".cmd") {
		return "cmd.exe", append([]string{"/c", bin}, args...)
	}
	return bin, args
}

func (s *Service) handleBuild(w http.ResponseWriter, r *http.Request) {
	var body map[string]any
	_ = gateway.DecodeJSON(r, &body)
	key := "service-manager"
	if v, ok := body["project"].(string); ok && strings.TrimSpace(v) != "" {
		key = strings.TrimSpace(v)
	}
	p, ok := s.projects()[key]
	if !ok {
		gateway.WriteJSON(w, http.StatusNotFound, map[string]any{"ok": false, "error": map[string]any{"code": "PROJECT_NOT_FOUND", "message": "不支持的项目: " + key}})
		return
	}
	level := "patch"
	if v, ok := body["bump"].(string); ok && strings.TrimSpace(v) != "" {
		level = strings.TrimSpace(strings.ToLower(v))
	}
	if level != "patch" && level != "minor" && level != "major" {
		gateway.WriteJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": map[string]any{"code": "INVALID_BUMP", "message": "bump 只能是 patch / minor / major"}})
		return
	}
	updateType, updateTypeSource := "", ""
	if v, ok := body["updateType"].(string); ok && strings.TrimSpace(v) != "" {
		updateType, updateTypeSource = strings.ToLower(strings.TrimSpace(v)), "explicit"
	} else if v, ok := body["force"].(bool); ok {
		if v {
			updateType = "force"
		} else {
			updateType = "optional"
		}
		updateTypeSource = "explicit"
	} else if level == "major" {
		// 不兼容的大版本会影响正常使用，构建链自动走强制更新
		updateType, updateTypeSource = "force", "bump-major"
	} else {
		// patch / minor 默认不强制，用户可取消继续用旧版
		updateType, updateTypeSource = "optional", "default-optional"
	}
	if updateType != "force" && updateType != "optional" {
		gateway.WriteJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": map[string]any{"code": "INVALID_UPDATE_TYPE", "message": "updateType 只能是 force / optional"}})
		return
	}
	version, verFile, _ := bumpVersion(p.Root, p.APK, level)
	var cmd *exec.Cmd
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
	defer cancel()
	buildOK := true
	var out, errb bytes.Buffer
	if p.GradleTask != "" {
		gradle := s.gradleBin()
		if _, err := os.Stat(gradle); err != nil {
			gradle = "gradle"
		}
		exe, args := manageableCommand(gradle, p.GradleTask, "--console=plain")
		cmd = exec.CommandContext(ctx, exe, args...)
	} else if runtime.GOOS == "windows" {
		gateway.WriteJSON(w, http.StatusBadRequest, map[string]any{"ok": false, "error": map[string]any{"code": "UNSUPPORTED", "message": "当前项目在 Windows 上未配置 Gradle 构建任务"}})
		return
	} else {
		cmd = exec.CommandContext(ctx, "/bin/zsh", filepath.Join(p.Root, p.Script), "--no-install")
	}
	platform.HideConsole(cmd)
	cmd.Dir = p.Root
	cmd.Env = s.buildEnv(p.Root)
	cmd.Stdout, cmd.Stderr = &out, &errb
	if err := cmd.Run(); err != nil {
		buildOK = false
	}
	// 停止 daemon
	stopExe, stopArgs := manageableCommand(s.gradleBin(), "--stop")
	_, _, _ = s.run(stopExe, stopArgs...)
	if !buildOK {
		restoreVersion(verFile, version)
		msg := strings.TrimSpace(errb.String() + "\n" + out.String())
		if len(msg) > 1200 {
			msg = msg[len(msg)-1200:]
		}
		status := http.StatusInternalServerError
		code := "BUILD_FAILED"
		if errors.Is(ctx.Err(), context.DeadlineExceeded) {
			status, code = http.StatusGatewayTimeout, "BUILD_TIMEOUT"
		}
		gateway.WriteJSON(w, status, map[string]any{"ok": false, "error": map[string]any{"code": code, "message": msg, "retryable": code == "BUILD_TIMEOUT"}})
		return
	}
	apk := filepath.Join(p.Root, filepath.FromSlash(p.APK))
	st, err := os.Stat(apk)
	if err != nil || st.IsDir() {
		restoreVersion(verFile, version)
		gateway.WriteJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": map[string]any{"code": "ARTIFACT_NOT_FOUND", "message": "APK不存在: " + p.APK}})
		return
	}
	published := publishAPK(s.aiRoot, key, p.Name, p.PackageName, apk, version, level, updateType)
	if published != nil {
		published["updateTypeSource"] = updateTypeSource
	}
	devices, _, _ := s.devices()
	serial, _ := body["deviceSerial"].(string)
	if serial == "" {
		if dev, ok := body["device"].(string); ok && strings.ToLower(strings.TrimSpace(dev)) != "all" {
			serial = strings.TrimSpace(dev)
		}
	}
	if len(devices) == 0 {
		destDir := filepath.Join(s.aiRoot, ".tmp", "apk")
		_ = os.MkdirAll(destDir, 0o755)
		dest := filepath.Join(destDir, fmt.Sprintf("%s-%s.apk", key, time.Now().Format("20060102-150405")))
		if raw, err := os.ReadFile(apk); err == nil {
			_ = os.WriteFile(dest, raw, 0o644)
			gateway.OK(w, map[string]any{
				"ok": true, "installed": false, "noDevice": true,
				"message":      "没有已连接设备：只构建未安装，安装包已放 " + dest,
				"artifactPath": dest, "artifactSize": len(raw), "published": published,
				"version": version, "project": key, "projectName": p.Name, "device": body["device"], "requestedDevice": serial,
				"buildExitCode": 0,
			})
			return
		}
	}
	installed := []string{}
	failed := []map[string]any{}
	var instOut, instErr strings.Builder
	targets := devices
	if serial != "" {
		targets = nil
		for _, d := range devices {
			if d == serial {
				targets = append(targets, d)
			}
		}
		if len(targets) == 0 {
			targets = []string{serial}
		}
	}
	for _, d := range targets {
		o, e, err := s.run(s.adbBin(), "-s", d, "install", "-r", apk)
		instOut.WriteString(o)
		instErr.WriteString(e)
		if err != nil && strings.Contains(e, "INSTALL_FAILED_USER_RESTRICTED") {
			remote := "/data/local/tmp/fangcun-install.apk"
			_, _, _ = s.run(s.adbBin(), "-s", d, "push", apk, remote)
			o2, e2, err2 := s.run(s.adbBin(), "-s", d, "shell", "pm", "install", "-r", remote)
			o, e, err = o2, e2, err2
			_, _, _ = s.run(s.adbBin(), "-s", d, "shell", "rm", "-f", remote)
		}
		if err != nil && (strings.Contains(e, "INSTALL_FAILED_DUPLICATE_PACKAGE") || strings.Contains(e, "INSTALL_FAILED_ALREADY_EXISTS")) {
			o2, e2, err2 := s.run(s.adbBin(), "-s", d, "install", "-r", "--no-streaming", apk)
			o, e, err = o2, e2, err2
		}
		if err != nil {
			failed = append(failed, map[string]any{"deviceSerial": d, "code": "INSTALL_FAILED", "message": strings.TrimSpace(e + o)})
			continue
		}
		installed = append(installed, d)
	}
	if len(installed) == 0 && len(failed) > 0 {
		gateway.WriteJSON(w, http.StatusInternalServerError, map[string]any{"ok": false, "error": map[string]any{"code": "INSTALL_FAILED", "message": "APK安装失败", "details": map[string]any{"failures": failed}}, "published": published, "version": version})
		return
	}
	gateway.OK(w, map[string]any{
		"ok": true, "installExitCode": 0, "installedDeviceIds": installed,
		"skippedDevices": []any{}, "failedDevices": failed,
		"stdout": instOut.String(), "stderr": instErr.String(),
		"rotationGuard": []any{}, "permissionGrants": []any{}, "launches": []any{},
		"published": published, "version": version, "project": key, "projectName": p.Name,
		"requestedDevice": serial, "buildExitCode": 0,
		"artifact": map[string]any{"kind": "apk", "relativePath": p.APK, "exists": true},
	})
}
