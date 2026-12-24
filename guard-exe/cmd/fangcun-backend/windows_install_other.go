//go:build !windows

package main

func windowsEarlyInstall(args []string) (bool, int) { return false, 0 }

func windowsUninstall(args []string) int { return 0 }
