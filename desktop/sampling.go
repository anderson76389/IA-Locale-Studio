package main

import (
	"strconv"
	"strings"
)

func percent(raw string) *int {
	n, err := strconv.Atoi(strings.TrimSpace(raw))
	if err != nil || n < 0 || n > 100 {
		return nil
	}
	return &n
}

func cpuPercent(total, idle, prevTotal, prevIdle uint64) *int {
	if prevTotal == 0 || total <= prevTotal || idle < prevIdle || idle-prevIdle > total-prevTotal {
		return nil
	}
	n := int(100*(1-float64(idle-prevIdle)/float64(total-prevTotal)) + .5)
	return &n
}
