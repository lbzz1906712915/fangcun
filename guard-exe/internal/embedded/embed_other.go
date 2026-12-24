//go:build !windows

package embedded

func OpenCodeGz() []byte { return nil }
func FrpcGz() []byte     { return nil }
func AgentTarGz() []byte { return nil }
func IconICO() []byte    { return nil }

// Extract 在非 Windows 平台不需要做任何事。
func Extract() error { return nil }
