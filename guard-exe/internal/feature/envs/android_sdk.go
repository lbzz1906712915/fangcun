package envs

import (
	"context"
	"crypto/sha1"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"

	"fangcun-guard/internal/platform"
)

const androidSDKRepoXML = "https://dl.google.com/android/repository/repository2-3.xml"

var androidSDKPackages = []string{"platform-tools", "platforms;android-37.1", "build-tools;37.0.0"}

func (s *Service) downloadHashes(rawURL, dest string) (sum256, sum1 string, size int64, err error) {
	resp, err := s.client.Get(rawURL)
	if err != nil {
		return "", "", 0, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", "", 0, fmt.Errorf("下载 HTTP %d", resp.StatusCode)
	}
	f, err := os.OpenFile(dest, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o600)
	if err != nil {
		return "", "", 0, err
	}
	h256 := sha256.New()
	h1 := sha1.New()
	n, cpErr := io.Copy(io.MultiWriter(f, h256, h1), resp.Body)
	closeErr := f.Close()
	if cpErr != nil {
		return "", "", 0, cpErr
	}
	if closeErr != nil {
		return "", "", 0, closeErr
	}
	return hex.EncodeToString(h256.Sum(nil)), hex.EncodeToString(h1.Sum(nil)), n, nil
}

func copyTree(src, dst string) error {
	info, err := os.Lstat(src)
	if err != nil {
		return err
	}
	if info.Mode()&os.ModeSymlink != 0 {
		link, err := os.Readlink(src)
		if err != nil {
			return err
		}
		return os.Symlink(link, dst)
	}
	if info.IsDir() {
		if err := os.MkdirAll(dst, info.Mode().Perm()); err != nil {
			return err
		}
		entries, err := os.ReadDir(src)
		if err != nil {
			return err
		}
		for _, e := range entries {
			if err := copyTree(filepath.Join(src, e.Name()), filepath.Join(dst, e.Name())); err != nil {
				return err
			}
		}
		return nil
	}
	if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
		return err
	}
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, info.Mode().Perm()|0o600)
	if err != nil {
		return err
	}
	_, cpErr := io.Copy(out, in)
	closeErr := out.Close()
	if cpErr != nil {
		return cpErr
	}
	return closeErr
}

func findDirNamed(root, name string) string {
	found := ""
	_ = filepath.WalkDir(root, func(p string, d os.DirEntry, err error) error {
		if err == nil && found == "" && d.IsDir() && d.Name() == name {
			found = p
		}
		return nil
	})
	return found
}

func sdkJavaHome() string {
	bin, ok := ResolveBin("jdk")
	if !ok || bin == "" {
		return ""
	}
	return platformJavaHome(bin)
}

