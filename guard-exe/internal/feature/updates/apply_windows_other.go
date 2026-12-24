//go:build !windows

package updates

import "errors"

func (s *Service) applyWindows(info map[string]any) error {
	return errors.New("Windows 热更仅在 Windows 上可用")
}
