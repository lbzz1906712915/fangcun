//go:build !darwin && !windows

package envs

import "net/url"

func platformSystemProxy() *url.URL { return nil }
