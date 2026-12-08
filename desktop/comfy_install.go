package main

// Opt-in Windows engine installation. Only official stable ComfyUI archives
// are accepted. Windows' system bsdtar streams the verified 7z as tar; it
// never extracts to disk. Go validates every entry before writing it.
import (
 "archive/tar"
 "bytes"
 "context"
 "crypto/sha256"
 "encoding/hex"
 "encoding/json"
 "errors"
 "fmt"
 "io"
 "net/http"
 "net/url"
 "os"
 "os/exec"
 "path/filepath"
 "runtime"
 "strings"
 "time"
)

const comfyReleaseAPI="https://api.github.com/repos/Comfy-Org/ComfyUI/releases/latest"
const maxComfyEntries=150000
const maxComfyExtract int64=32<<30
type comfyInstallPlan struct{
 Version string `json:"version"`
 GPU string `json:"gpu"`
 Platform string `json:"platform,omitempty"`
 Commit string `json:"commit,omitempty"`
 Index string `json:"index,omitempty"`
 Asset engineAsset `json:"asset"`
 Total int64 `json:"total_bytes"`
 Fingerprint string `json:"fingerprint"`
}
type comfyInstallRequest struct{
 GPU string `json:"gpu"`
 Fingerprint string `json:"fingerprint,omitempty"`
}
func comfyPackage(gpu string)(name,target string){
 switch gpu{
 case "amd":return "ComfyUI_windows_portable_amd.7z","ComfyUI_windows_portable_amd"
 case "nvidia":return "ComfyUI_windows_portable_nvidia.7z","ComfyUI_windows_portable"
 case "intel":return "ComfyUI_windows_portable_intel.7z","ComfyUI_windows_portable_intel"
 default:return "",""
 }
}
func comfyArchiveURL(tag,name string)string{
 return "https://github.com/Comfy-Org/ComfyUI/releases/download/"+tag+"/"+name
}
func allowedComfyURL(u *url.URL)bool{
 if u==nil||u.Scheme!="https"||u.User!=nil||u.Port()!=""||u.Fragment!=""{return false}
 switch u.Hostname(){
 case "api.github.com":return u.Path=="/repos/Comfy-Org/ComfyUI/releases/latest"&&u.RawQuery==""
 case "github.com":
  if u.RawQuery!=""{return false}
  p:=strings.Split(strings.TrimPrefix(u.Path,"/"),"/")
  if len(p)!=6||p[0]!="Comfy-Org"||p[1]!="ComfyUI"||p[2]!="releases"||p[3]!="download"{return false}
  if _,ok:=parseVersion(p[4]);!ok||!strings.HasPrefix(p[4],"v"){return false}
  for _,gpu:=range []string{"amd","nvidia","intel"}{name,_:=comfyPackage(gpu);if p[5]==name{return true}}
 case "release-assets.githubusercontent.com","objects.githubusercontent.com":
  return true
 }
 return false
}
func comfyInstallHTTP()*http.Client{
 c:=engineHTTP()
 c.CheckRedirect=func(req *http.Request,via []*http.Request)error{
  if len(via)>4||!allowedComfyURL(req.URL){return errors.New("Redirection ComfyUI refusée")}
  req.Header.Del("Referer")
  return nil
 }
 return c
}
func comfyInstallGet(ctx context.Context,c *http.Client,raw string)(*http.Response,error){
 u,e:=url.Parse(raw)
 if e!=nil||!allowedComfyURL(u){return nil,errors.New("URL ComfyUI non autorisée")}
 req,e:=http.NewRequestWithContext(ctx,"GET",u.String(),nil);if e!=nil{return nil,e}
 req.Header.Set("User-Agent","Claude-local-engine/"+appVersion)
 if u.Host=="api.github.com"{req.Header.Set("Accept","application/vnd.github+json")}else{req.Header.Set("Accept","application/octet-stream")}
 res,e:=c.Do(req);if e!=nil{return nil,e}
 if res.StatusCode!=200{res.Body.Close();return nil,fmt.Errorf("ComfyUI : HTTP %d",res.StatusCode)}
 return res,nil
}
func selectComfyPlan(r engineRelease,gpu string)(comfyInstallPlan,error){
 p:=comfyInstallPlan{Version:r.Tag,GPU:gpu,Platform:"windows"}
 name,_:=comfyPackage(gpu)
 _,ok:=parseVersion(r.Tag)
 if name==""||!ok||!strings.HasPrefix(r.Tag,"v")||r.Draft||r.Preview{return p,errors.New("Paquet stable ComfyUI AMD, NVIDIA ou Intel requis")}
 count:=0
 for _,a:=range r.Assets{
  if a.Name!=name{continue}
  count++
  d:=strings.TrimPrefix(a.Digest,"sha256:")
  if a.Size<=0||a.Size>maxEngineArchive||!strings.HasPrefix(a.Digest,"sha256:")||!digestPattern.MatchString(d)||a.URL!=comfyArchiveURL(r.Tag,name){
   return p,errors.New("Archive ComfyUI ou SHA-256 invalide")
  }
  p.Asset=engineAsset{Name:name,Size:a.Size,Digest:strings.ToLower(d)}
  p.Total=a.Size
 }
 if count!=1{return p,errors.New("Paquet officiel absent ou ambigu")}
 raw,e:=json.Marshal(p);if e!=nil{return p,e}
 hash:=sha256.Sum256(raw);p.Fingerprint=hex.EncodeToString(hash[:]);return p,nil
}
func fetchComfyPlan(ctx context.Context,c *http.Client,gpu string)(comfyInstallPlan,error){
 ctx,cancel:=context.WithTimeout(ctx,35*time.Second);defer cancel()
 res,e:=comfyInstallGet(ctx,c,comfyReleaseAPI);if e!=nil{return comfyInstallPlan{},e};defer res.Body.Close()
 b,e:=io.ReadAll(io.LimitReader(res.Body,2<<20+1));if e!=nil{return comfyInstallPlan{},e}
 if len(b)>2<<20{return comfyInstallPlan{},errors.New("Métadonnées ComfyUI trop volumineuses")}
 var r engineRelease
 if e=json.Unmarshal(b,&r);e!=nil{return comfyInstallPlan{},e}
 return selectComfyPlan(r,gpu)
}
func windowsSystemTar()string{
 if runtime.GOOS!="windows"{return ""}
 root:=os.Getenv("SystemRoot")
 if !filepath.IsAbs(root){return ""}
 exe:=filepath.Join(root,"System32","tar.exe")
 if !regularAbsolute(exe){return ""}
 return exe
}
func(s *Studio) canInstallComfy()bool{
 if runtime.GOOS=="linux"{_,e:=s.linuxComfyTarget();return e==nil}
 if runtime.GOOS!="windows"||runtime.GOARCH!="amd64"||!defaultComfy(s.comfy)||windowsSystemTar()==""||len(findComfyAt(s.root,runtime.GOOS))!=0{return false}
 return true
}
func(s *Studio) comfyInstallTarget(gpu string)(string,error){
 if runtime.GOOS=="linux"{
  if linuxComfyIndex(gpu)==""{return "",errors.New("GPU incompatible")}
  return s.linuxComfyTarget()
 }
 _,folder:=comfyPackage(gpu)
 if folder==""||!s.canInstallComfy(){return "",errors.New("Installation portable Windows x64 indisponible ou moteur déjà présent")}
 dest:=filepath.Join(s.root,"engines",folder)
 if _,e:=os.Lstat(dest);!os.IsNotExist(e){return "",errors.New("Dossier ComfyUI déjà présent ; aucun remplacement")}
 return dest,nil
}
func downloadComfyArchive(ctx context.Context,c *http.Client,p comfyInstallPlan,dest string,progress func(int))error{
 a:=p.Asset
 res,e:=comfyInstallGet(ctx,c,comfyArchiveURL(p.Version,a.Name));if e!=nil{return e};defer res.Body.Close()
 if res.ContentLength>=0&&res.ContentLength!=a.Size{return errors.New("Taille ComfyUI inattendue")}
 file,e:=os.OpenFile(dest,os.O_CREATE|os.O_EXCL|os.O_WRONLY,0600);if e!=nil{return e}
 h:=sha256.New()
 meter:=&updateProgressReader{r:io.LimitReader(engineContextReader{ctx,res.Body},a.Size+1),total:a.Size,notify:progress}
 n,e:=io.Copy(io.MultiWriter(file,h),meter)
 if e==nil{e=file.Sync()};ce:=file.Close();if e==nil{e=ce}
 if e!=nil{return e}
 if n!=a.Size||hex.EncodeToString(h.Sum(nil))!=a.Digest{return errors.New("Taille ou SHA-256 ComfyUI incorrect")}
 return nil
}
// Accept the official portable directory names; normalize the chosen package
// into the existing Claude layout. Never trust a path from the archive.
func comfyArchiveRoot(s string)bool{
 switch strings.ToLower(s){
 case "comfyui_windows_portable","comfyui_windows_portable_amd","comfyui_windows_portable_nvidia","comfyui_windows_portable_intel":return true
 }
 return false
}
func isComfyWeight(name string)bool{
 p:=strings.ToLower(strings.ReplaceAll(name,"\\","/"))
 if p=="comfyui/models"||strings.HasPrefix(p,"comfyui/models/"){return true}
 // Also exclude known creation weight formats if present elsewhere in the
 // package. Python libraries and application resources are retained.
 switch filepath.Ext(p){
 case ".safetensors",".gguf",".ckpt":return true
 }
 return false
}
func extractComfyTar(ctx context.Context,r io.Reader,target string)(int64,error){
 tr:=tar.NewReader(r)
 var count int
 var total int64
 var archiveRoot string
 for{
  if e:=ctx.Err();e!=nil{return total,e}
  h,e:=tr.Next()
  if e==io.EOF{break};if e!=nil{return total,e}
  count++
  if count>maxComfyEntries||h.Size<0||h.Size>maxComfyExtract-total{return total,errors.New("Limite d'extraction ComfyUI dépassée")}
  total+=h.Size
  dir:=h.Typeflag==tar.TypeDir
  if !dir&&h.Typeflag!=tar.TypeReg&&h.Typeflag!=tar.TypeRegA{return total,errors.New("Entrée archive non ordinaire (lien ou périphérique)")}
  raw:=strings.TrimPrefix(strings.ReplaceAll(h.Name,"\\","/"),"./")
  if _,e=safeEngineEntry(raw,dir);e!=nil{return total,e}
  parts:=strings.SplitN(strings.TrimSuffix(raw,"/"),"/",2)
  if !comfyArchiveRoot(parts[0]){return total,errors.New("Dossier racine ComfyUI non reconnu")}
  if archiveRoot==""{archiveRoot=parts[0]}else if !strings.EqualFold(archiveRoot,parts[0]){return total,errors.New("Plusieurs racines dans l'archive ComfyUI")}
  if len(parts)==1{
   if !dir{return total,errors.New("Racine archive non valide")}
   continue
  }
  rel,e:=safeEngineEntry(parts[1],dir);if e!=nil{return total,e}
  dest:=filepath.Join(target,rel)
  if dir{if e=os.MkdirAll(dest,0700);e!=nil{return total,e};continue}
  if isComfyWeight(rel){
   // Do not install any model from the engine package, even a future one
   // that ships example weights. Consume the entry with cancellation.
   if _,e=io.Copy(io.Discard,engineContextReader{ctx,tr});e!=nil{return total,e}
   continue
  }
  if e=os.MkdirAll(filepath.Dir(dest),0700);e!=nil{return total,e}
  out,e:=os.OpenFile(dest,os.O_CREATE|os.O_EXCL|os.O_WRONLY,0600);if e!=nil{return total,e}
  n,e:=io.Copy(out,engineContextReader{ctx,tr});ce:=out.Close();if e==nil{e=ce}
  if e!=nil{return total,e};if n!=h.Size{return total,errors.New("Taille d'entrée ComfyUI incorrecte")}
 }
 if archiveRoot==""||!regularAbsolute(filepath.Join(target,"python_embeded","python.exe"))||!regularAbsolute(filepath.Join(target,"ComfyUI","main.py")){
  return total,errors.New("Paquet ComfyUI incomplet (Python ou main.py absent)")
 }
 // Preserve the model directory structure for the user's own weights.
 for _,name:=range []string{"checkpoints","diffusion_models","text_encoders","vae","loras"}{
  if e:=os.MkdirAll(filepath.Join(target,"ComfyUI","models",name),0700);e!=nil{return total,e}
 }
 return total,nil
}
type comfyArchiveLog struct{b bytes.Buffer}
func(l *comfyArchiveLog)Write(p []byte)(int,error){
 n:=len(p);remaining:=4096-l.b.Len()
 if remaining>0{if len(p)>remaining{p=p[:remaining]};_,_=l.b.Write(p)}
 return n,nil
}
func convertComfyArchive(ctx context.Context,exe,archive,target string)error{
 if !regularAbsolute(exe)||!regularAbsolute(archive)||!filepath.IsAbs(target){return errors.New("Extracteur ou archive indisponible")}
 // -P preserves paths in the tar stream so Go can reject unsafe entries.
 // @archive is bsdtar's archive conversion mode; no filesystem extraction.
 cmd:=exec.CommandContext(ctx,exe,"-c","-P","--format","pax","-f","-","@"+archive)
 cmd.Dir=filepath.Dir(archive)
 log:=&comfyArchiveLog{};cmd.Stderr=log
 stdout,e:=cmd.StdoutPipe();if e!=nil{return e}
 if e=cmd.Start();e!=nil{return e}
 _,e=extractComfyTar(ctx,stdout,target)
 if e==nil{
  var n int64
  n,e=io.Copy(io.Discard,io.LimitReader(engineContextReader{ctx,stdout},1<<20+1))
  if e==nil&&n>1<<20{e=errors.New("Fin d'archive ComfyUI invalide")}
 }
 if e!=nil{_ = cmd.Process.Kill()}
 wait:=cmd.Wait()
 if e!=nil{return e}
 if wait!=nil{return fmt.Errorf("Conversion 7z impossible : %w (%s)",wait,strings.TrimSpace(log.b.String()))}
 return nil
}
func(s *Studio) installComfyPortable(ctx context.Context,q comfyInstallRequest)error{
 target,e:=s.comfyInstallTarget(q.GPU);if e!=nil{return e}
 if s.comfyReady(ctx){return errors.New("ComfyUI déjà actif ; aucun moteur remplacé")}
 ctx,cancel:=context.WithTimeout(ctx,90*time.Minute);defer cancel()
 c:=comfyInstallHTTP();defer c.CloseIdleConnections()
 plan,e:=fetchComfyPlan(ctx,c,q.GPU);if e!=nil{return e}
 if plan.Fingerprint!=q.Fingerprint{return errors.New("Release ComfyUI modifiée ; vérifiez de nouveau avant installation")}
 parent:=filepath.Dir(target)
 if e=os.MkdirAll(parent,0700);e!=nil{return e}
 stage,e:=os.MkdirTemp(parent,".comfy-install-");if e!=nil{return e};defer os.RemoveAll(stage)
 archive:=filepath.Join(stage,plan.Asset.Name)
 s.change(func(j *Job){j.Text="Téléchargement de "+plan.Asset.Name+" (moteur uniquement)";j.Progress=""})
 if e=downloadComfyArchive(ctx,c,plan,archive,func(p int){s.change(func(j *Job){j.Progress=fmt.Sprintf("%d %%",p)})});e!=nil{return e}
 payload:=filepath.Join(stage,"payload");if e=os.Mkdir(payload,0700);e!=nil{return e}
 s.change(func(j *Job){j.Text="SHA-256 vérifié. Extraction du moteur sans modèles…";j.Progress=""})
 if e=convertComfyArchive(ctx,windowsSystemTar(),archive,payload);e!=nil{return e}
 if e=ctx.Err();e!=nil{return e}
 data,e:=json.MarshalIndent(plan,"","  ");if e!=nil{return e}
 if e=os.WriteFile(filepath.Join(payload,"claude-engine-release.json"),data,0600);e!=nil{return e}
 if _,e=s.comfyInstallTarget(q.GPU);e!=nil{return e}
 if e=os.Rename(payload,target);e!=nil{return e}
 s.change(func(j *Job){j.Text="ComfyUI "+plan.Version+" installé, sans modèles. Cliquez sur Démarrer ComfyUI ; ajoutez vos propres modèles.";j.Progress=""})
 return nil
}
func(s *Studio) comfyInstallAPI(w http.ResponseWriter,r *http.Request){
 if r.Method!="POST"{reject(w,405,"Méthode interdite");return}
 var q comfyInstallRequest
 if e:=decode(w,r,&q);e!=nil{reject(w,400,"Requête invalide");return}
 if name,_:=comfyPackage(q.GPU);name==""{reject(w,400,"Choisissez AMD, NVIDIA ou Intel");return}
 if _,e:=s.comfyInstallTarget(q.GPU);e!=nil{reject(w,409,e.Error());return}
 switch r.URL.Path{
 case "/api/comfy/install/plan":
  if q.Fingerprint!=""{reject(w,400,"Plan invalide");return}
  if runtime.GOOS=="linux"{
   p,e:=linuxComfyPlan(q.GPU);if e!=nil{reject(w,400,e.Error());return}
   writeJSON(w,200,p);return
  }
  c:=comfyInstallHTTP();defer c.CloseIdleConnections()
  p,e:=fetchComfyPlan(r.Context(),c,q.GPU)
  if e!=nil{reject(w,502,e.Error());return};writeJSON(w,200,p)
 case "/api/comfy/install":
  if !digestPattern.MatchString(q.Fingerprint){reject(w,400,"Confirmez d'abord le plan");return}
  j,e:=s.start("comfy-install",func(ctx context.Context,_ string)error{
   if runtime.GOOS=="linux"{return s.installComfyLinux(ctx,q)}
   return s.installComfyPortable(ctx,q)
  })
  if e!=nil{reject(w,409,e.Error());return};writeJSON(w,202,j)
 default:reject(w,404,"Route inconnue")
 }
}
