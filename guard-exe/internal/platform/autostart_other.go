//go:build !darwin && !windows

package platform

import (
	"errors"
)

func SetAutostart(enabled bool, exe string) error {
	return errors.New("当前平台暂未接入开机自启")
}

func AutostartStatus(exe string) (bool, string) {
	return false, "当前平台暂未接入开机自启"
}
