package main

import (
	"fmt"
	"net"
)

// listenTunnelIngress 给 frpc 用的本地鉴权入口挑一个稳定端口：优先主端口 +1 起相邻端口，
// 这样热重启后 frpc 的 localPort 不变，可以继续接管已有隧道进程，不必每次重连公网。
// 相邻端口都被占用时才退回随机端口（此时 Start 会按配置不一致重启隧道）。
func listenTunnelIngress(mainPort int) (net.Listener, error) {
	if mainPort > 0 && mainPort < 65535 {
		max := mainPort + 16
		if max > 65535 {
			max = 65535
		}
		for p := mainPort + 1; p <= max; p++ {
			if ln, err := net.Listen("tcp", fmt.Sprintf("127.0.0.1:%d", p)); err == nil {
				return ln, nil
			}
		}
	}
	return net.Listen("tcp", "127.0.0.1:0")
}
