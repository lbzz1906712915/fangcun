package envs

import (
	"encoding/json"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"time"

	"fangcun-guard/internal/kernel"
)

var providerClient = newHTTPClient(20 * time.Second)

var pgReleaseTagRe = regexp.MustCompile(`(?s)<entry>.*?<title>([^<]+)</title>`)

func httpJSON(u string, v any) error {
	req, err := http.NewRequest(http.MethodGet, u, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "fangcun-update-check/0.1")
	resp, err := providerClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	return json.NewDecoder(io.LimitReader(resp.Body, 4<<20)).Decode(v)
}

func httpText(u string) (string, error) {
	req, err := http.NewRequest(http.MethodGet, u, nil)
	if err != nil {
		return "", err
	}
	req.Header.Set("User-Agent", "fangcun-update-check/0.1")
	resp, err := providerClient.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	return string(raw), err
}

type ghAsset struct {
	Name               string `json:"name"`
	Size               int64  `json:"size"`
	Digest             string `json:"digest"`
	BrowserDownloadURL string `json:"browser_download_url"`
}

type ghRelease struct {
	TagName string    `json:"tag_name"`
	Assets  []ghAsset `json:"assets"`
}

func githubLatest(repo string) (ghRelease, error) {
	var rel ghRelease
	err := httpJSON("https://api.github.com/repos/"+repo+"/releases/latest", &rel)
	return rel, err
}

func digestSHA(asset ghAsset) string {
	return strings.TrimPrefix(strings.TrimSpace(asset.Digest), "sha256:")
}

func pickAsset(rel ghRelease, name string) (ghAsset, bool) {
	for _, a := range rel.Assets {
		if a.Name == name {
			return a, true
		}
	}
	return ghAsset{}, false
}

func platformKey() string { return runtime.GOOS + "-" + runtime.GOARCH }

func pyTargetTriple() string {
	switch runtime.GOOS {
	case "windows":
		if runtime.GOARCH == "arm64" {
			return "aarch64-pc-windows-msvc"
		}
		return "x86_64-pc-windows-msvc"
	case "darwin":
		return "aarch64-apple-darwin"
	}
	return runtime.GOARCH + "-" + runtime.GOOS
}

