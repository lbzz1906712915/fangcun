//go:build !windows

package embedded

func AgentDeployKey() []byte { return nil }
func FrpAccount() []byte     { return nil }
func IconICO() []byte        { return nil }

// Extract 在非 Windows 平台不需要做任何事。
func Extract() error { return nil }
