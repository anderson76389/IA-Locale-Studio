package main

// Launch only a previously installed, explicitly chosen ComfyUI environment.
// No arbitrary executable, script path or CLI options are accepted over HTTP.
import (
 "context"
 "crypto/rand"
 "encoding/binary"
 "encoding/json"
 "errors"
 "fmt"
 "net"
 "net/http"
 "os"
 "os/exec"
 "path/filepath"
 "runtime"
 "sort"
 "strings"
 "sync"
 "time"
)

type comfyLayout struct {
 ID string `json:"id"`
 Label string `json:"label"`
 Portable bool `json:"portable"`
 python, script, dir string
}
type comfySetup struct {
 CanStart bool `json:"can_start"`
 CanInstall bool `json:"can_install"`
 InstallHint string `json:"install_hint,omitempty"`
 Installs []comfyLayout `json:"installs"`
}
func defaultComfy(base string)bool{
 return base=="http://127.0.0.1:8188"||base=="http://localhost:8188"
}
func findComfyAt(root,platform string)[]comfyLayout{
 layouts:=[]comfyLayout{}
 engines:=filepath.Join(root,"engines")
 if platform=="windows"{
  for _,p:=range []struct{id,dir,label string}{
   {"portable-amd","ComfyUI_windows_portable_amd","ComfyUI portable AMD"},
   {"portable-nvidia","ComfyUI_windows_portable","ComfyUI portable (standard)"},
   {"portable-intel","ComfyUI_windows_portable_intel","ComfyUI portable Intel"},
   {"portable-local","comfyui-portable","ComfyUI portable local"},
  }{
   dir:=filepath.Join(engines,p.dir)
   python:=filepath.Join(dir,"python_embeded","python.exe")
   script:=filepath.Join(dir,"ComfyUI","main.py")
   if regularAbsolute(python)&&regularAbsolute(script){
    layouts=append(layouts,comfyLayout{ID:p.id,Label:p.label,Portable:true,python:python,script:script,dir:dir})
   }
  }
 }
 if platform=="windows"||platform=="linux"{
  dir:=filepath.Join(engines,"ComfyUI")
  // A venv may exist before installation has completed.
  if _,e:=os.Lstat(filepath.Join(dir,comfyInstallingMarker));!os.IsNotExist(e){return layouts}
  script:=filepath.Join(dir,"main.py")
  if regularAbsolute(script){
   for _,env:=range []string{".venv","venv"}{
    var python string
    if platform=="windows"{python=filepath.Join(dir,env,"Scripts","python.exe")}else{python=filepath.Join(dir,env,"bin","python")}
    if regularAbsolute(python){
     layouts=append(layouts,comfyLayout{ID:"manual-"+strings.TrimPrefix(env,"."),Label:"ComfyUI local ("+env+")",python:python,script:script,dir:dir})
     // Prefer .venv, do not list duplicate environment identifiers.
     break
    }
   }
  }
 }
 return layouts
}
func (s *Studio) setupComfy()comfySetup{
 installs:=findComfyAt(s.root,runtime.GOOS)
 setup:=comfySetup{CanStart:defaultComfy(s.comfy)&&len(installs)>0,CanInstall:s.canInstallComfy(),Installs:installs}
 if runtime.GOOS=="linux"&&!setup.CanStart{
  if _,e:=s.linuxComfyTarget();e!=nil{setup.InstallHint=e.Error()}else{setup.InstallHint="Linux : Git, Python 3.12–3.14 avec venv et pilote GPU compatible requis. Installation isolée, sans sudo."}
 }
 return setup
}
type comfyStartRequest struct{
 Layout string `json:"layout"`
 CPU bool `json:"cpu"`
 CustomNodes bool `json:"custom_nodes"`
}
func comfyArgs(layout comfyLayout,q comfyStartRequest)[]string{
 args:=[]string{"-s",layout.script,"--listen","127.0.0.1","--port","8188","--disable-auto-launch","--disable-api-nodes"}
 if layout.Portable{args=append(args,"--windows-standalone-build")}
 if q.CPU{args=append(args,"--cpu")}
 if !q.CustomNodes{args=append(args,"--disable-all-custom-nodes")}
 return args
}
func comfyEnv(base []string)[]string{
 overrides:=map[string]string{"PYTHONNOUSERSITE":"1","HF_HUB_OFFLINE":"1","TRANSFORMERS_OFFLINE":"1","HF_DATASETS_OFFLINE":"1"}
 out:=[]string{}
 for _,v:=range base{
  k,_,ok:=strings.Cut(v,"=");k=strings.ToUpper(k)
  if k=="PYTHONPATH"||k=="PYTHONHOME"||k=="PYTHONSTARTUP"{continue}
  if _,replaced:=overrides[k];!ok||!replaced{out=append(out,v)}
 }
 for k,v:=range overrides{out=append(out,k+"="+v)}
 return out
}
func (s *Studio) comfyReady(ctx context.Context)bool{
 ctx,cancel:=context.WithTimeout(ctx,2*time.Second);defer cancel()
 var stats map[string]json.RawMessage
 return api(ctx,s.c,s.comfy,"/system_stats",nil,&stats)==nil&&len(stats["system"])>0&&string(stats["system"])!="null"
}
// Bound startup/process diagnostics to 2 MiB per run.
type comfyLog struct{
 mu sync.Mutex
 file *os.File
 left int64
}
func(l *comfyLog)Write(p []byte)(int,error){
 l.mu.Lock();defer l.mu.Unlock()
 n:=len(p)
 if int64(len(p))>l.left{p=p[:int(l.left)]}
 if len(p)>0{
  written,e:=l.file.Write(p);l.left-=int64(written)
  if e!=nil{return written,e}
 }
 return n,nil
}
func (s *Studio) startComfy(parent context.Context,q comfyStartRequest)error{
 if !defaultComfy(s.comfy){return errors.New("Démarrage intégré réservé à ComfyUI local sur le port 8188")}
 var selected comfyLayout
 for _,l:=range findComfyAt(s.root,runtime.GOOS){if l.ID==q.Layout{selected=l;break}}
 if selected.ID==""{return errors.New("Installation ComfyUI locale introuvable")}
 ctx,cancel:=context.WithTimeout(parent,2*time.Minute);defer cancel()
 if s.comfyReady(ctx){
  s.change(func(j *Job){j.Text="ComfyUI est déjà joignable."});return nil
 }
 if conn,e:=net.DialTimeout("tcp","127.0.0.1:8188",500*time.Millisecond);e==nil{
  conn.Close();return errors.New("Port 8188 occupé ou moteur non prêt ; aucun processus arrêté")
 }
 log,e:=os.CreateTemp(filepath.Join(s.root,"data","logs"),"comfy-start-*.log")
 if e!=nil{return e}
 writer:=&comfyLog{file:log,left:2<<20}
 cmd:=exec.Command(selected.python,comfyArgs(selected,q)...)
 cmd.Dir=selected.dir;cmd.Env=comfyEnv(os.Environ());cmd.Stdout=writer;cmd.Stderr=writer
 if e=cmd.Start();e!=nil{log.Close();return fmt.Errorf("Démarrage ComfyUI : %w",e)}
 done:=make(chan error,1)
 go func(){e:=cmd.Wait();log.Close();done<-e}()
 ticker:=time.NewTicker(600*time.Millisecond);defer ticker.Stop()
 s.change(func(j *Job){j.Text="Chargement de ComfyUI… Journal : "+filepath.Base(log.Name())})
 for{
  select{
  case e:=<-done:return fmt.Errorf("ComfyUI a quitté avant d'être prêt (%v). Voir data/logs/%s",e,filepath.Base(log.Name()))
  case <-ctx.Done():
   _=cmd.Process.Kill()
   return fmt.Errorf("ComfyUI non joignable ; le processus lancé a été arrêté. Voir data/logs/%s",filepath.Base(log.Name()))
  case <-ticker.C:
   if s.comfyReady(ctx){
    select{case e:=<-done:return fmt.Errorf("ComfyUI arrêté au démarrage : %v",e);default:}
    s.change(func(j *Job){j.Text="ComfyUI joignable sur 127.0.0.1:8188. Le moteur reste actif ; GPU à vérifier dans les mesures du moteur."})
    return nil
   }
  }
 }
}

