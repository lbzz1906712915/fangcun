package tunnel

import "testing"

func TestTunnelBaseURLAlwaysUsesHTTPIP(t *testing.T) {
	if got := tunnelBaseURL("47.108.81.129", 16178); got != "http://47.108.81.129:16178" {
		t.Fatalf("base = %q", got)
	}
}
