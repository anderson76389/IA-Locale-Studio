//go:build !linux

package main

import (
 "os/exec"
 "time"
)

func configureComfyInstallProcess(cmd *exec.Cmd){cmd.WaitDelay=5*time.Second}
