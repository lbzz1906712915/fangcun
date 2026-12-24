//go:build darwin

package envs

import (
	"net"
	"net/url"
	"os/exec"
	"strconv"
	"strings"
)

func platformSystemProxy() *url.URL {
	out, err := exec.Command("scutil", "--proxy").Output()
	if err != nil {
		return nil
	}
	vals := map[string]string{}
	for _, line := range strings.Split(string(out), "\n") {
		if k, v, ok := strings.Cut(line, ":"); ok {
			vals[strings.TrimSpace(k)] = strings.TrimSpace(v)
		}
	}
	if vals["HTTPSEnable"] != "1" || vals["HTTPSProxy"] == "" || vals["HTTPSPort"] == "" {
		return nil
	}
	if _, err := strconv.Atoi(vals["HTTPSPort"]); err != nil {
		return nil
	}
	return &url.URL{Scheme: "http", Host: net.JoinHostPort(vals["HTTPSProxy"], vals["HTTPSPort"])}
}
