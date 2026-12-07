package main

import (
 "net/http"
 "os"
 "path/filepath"
 "runtime"
 "strings"
 "testing"
)

func TestEngineSetupSafety(t *testing.T){
 for _,base:=range []string{"http://127.0.0.1:11435","https://127.0.0.1:11434","http://192.168.1.1:11434"}{
  if defaultOllama(base){t.Fatal(base)}
 }
 env:=engineEnv([]string{"ollama_host=0.0.0.0:11434","OLLAMA_NO_CLOUD=0","OLLAMA_MODELS=existing","PATH=x"},"portable")
 joined:=strings.Join(env,";")
 for _,want:=range []string{"OLLAMA_HOST=127.0.0.1:11434","OLLAMA_NO_CLOUD=1","OLLAMA_MODELS=portable","PATH=x"}{if !strings.Contains(joined,want){t.Fatal(joined)}}
 if strings.Contains(joined,"0.0.0.0")||strings.Contains(joined,"MODELS=existing"){t.Fatal(joined)}
 if !strings.Contains(strings.Join(engineEnv([]string{"OLLAMA_MODELS=existing"},""),";"),"OLLAMA_MODELS=existing"){t.Fatal("existing model folder changed")}
 root:=t.TempDir()
 name:="ollama";if runtime.GOOS=="windows"{name+=".exe"}
 path:=filepath.Join(root,"engines","ollama",name)
 if e:=os.MkdirAll(filepath.Dir(path),0700);e!=nil{t.Fatal(e)}
 if e:=os.WriteFile(path,[]byte("fixture, never executed"),0700);e!=nil{t.Fatal(e)}
 if got,portable:=findOllama(root);got!=path||!portable{t.Fatal(got,portable)}
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){t.Error("unexpected engine request")})
 if w:=req(t,s,"POST","/api/engine/start",map[string]any{},false);w.Code!=403{t.Fatal(w.Code)}
 if w:=req(t,s,"POST","/api/engine/start",map[string]any{"exe":"invalid"},true);w.Code!=400{t.Fatal(w.Code)}
 if w:=req(t,s,"POST","/api/engine/start",map[string]any{},true);w.Code!=409{t.Fatal(w.Code)}
}
