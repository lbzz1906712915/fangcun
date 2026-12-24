//go:build !darwin

package files

func volumeForPath(target string) (string, string) { return "", "" }