func providerRelease(rt Runtime) (Release, string, error) {
	switch rt.ID {
	case "git":
		rel, err := githubLatest("git-for-windows/git")
		if err != nil {
			return Release{}, "", err
		}
		ver := strings.TrimPrefix(rel.TagName, "v")
		want := "MinGit-" + strings.Replace(strings.TrimSuffix(ver, ".windows.2"), ".windows.", ".", 1) + "-64-bit.zip"
		name := ""
		for _, a := range rel.Assets {
			if strings.HasPrefix(a.Name, "MinGit-") && strings.HasSuffix(a.Name, "-64-bit.zip") && !strings.Contains(a.Name, "busybox") {
				name = a.Name
				break
			}
		}
		if name == "" {
			return Release{}, "", errors.New("GitHub release 没有 MinGit 包: " + want)
		}
		a, _ := pickAsset(rel, name)
		mapped := strings.TrimSuffix(strings.TrimPrefix(name, "MinGit-"), "-64-bit.zip")
		return Release{Version: strings.Replace(mapped, ".2", ".2", 1), URL: a.BrowserDownloadURL, SHA256: digestSHA(a), Size: a.Size, BinPath: "cmd/git.exe"}, "", nil
	case "opencode":
		rel, err := githubLatest("anomalyco/opencode")
		if err != nil {
			return Release{}, "", err
		}
		ver := strings.TrimPrefix(rel.TagName, "v")
		name := "opencode-darwin-arm64.zip"
		bin := "opencode"
		if runtime.GOOS == "windows" {
			name = "opencode-windows-x64.zip"
			bin = "opencode.exe"
		}
		a, ok := pickAsset(rel, name)
		if !ok {
			return Release{}, "", errors.New("GitHub release 没有 " + name)
		}
		return Release{Version: ver, URL: a.BrowserDownloadURL, SHA256: digestSHA(a), Size: a.Size, BinPath: bin}, "", nil
	case "frpc":
		rel, err := githubLatest("fatedier/frp")
		if err != nil {
			return Release{}, "", err
		}
		ver := strings.TrimPrefix(rel.TagName, "v")
		if runtime.GOOS == "windows" {
			dir := fmt.Sprintf("frp_%s_windows_amd64", ver)
			name := dir + ".zip"
			a, ok := pickAsset(rel, name)
			if !ok {
				return Release{}, "", fmt.Errorf("GitHub release 没有 %s", name)
			}
			return Release{Version: ver, URL: a.BrowserDownloadURL, SHA256: digestSHA(a), Size: a.Size,
				BinPath: dir + "/frpc.exe"}, "", nil
		}
		name := fmt.Sprintf("frp_%s_darwin_arm64.tar.gz", ver)
		a, ok := pickAsset(rel, name)
		if !ok {
			return Release{}, "", fmt.Errorf("GitHub release 没有 %s", name)
		}
		return Release{Version: ver, URL: a.BrowserDownloadURL, SHA256: digestSHA(a), Size: a.Size,
			BinPath: fmt.Sprintf("frp_%s_darwin_arm64/frpc", ver)}, "", nil
	case "uv":
		rel, err := githubLatest("astral-sh/uv")
		if err != nil {
			return Release{}, "", err
		}
		ver := strings.TrimPrefix(rel.TagName, "v")
		if runtime.GOOS == "windows" {
			name := "uv-x86_64-pc-windows-msvc.zip"
			a, ok := pickAsset(rel, name)
			if !ok {
				return Release{}, "", errors.New("GitHub release 没有 " + name)
			}
			return Release{Version: ver, URL: a.BrowserDownloadURL, SHA256: digestSHA(a), Size: a.Size, BinPath: "uv.exe"}, "", nil
		}
		name := "uv-aarch64-apple-darwin.tar.gz"
		a, ok := pickAsset(rel, name)
		if !ok {
			return Release{}, "", errors.New("GitHub release 没有 " + name)
		}
		return Release{Version: ver, URL: a.BrowserDownloadURL, SHA256: digestSHA(a), Size: a.Size,
			BinPath: "uv-aarch64-apple-darwin/uv"}, "", nil
	case "python":
		rel, err := githubLatest("astral-sh/python-build-standalone")
		if err != nil {
			return Release{}, "", err
		}
		majorMinor := rt.Current
		if majorMinor == "" {
			majorMinor = rt.TargetVersion
		}
		if parts := strings.Split(majorMinor, "."); len(parts) >= 2 {
			majorMinor = parts[0] + "." + parts[1]
		}
		pyRe := regexp.MustCompile(`^cpython-([0-9]+\.[0-9]+\.[0-9]+)\+.*-` + regexp.QuoteMeta(pyTargetTriple()) + `-install_only(?:_stripped)?\.tar\.gz$`)
		var best Release
		bin := "python/bin/python3.14"
		if runtime.GOOS == "windows" {
			bin = "python.exe"
		}
		for _, a := range rel.Assets {
			m := pyRe.FindStringSubmatch(a.Name)
			if m == nil || !strings.HasPrefix(m[1], majorMinor+".") {
				continue
			}
			if best.Version == "" || compareVersions(best.Version, m[1]) < 0 {
				best = Release{Version: m[1], URL: a.BrowserDownloadURL, SHA256: digestSHA(a), Size: a.Size, BinPath: bin}
			}
		}
		if best.Version == "" {
			return Release{}, "", fmt.Errorf("没有匹配当前 Python 版本的 %s 包", pyTargetTriple())
		}
		return best, "", nil
	case "gradle":
		var doc struct {
			Version     string `json:"version"`
			DownloadURL string `json:"downloadUrl"`
			Checksum    string `json:"checksum"`
		}
		if err := httpJSON("https://services.gradle.org/versions/current", &doc); err != nil {
			return Release{}, "", err
		}
		bin := fmt.Sprintf("gradle-%s/bin/gradle", doc.Version)
		if runtime.GOOS == "windows" {
			bin += ".bat"
		}
		return Release{Version: doc.Version, URL: doc.DownloadURL, SHA256: doc.Checksum, BinPath: bin}, "", nil
	case "go":
		var arr []struct {
			Version string `json:"version"`
			Stable  bool   `json:"stable"`
			Files   []struct {
				Filename string `json:"filename"`
				OS       string `json:"os"`
				Arch     string `json:"arch"`
				Version  string `json:"version"`
				SHA256   string `json:"sha256"`
				Size     int64  `json:"size"`
				Kind     string `json:"kind"`
			} `json:"files"`
		}
		if err := httpJSON("https://go.dev/dl/?mode=json", &arr); err != nil {
			return Release{}, "", err
		}
		suffix := ".darwin-arm64.tar.gz"
		bin := "go/bin/go"
		kind := "archive"
		if runtime.GOOS == "windows" {
			suffix = ".windows-amd64.zip"
			bin = "go/bin/go.exe"
			kind = "archive"
		}
		for _, item := range arr {
			if !item.Stable {
				continue
			}
			fname := item.Version + suffix
			for _, f := range item.Files {
				if f.Filename == fname && (f.Kind == "" || f.Kind == kind) {
					return Release{Version: strings.TrimPrefix(item.Version, "go"), URL: "https://go.dev/dl/" + fname,
						SHA256: f.SHA256, Size: f.Size, BinPath: bin}, "", nil
				}
			}
		}
		return Release{}, "", fmt.Errorf("go.dev 没有 %s 稳定包", suffix)
	case "node":
		var arr []struct {
			Version string `json:"version"`
			LTS     any    `json:"lts"`
		}
		if err := httpJSON("https://nodejs.org/dist/index.json", &arr); err != nil {
			return Release{}, "", err
		}
		best := ""
		for _, it := range arr {
			v := strings.TrimPrefix(it.Version, "v")
			if strings.Contains(v, "-") || v == "" {
				continue
			}
			if best == "" || compareVersions(best, v) < 0 {
				best = v
			}
		}
		if best == "" {
			return Release{}, "", errors.New("nodejs.org 没有稳定版本")
		}
		fname := fmt.Sprintf("node-v%s-darwin-arm64.tar.gz", best)
		bin := fmt.Sprintf("node-v%s-darwin-arm64/bin/node", best)
		if runtime.GOOS == "windows" {
			fname = fmt.Sprintf("node-v%s-win-x64.zip", best)
			bin = fmt.Sprintf("node-v%s-win-x64/node.exe", best)
		}
		sums, err := httpText(fmt.Sprintf("https://nodejs.org/dist/v%s/SHASUMS256.txt", best))
		if err != nil {
			return Release{}, "", err
		}
		sha := ""
		for _, line := range strings.Split(sums, "\n") {
			if strings.HasSuffix(strings.TrimSpace(line), "  "+fname) {
				sha = strings.Fields(strings.TrimSpace(line))[0]
				break
			}
		}
		if sha == "" {
			return Release{}, "", errors.New("SHASUMS256.txt 没有 " + fname)
		}
		return Release{Version: best, URL: fmt.Sprintf("https://nodejs.org/dist/v%s/%s", best, fname),
			SHA256: sha, BinPath: bin}, "", nil
	case "jdk":
		osName, arch := "mac", "aarch64"
		bin := "java"
		if runtime.GOOS == "windows" {
			osName, arch = "windows", "x64"
			bin = "java.exe"
		}
		var arr []struct {
			Version struct {
				OpenJDK string `json:"openjdk_version"`
			} `json:"version"`
			Binary struct {
				Package struct {
					Name     string `json:"name"`
					Link     string `json:"link"`
					Checksum string `json:"checksum"`
					Size     int64  `json:"size"`
				} `json:"package"`
			} `json:"binary"`
		}
		url := fmt.Sprintf("https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=%s&image_type=jdk&os=%s&vendor=eclipse", arch, osName)
		if err := httpJSON(url, &arr); err != nil {
			return Release{}, "", err
		}
		if len(arr) == 0 || arr[0].Binary.Package.Link == "" {
			return Release{}, "", errors.New("Adoptium 没有可用 JDK 17 包")
		}
		pkg := arr[0].Binary.Package
		return Release{Version: arr[0].Version.OpenJDK, URL: pkg.Link, SHA256: pkg.Checksum, Size: pkg.Size, BinPath: bin}, "", nil
	case "android-sdk":
		return androidSDKRelease()
	case "postgresql":
		// api.github.com 经系统代理会被拒（403），改读 releases.atom 取最新标签。
		atom, err := httpText("https://github.com/theseus-rs/postgresql-binaries/releases.atom")
		if err != nil {
			return Release{}, "", err
		}
		m := pgReleaseTagRe.FindStringSubmatch(atom)
		if m == nil {
			return Release{}, "", errors.New("postgresql-binaries 没有发布记录")
		}
		tag := strings.TrimSpace(m[1])
		ver := strings.TrimPrefix(tag, "v")
		arch := "aarch64"
		if runtime.GOARCH == "amd64" {
			arch = "x86_64"
		}
		ext := ".tar.gz"
		plat := arch + "-apple-darwin"
		if runtime.GOOS == "windows" {
			plat = arch + "-pc-windows-msvc"
			ext = ".zip"
		}
		name := fmt.Sprintf("postgresql-%s-%s%s", ver, plat, ext)
		url := fmt.Sprintf("https://github.com/theseus-rs/postgresql-binaries/releases/download/%s/%s", tag, name)
		sums, err := httpText(url + ".sha256")
		if err != nil {
			return Release{}, "", err
		}
		fields := strings.Fields(sums)
		if len(fields) == 0 {
			return Release{}, "", errors.New("下载 sha256 清单为空")
		}
		bin := fmt.Sprintf("postgresql-%s-%s/bin/postgres", ver, plat)
		if runtime.GOOS == "windows" {
			bin += ".exe"
		}
		return Release{Version: ver, URL: url, SHA256: fields[0], BinPath: bin}, "", nil
	default:
		return Release{Version: rt.Current}, "该环境不支持在线检查", nil
	}
}

