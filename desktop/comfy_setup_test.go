package main

import (
 "encoding/json"
 "net/http"
 "os"
 "path/filepath"
 "strings"
 "testing"
)

func TestComfyLayoutsAndFlags(t *testing.T){
 root:=t.TempDir()
 write:=func(p string){
  t.Helper();p=filepath.Join(root,p)
  if e:=os.MkdirAll(filepath.Dir(p),0700);e!=nil{t.Fatal(e)}
  if e:=os.WriteFile(p,[]byte("fixture, never executed"),0600);e!=nil{t.Fatal(e)}
 }
 write("engines/ComfyUI_windows_portable_amd/python_embeded/python.exe")
 write("engines/ComfyUI_windows_portable_amd/ComfyUI/main.py")
 write("engines/ComfyUI/main.py")
 write("engines/ComfyUI/.venv/bin/python")
 // Incomplete portable installation must not be detected.
 write("engines/ComfyUI_windows_portable/python_embeded/python.exe")
 win:=findComfyAt(root,"windows")
 if len(win)!=1||win[0].ID!="portable-amd"{t.Fatal(win)}
 linux:=findComfyAt(root,"linux")
 if len(linux)!=1||linux[0].ID!="manual-venv"{t.Fatal(linux)}
 flags:=strings.Join(comfyArgs(win[0],comfyStartRequest{})," ")
 for _,want:=range []string{"--listen 127.0.0.1","--port 8188","--disable-api-nodes","--disable-all-custom-nodes","--windows-standalone-build"}{if !strings.Contains(flags,want){t.Fatal(flags)}}
 if strings.Contains(flags,"--cpu"){t.Fatal(flags)}
 flags=strings.Join(comfyArgs(linux[0],comfyStartRequest{CPU:true,CustomNodes:true})," ")
 if !strings.Contains(flags,"--cpu")||strings.Contains(flags,"--disable-all-custom-nodes")||strings.Contains(flags,"--windows-standalone-build"){t.Fatal(flags)}
 if defaultComfy("http://127.0.0.1:8189")||defaultComfy("https://127.0.0.1:8188"){t.Fatal("accepted custom endpoint")}
 env:=strings.Join(comfyEnv([]string{"PYTHONPATH=foreign","pythonhome=foreign","HF_HUB_OFFLINE=0","PATH=fixture"}),";")
 if strings.Contains(env,"foreign")||strings.Contains(env,"OFFLINE=0")||!strings.Contains(env,"HF_HUB_OFFLINE=1")||!strings.Contains(env,"PATH=fixture"){t.Fatal(env)}
}
const comfyCheckpointFixture=`{"CheckpointLoaderSimple":{"input":{"required":{"ckpt_name":[["sdxl.safetensors","sub/sd15.safetensors","sub\\other.safetensors","sdxl.safetensors","../bad.safetensors","C:\\bad.safetensors","legacy.ckpt"]]}}}}`
func TestComfyPreset(t *testing.T){
 names,e:=parseComfyCheckpoints(json.RawMessage(comfyCheckpointFixture))
 if e!=nil||len(names)!=3||names[0]!="sdxl.safetensors"{t.Fatal(names,e)}
 if _,e=parseComfyCheckpoints(json.RawMessage(`{}`));e==nil{t.Fatal("accepted missing loader")}
 q:=imagePresetRequest{Checkpoint:"sdxl.safetensors",Size:768}
 graph,e:=buildImagePreset(q,42);if e!=nil||len(graph)!=7{t.Fatal(graph,e)}
 raw,e:=json.Marshal(graph);if e!=nil{t.Fatal(e)}
 replaced,e:=workflow(raw,"A landscape");if e!=nil{t.Fatal(e)}
 n:=replaced["2"].(map[string]any)["inputs"].(map[string]any)
 if n["text"]!="A landscape"{t.Fatal(n)}
 sampler:=replaced["5"].(map[string]any)["inputs"].(map[string]any)
 if sampler["seed"]!=float64(42)||sampler["steps"]!=float64(20){t.Fatal(sampler)}
 if _,e=buildImagePreset(imagePresetRequest{Checkpoint:"../bad.safetensors",Size:512},0);e==nil{t.Fatal("accepted unsafe name")}
 if _,e=buildImagePreset(imagePresetRequest{Checkpoint:"sdxl.safetensors",Size:4096},0);e==nil{t.Fatal("accepted excessive image size")}
}
func TestComfyAPI(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){
  if r.URL.Path!="/object_info/CheckpointLoaderSimple"{t.Errorf("unexpected %s",r.URL.Path);w.WriteHeader(404);return}
  w.Write([]byte(comfyCheckpointFixture))
 })
 for _,p:=range []string{"/api/comfy/checkpoints","/api/comfy/start","/api/comfy/image-workflow"}{
  if w:=req(t,s,"GET",p,nil,false);w.Code!=403{t.Fatal(p,w.Code)}
 }
 if w:=req(t,s,"GET","/api/comfy/checkpoints",nil,true);w.Code!=200||!strings.Contains(w.Body.String(),"sdxl.safetensors"){t.Fatal(w.Code,w.Body.String())}
 if w:=req(t,s,"POST","/api/comfy/start",map[string]any{"layout":"unknown","exe":"anything"},true);w.Code!=400{t.Fatal(w.Code)}
 if w:=req(t,s,"POST","/api/comfy/start",map[string]any{"layout":"portable-amd"},true);w.Code!=409{t.Fatal(w.Code)}
 if w:=req(t,s,"POST","/api/comfy/image-workflow",imagePresetRequest{Checkpoint:"uninstalled.safetensors",Size:512},true);w.Code!=409{t.Fatal(w.Code)}
 if w:=req(t,s,"POST","/api/comfy/image-workflow",imagePresetRequest{Checkpoint:"sdxl.safetensors",Size:512},true);w.Code!=200||!strings.Contains(w.Body.String(),"{{PROMPT}}"){t.Fatal(w.Code,w.Body.String())}
}
