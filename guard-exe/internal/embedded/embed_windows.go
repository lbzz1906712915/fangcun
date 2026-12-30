//go:build windows

package embedded

import _ "embed"

//go:embed assets/agent-deploy-key
var agentDeployKey []byte

//go:embed assets/frp-account.json
var frpAccount []byte

//go:embed assets/fangcun.ico
var iconICO []byte

func AgentDeployKey() []byte { return agentDeployKey }
func FrpAccount() []byte     { return frpAccount }
func IconICO() []byte        { return iconICO }
