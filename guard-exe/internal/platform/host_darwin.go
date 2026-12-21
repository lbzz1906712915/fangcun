//go:build darwin

package platform

import (
	"os/exec"
	"strings"
)

func OpenURL(url string) error {
	return exec.Command("open", url).Start()
}

func OpenDir(path string) error {
	return exec.Command("open", path).Start()
}

func ShowAlert(title, msg string) {
	script := "display dialog " + appleScriptString(msg) + " with title " + appleScriptString(title) + " buttons {\"好\"} default button 1"
	_ = exec.Command("osascript", "-e", script).Run()
}

func Confirm(title, msg string) bool {
	script := "display dialog " + appleScriptString(msg) + " with title " + appleScriptString(title) +
		" buttons {\"取消\", \"安装更新\"} default button \"安装更新\" cancel button \"取消\""
	out, err := exec.Command("osascript", "-e", script).Output()
	return err == nil && strings.Contains(string(out), "安装更新")
}

func Notify(title, msg string) {
	script := "display notification " + appleScriptString(msg) + " with title " + appleScriptString(title)
	_ = exec.Command("osascript", "-e", script).Run()
}

func appleScriptString(s string) string {
	s = strings.ReplaceAll(s, `\`, `\\`)
	s = strings.ReplaceAll(s, `"`, `\"`)
	return `"` + s + `"`
}
