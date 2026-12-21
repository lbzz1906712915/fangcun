package updates

import (
	"os/exec"

	"fangcun-guard/internal/kernel"
)

var currentVersion = kernel.Version

func runQuiet(name string, args ...string) error {
	cmd := exec.Command(name, args...)
	return cmd.Run()
}
