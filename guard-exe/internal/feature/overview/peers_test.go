package overview

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestRewritePeerTunnelIPRewritesFRPAndKeepsLAN(t *testing.T) {
	path := filepath.Join(t.TempDir(), "peers.json")
	s := &Service{
		peerStorePath: path,
		knownPeers: map[string]knownPeer{
			"win-1": {
				ID:       "win-1",
				Name:     "DESKTOP",
				Platform: "windows",
				Edition:  "lite",
				LastSeen: time.Now(),
				Routes: []map[string]any{
					{"baseUrl": "http://192.168.1.13:8888", "transport": "lan"},
					{"baseUrl": "http://47.92.69.54:57313", "transport": "frp"},
				},
			},
		},
		peerConns: map[string]peerSession{
			"win-1": {connID: 1, device: map[string]any{
				"id": "win-1",
				"routes": []map[string]any{
					{"baseUrl": "http://192.168.1.13:8888", "transport": "lan"},
					{"baseUrl": "http://47.92.69.54:57313", "transport": "frp"},
				},
			}},
		},
	}
	if !s.RewritePeerTunnelIP("47.122.108.103") {
		t.Fatal("expected routes to change")
	}
	rec := s.knownPeers["win-1"]
	if got := rec.Routes[0]["baseUrl"]; got != "http://192.168.1.13:8888" {
		t.Fatalf("lan route changed: %v", got)
	}
	if got := rec.Routes[1]["baseUrl"]; got != "http://47.122.108.103:57313" {
		t.Fatalf("frp route = %v", got)
	}
	live := s.peerConns["win-1"].device["routes"].([]map[string]any)
	if got := live[1]["baseUrl"]; got != "http://47.122.108.103:57313" {
		t.Fatalf("live frp route = %v", got)
	}
	if s.RewritePeerTunnelIP("47.122.108.103") {
		t.Fatal("second rewrite should be no-op")
	}
	raw, err := os.ReadFile(path)
	if err != nil || len(raw) == 0 {
		t.Fatalf("peers not persisted: %v", err)
	}
}
