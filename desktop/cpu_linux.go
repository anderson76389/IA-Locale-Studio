package main

import (
	"os"
	"strconv"
	"strings"
)

func cpuTicks() (total, idle uint64) {
	data, err := os.ReadFile("/proc/stat")
	if err != nil {
		return 0, 0
	}
	row := strings.Fields(strings.SplitN(string(data), "\n", 2)[0])
	if len(row) < 9 || row[0] != "cpu" {
		return 0, 0
	}
	// Guest ticks are already included in user and nice counters.
	for i, s := range row[1:9] {
		n, err := strconv.ParseUint(s, 10, 64)
		if err != nil {
			return 0, 0
		}
		total += n
		if i == 3 || i == 4 {
			idle += n
		}
	}
	return
}
