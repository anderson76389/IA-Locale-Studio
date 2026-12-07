package main

import (
 "context"
 "errors"
 "fmt"
 "net"
 "os"
 "os/exec"
 "path/filepath"
 "runtime"
 "strings"
 "time"
)

type ollamaSetup struct {
 Installed bool `json:"installed"`
 CanStart bool `json:"can_start"`
 Portable bool `json:"portable"`
 CanInstall bool `json:"can_install"`
}

func defaultOllama(base string) bool {
 return base=="http://127.0.0.1:11434"||base=="http://localhost:11434"
}

func regularAbsolute(path string) bool {
 if !filepath.IsAbs(path) {return false}
 info,e:=os.Stat(path)
 return e==nil&&info.Mode().IsRegular()
}

func findOllama(root string)(string,bool) {
 name:="ollama"
 if runtime.GOOS=="windows" {name+=".exe"}
 portable:=filepath.Join(root,"engines","ollama",name)
 if runtime.GOOS=="linux"{
  candidate:=filepath.Join(root,"engines","ollama","bin","ollama")
  if regularAbsolute(candidate){return candidate,true}
 }
 if regularAbsolute(portable){return portable,true}
 if runtime.GOOS=="windows"{
  candidate:=filepath.Join(os.Getenv("LOCALAPPDATA"),"Programs","Ollama",name)
  if regularAbsolute(candidate){return candidate,false}
 }
 path,e:=exec.LookPath(name)
 if e==nil&&regularAbsolute(path){return path,false}
 return "",false
}

func (s *Studio) setupOllama() ollamaSetup {
 exe,portable:=findOllama(s.root)
 return ollamaSetup{Installed:exe!="",CanStart:exe!=""&&defaultOllama(s.ollama),Portable:portable,CanInstall:portableInstallAvailable(s)}
}

func engineEnv(base []string, portableModels string) []string {
 overrides:=map[string]string{"OLLAMA_HOST":"127.0.0.1:11434","OLLAMA_NO_CLOUD":"1","OLLAMA_ORIGINS":"","OLLAMA_KEEP_ALIVE":"0"}
 if portableModels!="" {overrides["OLLAMA_MODELS"]=portableModels}
 out:=[]string{}
 for _, item:=range base {
  k,_,ok:=strings.Cut(item,"=")
  if _,replaced:=overrides[strings.ToUpper(k)];!ok||!replaced{out=append(out,item)}
 }
 for k,v:=range overrides{out=append(out,k+"="+v)}
 return out
}

func (s *Studio) ollamaReady(ctx context.Context) bool {
 var models modelList
 c,cancel:=context.WithTimeout(ctx,2*time.Second)
 defer cancel()
 return api(c,s.c,s.ollama,"/api/tags",nil,&models)==nil && models.Models!=nil
}

// Explicit authenticated action only. Never kills a pre-existing engine or
// starts an arbitrary executable from a request. Only the default local port.
func (s *Studio) startOllama(parent context.Context) error {
 if !defaultOllama(s.ollama){return errors.New("Démarrage intégré réservé à Ollama local sur le port 11434")}
 ctx,cancel:=context.WithTimeout(parent,30*time.Second)
 defer cancel()
 if s.ollamaReady(ctx){
  s.change(func(j *Job){j.Text="Ollama est déjà joignable."})
  return nil
 }
 if conn,e:=net.DialTimeout("tcp","127.0.0.1:11434",500*time.Millisecond);e==nil{
  conn.Close();return errors.New("Port 11434 occupé ou moteur non prêt ; aucun processus arrêté")
 }
 exe,portable:=findOllama(s.root)
 if exe==""{return errors.New("Ollama introuvable. Installez-le depuis sa source officielle.")}
 models:=""
 if portable{
  models=filepath.Join(s.root,"data","models","ollama")
  if e:=os.MkdirAll(models,0700);e!=nil{return e}
 }
 cmd:=exec.Command(exe,"serve")
 cmd.Dir=filepath.Dir(exe)
 cmd.Env=engineEnv(os.Environ(),models)
 if e:=cmd.Start();e!=nil{return fmt.Errorf("Démarrage Ollama : %w",e)}
 done:=make(chan error,1)
 go func(){done<-cmd.Wait()}()
 ticker:=time.NewTicker(400*time.Millisecond)
 defer ticker.Stop()
 for {
  select{
  case e:=<-done:
   return fmt.Errorf("Ollama a quitté avant d'être prêt : %v",e)
  case <-ctx.Done():
   _=cmd.Process.Kill()
   return errors.New("Ollama non joignable après démarrage ; processus lancé arrêté")
  case <-ticker.C:
   if s.ollamaReady(ctx){
    s.change(func(j *Job){j.Text="Ollama joignable. Le serveur reste actif ; le modèle est déchargé après génération."})
    return nil
   }
  }
 }
}
