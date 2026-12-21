//go:build !darwin

package platform

import (
	"os/exec"
	"runtime"
)

func OpenURL(url string) error {
	if runtime.GOOS == "windows" {
		return exec.Command("rundll32", "url.dll,FileProtocolHandler", url).Start()
	}
	return exec.Command("xdg-open", url).Start()
}

func OpenDir(path string) error {
	if runtime.GOOS == "windows" {
		return exec.Command("explorer", path).Start()
	}
	return exec.Command("xdg-open", path).Start()
}

func ShowAlert(title, msg string)    {}
func Confirm(title, msg string) bool { return false }
func Notify(title, msg string)       {}