func (s *Service) installAndroidSDK(rt *Runtime, mu string, rel Release) (string, string, error) {
	downloadURL, err := resolveURL(mu, rel.URL)
	if err != nil {
		return "", "", err
	}
	if err := os.MkdirAll(s.updateDir, 0o755); err != nil {
		return "", "", err
	}
	archive := filepath.Join(s.updateDir, fmt.Sprintf("%s-%s.download", rt.ID, rel.Version))
	part := archive + ".part"
	sum256, sum1, size, err := s.downloadHashes(downloadURL, part)
	if err != nil {
		_ = os.Remove(part)
		return "", "", err
	}
	if rel.SHA256 != "" && !strings.EqualFold(sum256, rel.SHA256) {
		_ = os.Remove(part)
		return "", "", fmt.Errorf("sha256 不匹配：期望 %s 实际 %s", rel.SHA256, sum256)
	}
	if rel.SHA256 == "" && rel.SHA1 != "" && !strings.EqualFold(sum1, rel.SHA1) {
		_ = os.Remove(part)
		return "", "", fmt.Errorf("sha1 不匹配：期望 %s 实际 %s", rel.SHA1, sum1)
	}
	if rel.Size > 0 && size != rel.Size {
		_ = os.Remove(part)
		return "", "", fmt.Errorf("包大小不匹配：期望 %d 实际 %d", rel.Size, size)
	}
	if err := os.Rename(part, archive); err != nil {
		_ = os.Remove(part)
		return "", "", err
	}
	defer os.Remove(archive)
	staging := filepath.Join(s.runtimeDir, rt.ID, fmt.Sprintf(".staging-%s-%d", rel.Version, time.Now().UnixNano()))
	raw := staging + "-raw"
	if err := os.MkdirAll(raw, 0o755); err != nil {
		return "", "", err
	}
	defer os.RemoveAll(raw)
	defer os.RemoveAll(staging)
	if err := extractArchive(archive, raw); err != nil {
		return "", "", err
	}
	srcTools := filepath.Join(raw, "cmdline-tools")
	if st, err := os.Stat(srcTools); err != nil || !st.IsDir() {
		srcTools = findDirNamed(raw, "cmdline-tools")
	}
	if srcTools == "" {
		return "", "", errors.New("Android 命令行工具包里找不到 cmdline-tools 目录")
	}
	if err := os.MkdirAll(filepath.Join(staging, "cmdline-tools"), 0o755); err != nil {
		return "", "", err
	}
	if err := os.Rename(srcTools, filepath.Join(staging, "cmdline-tools", "latest")); err != nil {
		return "", "", err
	}
	if rt.Current != "" {
		if inst := s.installedEntry(*rt, rt.Current); inst != nil {
			dir := inst.Dir
			if dir == "" {
				dir = filepath.Join(rt.ID, rt.Current)
			}
			cur := filepath.Join(s.runtimeDir, filepath.FromSlash(dir))
			for _, name := range []string{"platform-tools", "build-tools", "platforms", "licenses"} {
				if _, err := os.Stat(filepath.Join(cur, name)); err == nil {
					_ = copyTree(filepath.Join(cur, name), filepath.Join(staging, name))
				}
			}
		}
	}
	sdkmanager := filepath.Join(staging, "cmdline-tools", "latest", "bin", "sdkmanager")
	adbName := "adb"
	if runtime.GOOS == "windows" {
		sdkmanager += ".bat"
		adbName = "adb.exe"
	}
	if st, err := os.Stat(sdkmanager); err != nil || st.IsDir() {
		return "", "", errors.New("Android 命令行工具包里找不到 sdkmanager")
	}
	_ = os.Chmod(sdkmanager, 0o755)
	javaHome := sdkJavaHome()
	if javaHome == "" {
		return "", "", errors.New("安装 Android SDK 需要先安装 JDK")
	}
	env := append([]string(nil), os.Environ()...)
	env = append(env, "JAVA_HOME="+javaHome, "PATH="+filepath.Join(javaHome, "bin")+string(os.PathListSeparator)+os.Getenv("PATH"))
	run := func(args ...string) error {
		ctx, cancel := context.WithTimeout(context.Background(), 20*time.Minute)
		defer cancel()
		exe, cmdArgs := platformCommand(sdkmanager, args...)
		cmd := exec.CommandContext(ctx, exe, cmdArgs...)
		platform.HideConsole(cmd)
		cmd.Env = env
		cmd.Stdin = strings.NewReader(strings.Repeat("y\n", 80))
		out, err := cmd.CombinedOutput()
		if err != nil {
			msg := strings.TrimSpace(string(out))
			if len([]rune(msg)) > 400 {
				msg = string([]rune(msg)[len([]rune(msg))-400:])
			}
			return fmt.Errorf("%v: %s", err, msg)
		}
		return nil
	}
	if err := run("--sdk_root="+staging, "--licenses"); err != nil {
		return "", "", fmt.Errorf("接受 Android SDK 许可失败: %w", err)
	}
	if err := run(append([]string{"--sdk_root=" + staging}, androidSDKPackages...)...); err != nil {
		return "", "", fmt.Errorf("sdkmanager 安装组件失败: %w", err)
	}
	if !fileExists(filepath.Join(staging, "platform-tools", adbName)) {
		return "", "", errors.New("Android SDK 安装后缺少 platform-tools/" + adbName)
	}
	target := filepath.Join(s.runtimeDir, rt.ID, rel.Version)
	if _, err := os.Stat(target); err == nil {
		if rt.Current == rel.Version {
			return "", "", fmt.Errorf("版本 %s 已在使用中", rel.Version)
		}
		if err := os.RemoveAll(target); err != nil {
			return "", "", err
		}
	}
	if err := os.Rename(staging, target); err != nil {
		return "", "", err
	}
	if err := s.smokeCheck(*rt, filepath.Join(target, "platform-tools", adbName)); err != nil {
		_ = os.RemoveAll(target)
		return "", "", err
	}
	return sum256, "platform-tools/" + adbName, nil
}
