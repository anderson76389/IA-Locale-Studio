package main

import (
 "encoding/json"
 "net/http"
 "path/filepath"
 "os"
 "strings"
 "testing"
 "time"
 "context"
 "sync/atomic"
)

func videoRequest()mediaPresetRequest{
 return mediaPresetRequest{Model:wanModel,CLIP:wanCLIP,VAE:wanVAE,Size:832,Seconds:3}
}
func musicRequest()mediaPresetRequest{
 return mediaPresetRequest{Model:aceModel,Seconds:20}
}
func TestSimpleMediaGraphs(t *testing.T){
 for _,kind:=range []string{"video","musique"}{
  t.Run(kind,func(t *testing.T){
   q:=videoRequest()
   if kind=="musique"{q=musicRequest()}
   graph,e:=buildMediaPreset(kind,q,nil,42);if e!=nil{t.Fatal(e)}
   raw,e:=json.Marshal(graph);if e!=nil{t.Fatal(e)}
   w,e:=workflow(raw,"A local creation");if e!=nil{t.Fatal(e)}
   input:=func(id string)map[string]any{return w[id].(map[string]any)["inputs"].(map[string]any)}
   if kind=="video"{
    if len(w)!=11||input("5")["text"]!="A local creation"||input("7")["length"]!=float64(49)||input("10")["fps"]!=float64(16)||input("11")["format"]!="mp4"{t.Fatal(w)}
    if _,e=buildMediaPreset(kind,mediaPresetRequest{Model:wanModel,CLIP:wanCLIP,VAE:wanVAE,Size:832,Seconds:120},nil,42);e==nil{t.Fatal("unbounded video")}
   }else{
    if len(w)!=10||input("2")["tags"]!="A local creation"||input("2")["lyrics"]!="[instrumental]"||input("4")["seconds"]!=float64(20){t.Fatal(w)}
    q.Lyrics="[verse] Bonjour";g,e:=buildMediaPreset(kind,q,nil,42);if e!=nil||g["2"].(map[string]any)["inputs"].(map[string]any)["lyrics"]!=q.Lyrics{t.Fatal(g,e)}
    q.Lyrics="{{PROMPT}}";if validMediaPreset(kind,q){t.Fatal("ambiguous placeholder")}
    q.Lyrics="";q.Seconds=120;if validMediaPreset(kind,q){t.Fatal("unbounded duration")}
   }
  })
 }
 q:=videoRequest();q.Model="../"+wanModel;if validMediaPreset("video",q){t.Fatal("path traversal")}
 q=videoRequest();q.Model="unrelated.safetensors";if validMediaPreset("video",q){t.Fatal("unsupported model")}
}
func TestSimpleMediaInventoryAPI(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){
  if !strings.HasPrefix(r.URL.Path,"/object_info/"){t.Error("unexpected",r.URL.Path);w.WriteHeader(404);return}
  node:=strings.TrimPrefix(r.URL.Path,"/object_info/")
  fields:=map[string]any{}
  switch node{
  case "UNETLoader":fields["unet_name"]=[]any{[]string{wanModel,"unrelated.safetensors","../"+wanModel}}
  case "CLIPLoader":fields["clip_name"]=[]any{"COMBO",map[string]any{"options":[]string{wanCLIP}}}
  case "VAELoader":fields["vae_name"]=[]any{[]string{wanVAE}}
  case "CheckpointLoaderSimple":fields["ckpt_name"]=[]any{[]string{aceModel,"image.safetensors"}}
  case "SaveVideo":fields["codec"]=[]any{[]string{"auto","h264"}}
  }
  writeJSON(w,200,map[string]any{node:map[string]any{"input":map[string]any{"required":fields}}})
 })
 for _,kind:=range []string{"video","musique"}{
  path:="/api/comfy/media-inventory?kind="+kind
  if w:=req(t,s,"GET",path,nil,false);w.Code!=403{t.Fatal(w.Code)}
  w:=req(t,s,"GET",path,nil,true);var inv mediaInventory
  if w.Code!=200||json.Unmarshal(w.Body.Bytes(),&inv)!=nil||len(inv.Missing)!=0||len(inv.Model)!=1{t.Fatal(w.Code,w.Body.String())}
  q:=videoRequest();if kind=="musique"{q=musicRequest()}
  path="/api/comfy/media-workflow?kind="+kind
  if w=req(t,s,"POST",path,q,false);w.Code!=403{t.Fatal(w.Code)}
  if w=req(t,s,"POST",path,q,true);w.Code!=200{t.Fatal(w.Code,w.Body.String())}
  if kind=="video"&&!strings.Contains(w.Body.String(), "codec"){t.Fatal(w.Body.String())}
  q.Model="not-installed/"+q.Model
  if w=req(t,s,"POST",path,q,true);w.Code!=409{t.Fatal(w.Code,w.Body.String())}
  q.Seconds=10000;if w=req(t,s,"POST",path,q,true);w.Code!=400{t.Fatal(w.Code,w.Body.String())}
 }
}
func TestPreviewHeaders(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){t.Fatal("unexpected external request")})
 job:=id();dir:=s.outputDir(job)
 if e:=os.MkdirAll(dir,0700);e!=nil{t.Fatal(e)}
 if e:=os.WriteFile(filepath.Join(dir,"creation-001.mp4"),[]byte("fixture"),0600);e!=nil{t.Fatal(e)}
 base:="/api/file?job="+job+"&name=creation-001.mp4"
 if w:=req(t,s,"GET",base+"&inline=1",nil,false);w.Code!=403{t.Fatal(w.Code)}
 if w:=req(t,s,"GET",base,nil,true);w.Code!=200||!strings.HasPrefix(w.Header().Get("Content-Disposition"),"attachment"){t.Fatal(w.Code,w.Header())}
 if w:=req(t,s,"GET",base+"&inline=1",nil,true);w.Code!=200||!strings.HasPrefix(w.Header().Get("Content-Disposition"),"inline")||w.Header().Get("Content-Type")!="video/mp4"{t.Fatal(w.Code,w.Header())}
}

func TestPresetInventoryNoConnectionBurst(t *testing.T){
 var active,peak,calls atomic.Int32
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){
  current:=active.Add(1)
  defer active.Add(-1)
  for old:=peak.Load();current>old&&!peak.CompareAndSwap(old,current);old=peak.Load(){}
  calls.Add(1)
  time.Sleep(25*time.Millisecond)
  node:=strings.TrimPrefix(r.URL.Path,"/object_info/")
  writeJSON(w,200,map[string]any{node:map[string]any{}})
 })
 names:=[]string{"UNETLoader","CLIPLoader","VAELoader","ModelSamplingSD3","CLIPTextEncode","EmptyHunyuanLatentVideo","KSampler","VAEDecode","CreateVideo","SaveVideo"}
 nodes,e:=s.presetNodes(context.Background(),names)
 if e!=nil||len(nodes)!=10||calls.Load()!=10||peak.Load()!=1{t.Fatal(len(nodes),e,calls.Load(),peak.Load())}
 ctx,cancel:=context.WithCancel(context.Background());cancel()
 if _,e=s.presetNodes(ctx,names);e==nil{t.Fatal("ignored cancelled context")}
 if calls.Load()!=10{t.Fatal("made requests after cancellation")}
}
func TestPresetInventoryMissingNode(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){writeJSON(w,200,map[string]any{})})
 if _,e:=s.presetNodes(context.Background(),[]string{"SaveVideo"});e==nil||!strings.Contains(e.Error(),"SaveVideo"){t.Fatal(e)}
}
