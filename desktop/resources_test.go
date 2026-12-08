package main
import (
 "context"
 "encoding/json"
 "net/http"
 "strings"
 "sync/atomic"
 "testing"
)
func TestResourceInventoryAndUnload(t *testing.T){
 var loaded atomic.Bool;loaded.Store(true)
 var unloads, frees atomic.Int32
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){
  switch r.URL.Path{
  case "/api/tags":
   writeJSON(w,200,map[string]any{"models":[]map[string]any{
    {"name":"local:1","size":1000,"details":map[string]string{"format":"gguf"}},
    {"name":"remote:cloud","size":1000,"details":map[string]string{"format":"gguf"},"remote_host":"https://example.test"},
   }})
  case "/api/ps":
   models:=[]map[string]any{{"name":"remote:cloud","size":1000,"size_vram":999}}
   if loaded.Load(){models=append(models,map[string]any{"name":"local:1","size":1000,"size_vram":700})}
   writeJSON(w,200,map[string]any{"models":models})
  case "/queue":writeJSON(w,200,map[string]any{"queue_running":[]any{},"queue_pending":[]any{}})
  case "/api/generate":
   var q map[string]any
   if e:=json.NewDecoder(r.Body).Decode(&q);e!=nil||q["model"]!="local:1"||q["prompt"]!=""||q["keep_alive"]!=float64(0)||q["stream"]!=false{t.Error(q,e);w.WriteHeader(400);return}
   unloads.Add(1);loaded.Store(false)
   writeJSON(w,200,map[string]any{"done":true,"done_reason":"unload"})
  case "/free":
   var q map[string]bool
   if e:=json.NewDecoder(r.Body).Decode(&q);e!=nil||!q["unload_models"]||!q["free_memory"]{t.Error(q,e);w.WriteHeader(400);return}
   frees.Add(1);w.WriteHeader(200)
  default:t.Errorf("unexpected request %s",r.URL.Path);w.WriteHeader(404)
  }
 })
 if w:=req(t,s,"GET","/api/resources",nil,false);w.Code!=403{t.Fatal(w.Code)}
 w:=req(t,s,"GET","/api/resources",nil,true);var info resourceStatus
 if w.Code!=200||json.Unmarshal(w.Body.Bytes(),&info)!=nil||len(info.Loaded)!=1||info.Loaded[0].Name!="local:1"||info.Loaded[0].VRAM==nil||*info.Loaded[0].VRAM!=700||!info.ComfyIdle{t.Fatal(w.Code,w.Body.String())}
 p:="/api/resources/release"
 q:=releaseResourcesRequest{Engine:"ollama",Model:"local:1",Confirmed:true}
 if w=req(t,s,"POST",p,q,false);w.Code!=403{t.Fatal(w.Code)}
 if w=req(t,s,"POST",p,releaseResourcesRequest{Engine:"ollama",Model:"local:1"},true);w.Code!=400{t.Fatal(w.Code)}
 if w=req(t,s,"POST",p,releaseResourcesRequest{Engine:"ollama",Model:"remote:cloud",Confirmed:true},true);w.Code!=400{t.Fatal(w.Code)}
 if unloads.Load()!=0||frees.Load()!=0{t.Fatal("unconfirmed release")}
 if w=req(t,s,"POST",p,q,true);w.Code!=202{t.Fatal(w.Code,w.Body.String())}
 if j:=await(t,s);j.State!="done"||!strings.Contains(j.Text,"Modèle absent"){t.Fatal(j)}
 if unloads.Load()!=1||loaded.Load(){t.Fatal("unload not verified")}
 if w=req(t,s,"POST",p,q,true);w.Code!=202{t.Fatal(w.Code)}
 if j:=await(t,s);j.State!="error"{t.Fatal("unloaded missing model",j)}
 if unloads.Load()!=1{t.Fatal("unloaded absent model")}
 if w=req(t,s,"POST",p,releaseResourcesRequest{Engine:"comfy",Confirmed:true},true);w.Code!=202{t.Fatal(w.Code,w.Body.String())}
 if j:=await(t,s);j.State!="done"||!strings.Contains(j.Text,"a accepté"){t.Fatal(j)}
 if frees.Load()!=1{t.Fatal("ComfyUI release absent")}
}
func TestResourceReleaseProtectsActiveJobs(t *testing.T){
 var frees atomic.Int32
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){
  if r.URL.Path=="/queue"{writeJSON(w,200,map[string]any{"queue_running":[]any{"external"},"queue_pending":[]any{}});return}
  frees.Add(1);t.Error("unexpected request",r.URL.Path);w.WriteHeader(500)
 })
 p:="/api/resources/release"
 q:=releaseResourcesRequest{Engine:"comfy",Confirmed:true}
 done:=make(chan struct{})
 if _,e:=s.start("texte",func(ctx context.Context,_ string)error{select{case <-done:return nil;case <-ctx.Done():return ctx.Err()}});e!=nil{t.Fatal(e)}
 if w:=req(t,s,"POST",p,q,true);w.Code!=409{close(done);t.Fatal(w.Code)}
 close(done);await(t,s)
 if w:=req(t,s,"POST",p,q,true);w.Code!=202{t.Fatal(w.Code)}
 if j:=await(t,s);j.State!="error"||!strings.Contains(j.Error,"tâches actives"){t.Fatal(j)}
 if frees.Load()!=0{t.Fatal("released busy shared engine")}
}
func TestResourceRejectsMalformedQueue(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){writeJSON(w,200,map[string]any{"queue_running":nil,"queue_pending":[]any{}})})
 if idle,e:=s.comfyIdle(context.Background());e==nil||idle{t.Fatal(idle,e)}
}
