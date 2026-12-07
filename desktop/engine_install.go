package main

// User-initiated installation from the official Ollama GitHub release only.
// No downloaded installer or script is executed. All files are staged and
// checked before the portable directory becomes visible to engine discovery.
import (
 "archive/zip"
 "context"
 "crypto/sha256"
 "encoding/hex"
 "encoding/json"
 "errors"
 "fmt"
 "io"
 "net"
 "net/http"
 "net/url"
 "os"
 "path/filepath"
 "runtime"
 "strings"
 "time"
)

const ollamaReleaseAPI = "https://api.github.com/repos/ollama/ollama/releases/latest"
const ollamaBaseZip = "ollama-windows-amd64.zip"
const ollamaAMDZip = "ollama-windows-amd64-rocm.zip"
const ollamaLinuxArchive = "ollama-linux-amd64.tar.zst"
const ollamaLinuxAMDArchive = "ollama-linux-amd64-rocm.tar.zst"
const maxEngineArchive int64 = 6 << 30
const maxEngineExtract int64 = 20 << 30
const maxEngineEntries = 20000

type engineAsset struct {
 Name string `json:"name"`
 Size int64 `json:"size"`
 Digest string `json:"digest"`
}
type engineRelease struct {
 Tag string `json:"tag_name"`
 Draft bool `json:"draft"`
 Preview bool `json:"prerelease"`
 Assets []struct{
  Name string `json:"name"`
  Size int64 `json:"size"`
  Digest string `json:"digest"`
  URL string `json:"browser_download_url"`
 } `json:"assets"`
}
type engineInstallPlan struct {
 Version string `json:"version"`
 Platform string `json:"platform"`
 AMD bool `json:"amd"`
 Assets []engineAsset `json:"assets"`
 Total int64 `json:"total_bytes"`
 Fingerprint string `json:"fingerprint"`
}

