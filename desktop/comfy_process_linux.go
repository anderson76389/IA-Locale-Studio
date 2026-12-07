package main

import (
 "errors"
 "os"
 "os/exec"
 "syscall"
 "time"
)

func configureComfyInstallProcess(cmd *exec.Cmd){
 // Cancel the whole command group (pip/venv/git may spawn child processes).
 cmd.SysProcAttr=&syscall.SysProcAttr{Setpgid:true}
 cmd.Cancel=func()error{
  if cmd.Process==nil{return os.ErrProcessDone}
  e:=syscall.Kill(-cmd.Process.Pid,syscall.SIGKILL)
  if errors.Is(e,syscall.ESRCH){return os.ErrProcessDone}
  return e
 }
 cmd.WaitDelay=5*time.Second
}