// The engine, not a filename guess or online catalog, reports installed
// checkpoints. This preset intentionally supports only standard local
// SD1.5/SDXL-compatible safetensors checkpoints.
func safeCheckpoint(name string)bool{
 if len(name)>240||!strings.HasSuffix(strings.ToLower(name),".safetensors"){return false}
 return portable(strings.ReplaceAll(name,"\\","/"))
}
func parseComfyCheckpoints(raw json.RawMessage)([]string,error){
 var nodes map[string]struct{Input struct{Required map[string][]json.RawMessage `json:"required"`} `json:"input"`}
 if e:=json.Unmarshal(raw,&nodes);e!=nil{return nil,e}
 row:=nodes["CheckpointLoaderSimple"].Input.Required["ckpt_name"]
 if len(row)==0{return nil,errors.New("Chargeur de checkpoints standard indisponible")}
 var names []string
 if e:=json.Unmarshal(row[0],&names);e!=nil||names==nil{
  return nil,errors.New("Inventaire de checkpoints non reconnu")
 }
 if len(names)>2000{return nil,errors.New("Inventaire trop volumineux ; utilisez un workflow personnalisé")}
 result:=[]string{};seen:=map[string]bool{}
 for _,name:=range names{if safeCheckpoint(name)&&!seen[name]{seen[name]=true;result=append(result,name)}}
 sort.Strings(result)
 return result,nil
}
func (s *Studio) comfyCheckpoints(ctx context.Context)([]string,error){
 ctx,cancel:=context.WithTimeout(ctx,10*time.Second);defer cancel()
 var raw json.RawMessage
 if e:=api(ctx,s.c,s.comfy,"/object_info/CheckpointLoaderSimple",nil,&raw);e!=nil{return nil,fmt.Errorf("ComfyUI : %w",e)}
 return parseComfyCheckpoints(raw)
}
type imagePresetRequest struct{
 Shape string `json:"shape"`
 Checkpoint string `json:"checkpoint"`
 Size int `json:"size"`
}
func validImagePreset(q imagePresetRequest)bool{
 return (q.Shape==""||q.Shape=="square"||q.Shape=="portrait"||q.Shape=="landscape")&&safeCheckpoint(q.Checkpoint)&&(q.Size==512||q.Size==768||q.Size==1024)
}
func buildImagePreset(q imagePresetRequest,seed uint32)(map[string]any,error){
 if !validImagePreset(q){return nil,errors.New("Checkpoint safetensors et taille standard requis")}
 width,height:=q.Size,q.Size
 if q.Shape=="portrait"{width=q.Size*3/4}
 if q.Shape=="landscape"{height=q.Size*3/4}
 node:=func(kind string,inputs map[string]any)any{return map[string]any{"class_type":kind,"inputs":inputs}}
 link:=func(id string,slot int)[]any{return []any{id,slot}}
 return map[string]any{
  "1":node("CheckpointLoaderSimple",map[string]any{"ckpt_name":q.Checkpoint}),
  "2":node("CLIPTextEncode",map[string]any{"text":"{{PROMPT}}","clip":link("1",1)}),
  "3":node("CLIPTextEncode",map[string]any{"text":"","clip":link("1",1)}),
  "4":node("EmptyLatentImage",map[string]any{"width":width,"height":height,"batch_size":1}),
  "5":node("KSampler",map[string]any{"model":link("1",0),"positive":link("2",0),"negative":link("3",0),"latent_image":link("4",0),"seed":seed,"steps":20,"cfg":7.0,"sampler_name":"euler","scheduler":"normal","denoise":1.0}),
  "6":node("VAEDecode",map[string]any{"samples":link("5",0),"vae":link("1",2)}),
  "7":node("SaveImage",map[string]any{"images":link("6",0),"filename_prefix":"Claude"}),
 },nil
}
func(s *Studio) comfyAPI(w http.ResponseWriter,r *http.Request){
 if r.URL.Path=="/api/comfy/install"||r.URL.Path=="/api/comfy/install/plan"{s.comfyInstallAPI(w,r);return}
 if r.URL.Path=="/api/comfy/media-inventory"||r.URL.Path=="/api/comfy/media-workflow"{s.mediaPresetAPI(w,r);return}
 switch r.Method+" "+r.URL.Path{
 case "POST /api/comfy/start":
  var q comfyStartRequest
  if e:=decode(w,r,&q);e!=nil||q.Layout==""{reject(w,400,"Choisissez une installation ComfyUI locale");return}
  setup:=s.setupComfy()
  found:=false;for _,l:=range setup.Installs{if l.ID==q.Layout{found=true;break}}
  if !setup.CanStart||!found{reject(w,409,"Installation ComfyUI indisponible");return}
  j,e:=s.start("comfy-start",func(ctx context.Context,_ string)error{return s.startComfy(ctx,q)})
  if e!=nil{reject(w,409,e.Error());return}
  writeJSON(w,202,j)
 case "GET /api/comfy/checkpoints":
  names,e:=s.comfyCheckpoints(r.Context());if e!=nil{reject(w,502,e.Error());return}
  writeJSON(w,200,names)
 case "POST /api/comfy/image-workflow":
  var q imagePresetRequest
  if e:=decode(w,r,&q);e!=nil||!validImagePreset(q){reject(w,400,"Checkpoint safetensors ou taille invalide");return}
  names,e:=s.comfyCheckpoints(r.Context());if e!=nil{reject(w,502,e.Error());return}
  found:=false;for _,name:=range names{if name==q.Checkpoint{found=true;break}}
  if !found{reject(w,409,"Checkpoint absent de l'inventaire local");return}
  var seed [4]byte
  if _,e=rand.Read(seed[:]);e!=nil{reject(w,500,"Génération de graine impossible");return}
  graph,e:=buildImagePreset(q,binary.LittleEndian.Uint32(seed[:]))
  if e!=nil{reject(w,400,e.Error());return}
  writeJSON(w,200,graph)
 default:reject(w,404,"Route ComfyUI inconnue")
 }
}
