//go:build windows

package envs

import (
	"net/url"
	"strings"

	"golang.org/x/sys/windows/registry"
)

func platformSystemProxy() *url.URL {
	k, err := registry.OpenKey(registry.CURRENT_USER, `Software\Microsoft\Windows\CurrentVersion\Internet Settings`, registry.QUERY_VALUE)
	if err != nil {
		return nil
	}
	defer k.Close()
	enabled, _, err := k.GetIntegerValue("ProxyEnable")
	if err != nil || enabled == 0 {
		return nil
	}
	raw, _, err := k.GetStringValue("ProxyServer")
	if err != nil || strings.TrimSpace(raw) == "" {
		return nil
	}
	raw = strings.TrimSpace(raw)
	// 支持 "host:port" 和 "http=host:port;https=host:port" 两种写法。
	if strings.Contains(raw, "=") {
		chosen := ""
		for _, part := range strings.Split(raw, ";") {
			kv := strings.SplitN(strings.TrimSpace(part), "=", 2)
			if len(kv) != 2 {
				continue
			}
			if strings.EqualFold(kv[0], "https") {
				chosen = kv[1]
				break
			}
			if chosen == "" && strings.EqualFold(kv[0], "http") {
				chosen = kv[1]
			}
		}
		raw = chosen
	}
	if raw == "" {
		return nil
	}
	if !strings.Contains(raw, "://") {
		raw = "http://" + raw
	}
	u, err := url.Parse(raw)
	if err != nil || u.Host == "" {
		return nil
	}
	return u
}
