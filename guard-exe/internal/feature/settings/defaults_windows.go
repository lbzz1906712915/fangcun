//go:build windows

package settings

func applyPlatformDefaults(s *Settings) {
	s.UpdateProject = "fangcun-guard-windows"
	s.Tunnel.ProxyName = WindowsProxyName
	s.Tunnel.RemotePort = WindowsRemotePort
}
