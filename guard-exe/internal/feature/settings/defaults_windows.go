//go:build windows

package settings

func applyPlatformDefaults(s *Settings) {
	s.UpdateProject = "fangcun-guard-windows"
	s.Tunnel.ProxyName = "bRNzmoTDEW1v"
	s.Tunnel.RemotePort = 57313
}
