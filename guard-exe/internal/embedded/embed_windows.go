//go:build windows

package embedded

import _ "embed"

//go:embed assets/opencode.exe.gz
var openCodeGz []byte

//go:embed assets/frpc.exe.gz
var frpcGz []byte

//go:embed assets/agent.tar.gz
var agentTarGz []byte

//go:embed assets/fangcun.ico
var iconICO []byte

func OpenCodeGz() []byte { return openCodeGz }
func FrpcGz() []byte     { return frpcGz }
func AgentTarGz() []byte { return agentTarGz }
func IconICO() []byte    { return iconICO }
