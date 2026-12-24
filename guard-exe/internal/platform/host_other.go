//go:build !darwin && !windows

package platform

import (
	"os/exec"
)

func OpenURL(url string) error {
	return exec.Command("xdg-open", url).Start()
}

func OpenDir(path string) error {
	return exec.Command("xdg-open", path).Start()
}

func ShowAlert(title, msg string)    {}
func Confirm(title, msg string) bool { return false }
func Notify(title, msg string)       {}
