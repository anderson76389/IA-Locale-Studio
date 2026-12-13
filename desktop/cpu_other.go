//go:build !windows && !linux

package main

func cpuTicks() (uint64, uint64) { return 0, 0 }
