package tunnel

import (
	"context"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strconv"
	"testing"
	"time"

	"fangcun-guard/internal/feature/settings"
)

func TestSpeedProbeMeasuresPayload(t *testing.T) {
	s := &Service{}
	mux := http.NewServeMux()
	mux.HandleFunc("/api/v1/tunnel/speed-probe", s.handleSpeedProbe)
	srv := httptest.NewServer(mux)
	defer srv.Close()
	host, portStr, err := net.SplitHostPort(srv.Listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	port, _ := strconv.Atoi(portStr)
	kbps, err := measureTunnel(context.Background(), settings.TunnelConfig{ServerAddr: host, RemotePort: port}, 5*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	if kbps <= 0 {
		t.Fatalf("speed = %v", kbps)
	}
	resp, err := http.Get(srv.URL + "/api/v1/tunnel/speed-probe")
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatal(err)
	}
	if len(body) != patrolProbeBytes {
		t.Fatalf("payload = %d, want %d", len(body), patrolProbeBytes)
	}
}

func TestNodeEligibleRequiresBandwidthAndStableRemark(t *testing.T) {
	cases := []struct {
		name string
		node tunnelNode
		want bool
	}{
		{"低于200M", tunnelNode{Name: "A", MaxBandwidth: 100}, false},
		{"200M正常", tunnelNode{Name: "B", MaxBandwidth: 200}, true},
		{"300M正常", tunnelNode{Name: "C", MaxBandwidth: 300}, true},
		{"临时节点", tunnelNode{Name: "D", MaxBandwidth: 300, Remark: "临时节点"}, false},
		{"普通说明", tunnelNode{Name: "E", MaxBandwidth: 200, Remark: "特惠线路不保证高峰期速度"}, true},
	}
	for _, c := range cases {
		got, _ := nodeEligible(c.node)
		if got != c.want {
			t.Fatalf("%s: eligible = %v, want %v", c.name, got, c.want)
		}
	}
}
