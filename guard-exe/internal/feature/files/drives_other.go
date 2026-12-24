//go:build !windows

package files

func listDriveRoots() []string { return nil }