func engineArchiveURL(tag,name string)string{
 return "https://github.com/ollama/ollama/releases/download/"+tag+"/"+name
}
func allowedEngineURL(u *url.URL)bool{
 if u==nil||u.Scheme!="https"||u.User!=nil||u.Port()!=""||u.Fragment!=""{return false}
 switch u.Hostname(){
 case "api.github.com":return u.Path=="/repos/ollama/ollama/releases/latest"&&u.RawQuery==""
 case "github.com":
  if u.RawQuery!=""{return false}
  p:=strings.Split(strings.TrimPrefix(u.Path,"/"),"/")
  if len(p)!=6||p[0]!="ollama"||p[1]!="ollama"||p[2]!="releases"||p[3]!="download"{return false}
  _,ok:=parseVersion(p[4])
  return ok&&strings.HasPrefix(p[4],"v")&&(p[5]==ollamaBaseZip||p[5]==ollamaAMDZip||p[5]==ollamaLinuxArchive||p[5]==ollamaLinuxAMDArchive)
 case "release-assets.githubusercontent.com","objects.githubusercontent.com":
  return true
 }
 return false
}
func engineHTTP()*http.Client{
 return &http.Client{Transport:&http.Transport{
  DialContext:(&net.Dialer{Timeout:10*time.Second}).DialContext,
  TLSHandshakeTimeout:10*time.Second,ResponseHeaderTimeout:30*time.Second,
  DisableCompression:true,
 },CheckRedirect:func(req *http.Request,via []*http.Request)error{
  if len(via)>4||!allowedEngineURL(req.URL){return errors.New("Redirection Ollama refusée")}
  return nil
 }}
}
func engineGet(ctx context.Context,c *http.Client,raw string)(*http.Response,error){
 u,e:=url.Parse(raw)
 if e!=nil||!allowedEngineURL(u){return nil,errors.New("URL Ollama non autorisée")}
 req,e:=http.NewRequestWithContext(ctx,"GET",u.String(),nil);if e!=nil{return nil,e}
 req.Header.Set("User-Agent","Claude-local-engine/"+appVersion)
 if u.Host=="api.github.com"{req.Header.Set("Accept","application/vnd.github+json")}else{req.Header.Set("Accept","application/octet-stream")}
 res,e:=c.Do(req);if e!=nil{return nil,e}
 if res.StatusCode!=http.StatusOK{res.Body.Close();return nil,fmt.Errorf("Ollama : HTTP %d",res.StatusCode)}
 return res,nil
}
func selectEnginePlan(r engineRelease,amd bool)(engineInstallPlan,error){
 return selectEnginePlanFor(r,amd,"windows")
}
func selectEnginePlanFor(r engineRelease,amd bool,platform string)(engineInstallPlan,error){
 p:=engineInstallPlan{Version:r.Tag,AMD:amd,Platform:platform}
 _,ok:=parseVersion(r.Tag)
 if !ok||!strings.HasPrefix(r.Tag,"v")||r.Draft||r.Preview{return p,errors.New("Release Ollama stable requise")}
 var names []string
 switch platform{
 case "windows":names=[]string{ollamaBaseZip};if amd{names=append(names,ollamaAMDZip)}
 case "linux":names=[]string{ollamaLinuxArchive};if amd{names=append(names,ollamaLinuxAMDArchive)}
 default:return p,errors.New("Plateforme non prise en charge")
 }
 for _,name:=range names{
  count:=0
  var found engineAsset
  for _,a:=range r.Assets{
   if a.Name!=name{continue}
   count++
   digest:=strings.TrimPrefix(a.Digest,"sha256:")
   if a.Size<=0||a.Size>maxEngineArchive||!strings.HasPrefix(a.Digest,"sha256:")||!digestPattern.MatchString(digest)||a.URL!=engineArchiveURL(r.Tag,name){
    return p,errors.New("Archive officielle ou SHA-256 invalide : "+name)
   }
   found=engineAsset{Name:name,Size:a.Size,Digest:strings.ToLower(digest)}
  }
  if count!=1{return p,errors.New("Archive officielle absente ou ambiguë : "+name)}
  p.Assets=append(p.Assets,found);p.Total+=found.Size
 }
 raw,e:=json.Marshal(p);if e!=nil{return p,e}
 hash:=sha256.Sum256(raw);p.Fingerprint=hex.EncodeToString(hash[:])
 return p,nil
}
func fetchEnginePlan(ctx context.Context,c *http.Client,amd bool)(engineInstallPlan,error){
 ctx,cancel:=context.WithTimeout(ctx,35*time.Second);defer cancel()
 res,e:=engineGet(ctx,c,ollamaReleaseAPI);if e!=nil{return engineInstallPlan{},e};defer res.Body.Close()
 b,e:=io.ReadAll(io.LimitReader(res.Body,2<<20+1));if e!=nil{return engineInstallPlan{},e}
 if len(b)>2<<20{return engineInstallPlan{},errors.New("Métadonnées Ollama trop volumineuses")}
 var r engineRelease
 if e=json.Unmarshal(b,&r);e!=nil{return engineInstallPlan{},e}
 return selectEnginePlanFor(r,amd,runtime.GOOS)
}
func portableInstallAvailable(s *Studio)bool{
 if (runtime.GOOS!="windows"&&runtime.GOOS!="linux")||runtime.GOARCH!="amd64"||!defaultOllama(s.ollama){return false}
 if runtime.GOOS=="linux"&&linuxZstd()==""{return false}
 if exe,_:=findOllama(s.root);exe!=""{return false}
 _,e:=os.Lstat(filepath.Join(s.root,"engines","ollama"))
 return os.IsNotExist(e)
}
type engineContextReader struct{ctx context.Context;r io.Reader}
func (r engineContextReader)Read(b []byte)(int,error){
 if e:=r.ctx.Err();e!=nil{return 0,e};return r.r.Read(b)
}
func downloadEngineAsset(ctx context.Context,c *http.Client,tag string,a engineAsset,path string,progress func(int))error{
 res,e:=engineGet(ctx,c,engineArchiveURL(tag,a.Name));if e!=nil{return e};defer res.Body.Close()
 if res.ContentLength>=0&&res.ContentLength!=a.Size{return errors.New("Taille de téléchargement Ollama inattendue")}
 file,e:=os.OpenFile(path,os.O_CREATE|os.O_EXCL|os.O_WRONLY,0600);if e!=nil{return e}
 hash:=sha256.New()
 meter:=&updateProgressReader{r:io.LimitReader(engineContextReader{ctx,res.Body},a.Size+1),total:a.Size,notify:progress}
 n,e:=io.Copy(io.MultiWriter(file,hash),meter)
 if e==nil{e=file.Sync()};ce:=file.Close();if e==nil{e=ce}
 if e!=nil{return e}
 if n!=a.Size||hex.EncodeToString(hash.Sum(nil))!=a.Digest{return errors.New("Taille ou SHA-256 Ollama incorrect : "+a.Name)}
 return nil
}
// ZIP names must be safe even on Windows, where aliases, device names,
// alternate streams and trailing dots/spaces have special meaning.
func safeEngineEntry(name string,dir bool)(string,error){
 if dir{name=strings.TrimSuffix(name,"/")}
 if name==""||len(name)>1024||strings.ContainsAny(name,"\\:") {return "",errors.New("Chemin ZIP invalide")}
 for _,p:=range strings.Split(name,"/"){
  if p==""||p=="."||p==".."||len(p)>255||strings.TrimRight(p," .")!=p||strings.ContainsAny(p,"<>\"|?*"){
   return "",errors.New("Chemin ZIP invalide")
  }
  for _,r:=range p{if r<32||r==127{return "",errors.New("Caractère ZIP interdit")}}
  n:=strings.ToUpper(strings.SplitN(p,".",2)[0])
  if n=="CON"||n=="PRN"||n=="AUX"||n=="NUL"||n=="CONIN$"||n=="CONOUT$"||(len(n)==4&&(strings.HasPrefix(n,"COM")||strings.HasPrefix(n,"LPT"))&&n[3]>='0'&&n[3]<='9'){
   return "",errors.New("Nom de périphérique ZIP interdit")
  }
  if strings.HasPrefix(n,"COM")||strings.HasPrefix(n,"LPT"){
   if strings.ContainsAny(n,"¹²³"){return "",errors.New("Nom de périphérique ZIP interdit")}
  }
 }
 path:=filepath.FromSlash(name)
 if !filepath.IsLocal(path){return "",errors.New("Chemin ZIP non local")}
 return path,nil
}
type extractBudget struct{Bytes int64;Entries int}
func extractEngineZip(ctx context.Context,archive,target string,budget *extractBudget)error{
 zr,e:=zip.OpenReader(archive);if e!=nil{return e};defer zr.Close()
 if len(zr.File)>maxEngineEntries-budget.Entries{return errors.New("Trop de fichiers Ollama")}
 for _,z:=range zr.File{
  if e=ctx.Err();e!=nil{return e}
  budget.Entries++
  mode:=z.Mode();dir:=mode.IsDir()
  name,e:=safeEngineEntry(z.Name,dir);if e!=nil{return e}
  dest:=filepath.Join(target,name)
  if dir{if e=os.MkdirAll(dest,0700);e!=nil{return e};continue}
  if !mode.IsRegular()||z.UncompressedSize64>uint64(maxEngineExtract-budget.Bytes){return errors.New("Type de fichier ou taille ZIP non autorisé")}
  if e=os.MkdirAll(filepath.Dir(dest),0700);e!=nil{return e}
  source,e:=z.Open();if e!=nil{return e}
  out,e:=os.OpenFile(dest,os.O_CREATE|os.O_EXCL|os.O_WRONLY,0600)
  if e!=nil{source.Close();return e}
  n,e:=io.Copy(out,io.LimitReader(engineContextReader{ctx,source},int64(z.UncompressedSize64)+1))
  se:=source.Close();oe:=out.Close();if e==nil{e=se};if e==nil{e=oe}
  if e!=nil{return e}
  if n!=int64(z.UncompressedSize64){return errors.New("Taille ZIP incohérente")}
  budget.Bytes+=n
 }
 return nil
}
func (s *Studio) installPortableOllama(ctx context.Context,amd bool,fingerprint string)error{
 if !portableInstallAvailable(s){return errors.New("Installation portable indisponible ou moteur déjà installé")}
 if s.ollamaReady(ctx){return errors.New("Ollama est déjà actif ; aucun moteur remplacé")}
 ctx,cancel:=context.WithTimeout(ctx,90*time.Minute);defer cancel()
 c:=engineHTTP();defer c.CloseIdleConnections()
 plan,e:=fetchEnginePlan(ctx,c,amd);if e!=nil{return e}
 if plan.Fingerprint!=fingerprint{return errors.New("La release Ollama a changé ; vérifiez de nouveau avant installation")}
 parent:=filepath.Join(s.root,"engines")
 if e=os.MkdirAll(parent,0700);e!=nil{return e}
 stage,e:=os.MkdirTemp(parent,".ollama-install-");if e!=nil{return e};defer os.RemoveAll(stage)
 payload:=filepath.Join(stage,"payload");if e=os.Mkdir(payload,0700);e!=nil{return e}
 budget:=extractBudget{}
 var downloaded int64
 for _,a:=range plan.Assets{
  s.change(func(j *Job){j.Text="Téléchargement officiel : "+a.Name;j.Progress=""})
  archive:=filepath.Join(stage,a.Name)
  if e=downloadEngineAsset(ctx,c,plan.Version,a,archive,func(p int){
   percent:=(downloaded+a.Size*int64(p)/100)*100/plan.Total
   s.change(func(j *Job){j.Progress=fmt.Sprintf("%d %%",percent)})
  });e!=nil{return e}
  downloaded+=a.Size
  s.change(func(j *Job){j.Text="SHA-256 vérifié. Extraction : "+a.Name;j.Progress=""})
  if runtime.GOOS=="linux"{
   if e=extractOllamaZstd(ctx,linuxZstd(),archive,payload,&budget);e!=nil{return e}
  }else if e=extractEngineZip(ctx,archive,payload,&budget);e!=nil{return e}
  if e=os.Remove(archive);e!=nil{return e}
 }
 if e=ctx.Err();e!=nil{return e}
 binary:=filepath.Join(payload,"ollama.exe")
 if runtime.GOOS=="linux"{binary=filepath.Join(payload,"bin","ollama")}
 if !regularAbsolute(binary){return errors.New("Exécutable Ollama absent de l'archive")}
 data,e:=json.MarshalIndent(plan,"","  ");if e!=nil{return e}
 if e=os.WriteFile(filepath.Join(payload,"claude-engine-release.json"),data,0600);e!=nil{return e}
 target:=filepath.Join(parent,"ollama")
 if _,e=os.Lstat(target);!os.IsNotExist(e){return errors.New("Dossier Ollama déjà présent ; aucun fichier remplacé")}
 if e=os.Rename(payload,target);e!=nil{return e}
 s.change(func(j *Job){j.Text="Ollama "+plan.Version+" installé et vérifié. Cliquez sur Démarrer Ollama.";j.Progress=""})
 return nil
}