type sdkArchive struct {
	HostOS   string `xml:"host-os"`
	HostArch string `xml:"host-arch"`
	Complete struct {
		URL      string `xml:"url"`
		Size     int64  `xml:"size"`
		Checksum string `xml:"checksum"`
	} `xml:"complete"`
}

type sdkPackage struct {
	Path     string `xml:"path,attr"`
	Revision struct {
		Major int `xml:"major"`
		Minor int `xml:"minor"`
	} `xml:"revision"`
	Archives []sdkArchive `xml:"archives>archive"`
}

type sdkRepository struct {
	Packages []sdkPackage `xml:"remotePackage"`
}

var sdkBuildRe = regexp.MustCompile(`-(\d+)_latest\.zip$`)

func androidSDKRelease() (Release, string, error) {
	raw, err := httpText(androidSDKRepoXML)
	if err != nil {
		return Release{}, "", err
	}
	var repo sdkRepository
	if err := xml.Unmarshal([]byte(raw), &repo); err != nil {
		return Release{}, "", fmt.Errorf("解析 Android SDK 仓库清单失败: %w", err)
	}
	var pkg *sdkPackage
	bestMajor, bestMinor := -1, -1
	for i := range repo.Packages {
		p := &repo.Packages[i]
		if p.Path == "cmdline-tools;latest" {
			pkg = p
			break
		}
		if !strings.HasPrefix(p.Path, "cmdline-tools;") {
			continue
		}
		if p.Revision.Major > bestMajor || (p.Revision.Major == bestMajor && p.Revision.Minor > bestMinor) {
			pkg, bestMajor, bestMinor = p, p.Revision.Major, p.Revision.Minor
		}
	}
	if pkg == nil {
		return Release{}, "", errors.New("Google 仓库清单里没有 cmdline-tools")
	}
	wantOS := "macosx"
	wantArch := "aarch64"
	adbBin := "platform-tools/adb"
	if runtime.GOOS == "windows" {
		wantOS = "windows"
		wantArch = "x64"
		adbBin = "platform-tools/adb.exe"
	}
	for _, a := range pkg.Archives {
		if a.HostOS != wantOS {
			continue
		}
		if a.HostArch != wantArch && a.HostArch != "" {
			continue
		}
		if a.Complete.URL == "" || a.Complete.Checksum == "" {
			continue
		}
		ver := strings.TrimSuffix(filepath.Base(a.Complete.URL), ".zip")
		if m := sdkBuildRe.FindStringSubmatch(a.Complete.URL); m != nil {
			ver = m[1]
		}
		return Release{
			Version: ver,
			URL:     "https://dl.google.com/android/repository/" + a.Complete.URL,
			SHA1:    a.Complete.Checksum,
			Size:    a.Complete.Size,
			BinPath: adbBin,
		}, "", nil
	}
	return Release{}, "", fmt.Errorf("Google 仓库清单里没有 %s/%s 的 cmdline-tools 包", wantOS, wantArch)
}

func (s *Service) dlRoot() string {
	if v := strings.TrimSpace(os.Getenv("FANGCUN_DL_DIR")); v != "" {
		return v
	}
	if v := strings.TrimSpace(os.Getenv("GUARD_DL_ROOT")); v != "" {
		return v
	}
	return filepath.Join(filepath.Dir(s.runtimeDir), "dl")
}

// writeRuntimeManifest 把上游最新版写入更新通道目录，env-update 独立进程随后按此清单下载校验。
func (s *Service) writeRuntimeManifest(id string, rel Release) {
	rel.Version = strings.TrimSpace(rel.Version)
	rel.URL = strings.TrimSpace(rel.URL)
	rel.SHA256 = strings.TrimSpace(rel.SHA256)
	dir := filepath.Join(s.dlRoot(), "runtime", id)
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return
	}
	doc := Manifest{ID: id, Latest: rel, Releases: []Release{rel}}
	_ = kernel.WriteJSONAtomic(filepath.Join(dir, "manifest.json"), doc, 0o644)
}
