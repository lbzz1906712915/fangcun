//go:build darwin

package platform

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

const launchAgentLabel = "com.lbzz.fangcun.backend"

func launchAgentPath() string {
	home, _ := os.UserHomeDir()
	return filepath.Join(home, "Library", "LaunchAgents", launchAgentLabel+".plist")
}

func xmlEscape(s string) string {
	r := strings.NewReplacer("&", "&amp;", "<", "&lt;", ">", "&gt;", `"`, "&quot;")
	return r.Replace(s)
}

func SetAutostart(enabled bool, exe string) error {
	plist := launchAgentPath()
	uid := os.Getuid()
	if !enabled {
		_ = exec.Command("launchctl", "bootout", fmt.Sprintf("gui/%d/%s", uid, launchAgentLabel)).Run()
		if err := os.Remove(plist); err != nil && !os.IsNotExist(err) {
			return err
		}
		return nil
	}
	if exe == "" {
		return fmt.Errorf("可执行文件路径为空")
	}
	if err := os.MkdirAll(filepath.Dir(plist), 0o755); err != nil {
		return err
	}
	content := fmt.Sprintf(`<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>Label</key>
	<string>%s</string>
	<key>ProgramArguments</key>
	<array>
		<string>%s</string>
	</array>
	<key>RunAtLoad</key>
	<true/>
	<key>KeepAlive</key>
	<dict>
		<key>SuccessfulExit</key>
		<false/>
	</dict>
	<key>ThrottleInterval</key>
	<integer>5</integer>
	<key>LimitLoadToSessionType</key>
	<string>Aqua</string>
	<key>ProcessType</key>
	<string>Interactive</string>
</dict>
</plist>
`, launchAgentLabel, xmlEscape(exe))
	if err := os.WriteFile(plist+".tmp", []byte(content), 0o644); err != nil {
		return err
	}
	if err := os.Rename(plist+".tmp", plist); err != nil {
		return err
	}
	_ = exec.Command("launchctl", "bootout", fmt.Sprintf("gui/%d/%s", uid, launchAgentLabel)).Run()
	out, err := exec.Command("launchctl", "bootstrap", fmt.Sprintf("gui/%d", uid), plist).CombinedOutput()
	if err != nil {
		return fmt.Errorf("注册 LaunchAgent 失败: %v %s", err, strings.TrimSpace(string(out)))
	}
	return nil
}

func AutostartStatus(exe string) (bool, string) {
	plist := launchAgentPath()
	raw, err := os.ReadFile(plist)
	if err != nil {
		return false, "未开启开机自启"
	}
	if exe != "" && !strings.Contains(string(raw), xmlEscape(exe)) && !strings.Contains(string(raw), exe) {
		return false, "LaunchAgent 指向其他程序路径"
	}
	return true, "已登记 LaunchAgent：" + plist
}
