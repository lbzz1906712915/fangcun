package settings

import "testing"

func TestTunnelRejectsDomainEntry(t *testing.T) {
	_, err := normalizeTunnel(TunnelConfig{
		ServerAddr: "fangcun.bbs0.cc", ServerPort: 1210, User: "u", ProxyName: "p", RemotePort: 16178,
	})
	if err == nil {
		t.Fatal("domain serverAddr should be rejected")
	}
}

func TestDirectBaseURLRequiresIP(t *testing.T) {
	if got, err := directBaseURL("http://47.108.81.129:16178/"); err != nil || got != "http://47.108.81.129:16178" {
		t.Fatalf("ip base = %q, err = %v", got, err)
	}
	if _, err := directBaseURL("https://fangcun.bbs0.cc:16178"); err == nil {
		t.Fatal("domain updateBase should be rejected")
	}
}
