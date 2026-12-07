package main

// Optional downloads of the official weights used by the built-in presets.
// Sources and SHA-256 digests are fixed; no arbitrary URLs or paths.
import (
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
 "strconv"
 "strings"
 "time"
)

const maxMediaWeight int64 = 12 << 30

type mediaWeight struct {
 Name string `json:"name"`
 Folder string `json:"folder"`
 URL string `json:"url"`
 Digest string `json:"sha256"`
 Size int64 `json:"size"`
 Existing bool `json:"existing"`
}
type modelInstallPlan struct {
 Kind string `json:"kind"`
 Layout string `json:"layout"`
 Assets []mediaWeight `json:"assets"`
 Total int64 `json:"total_bytes"`
 Fingerprint string `json:"fingerprint"`
}
type modelInstallRequest struct {
 Kind string `json:"kind"`
 Layout string `json:"layout"`
 Fingerprint string `json:"fingerprint,omitempty"`
}

func curatedWeights(kind string)[]mediaWeight{
 const hf="https://huggingface.co/"
 const wan=hf+"Comfy-Org/Wan-2.1/resolve/main/split_files/"
 switch kind {
 case "image":
  return []mediaWeight{{Name:"sd_xl_base_1.0.safetensors",Folder:"checkpoints",URL:hf+"stabilityai/stable-diffusion-xl-base-1.0/resolve/main/sd_xl_base_1.0.safetensors",Digest:"31e35c80fc4829d14f90153f4c74cd59c90b779f6afe05a74cd6120b893f7e5b"}}
 case "video":
  return []mediaWeight{
   {Name:wanModel,Folder:"diffusion_models",URL:wan+"diffusion_models/"+wanModel,Digest:"be531024cd9018cb5b48c40cfbb6a6191645b1c792eb8bf4f8c1c6e10f924dc5"},
   {Name:wanCLIP,Folder:"text_encoders",URL:wan+"text_encoders/"+wanCLIP,Digest:"c3355d30191f1f066b26d93fba017ae9809dce6c627dda5f6a66eaa651204f68"},
   {Name:wanVAE,Folder:"vae",URL:wan+"vae/"+wanVAE,Digest:"2fc39d31359a4b0a64f55876d8ff7fa8d780956ae2cb13463b0223e15148976b"},
  }
 case "musique":
  return []mediaWeight{{Name:aceModel,Folder:"checkpoints",URL:hf+"Comfy-Org/ACE-Step/resolve/main/all_in_one/"+aceModel,Digest:"f07cad74c4adce52ca14ca1bdf74cf3c14cbafb0823b95eca4459467fa369f40"}}
 }
 return nil
}
func modelCDN(u *url.URL)bool{
 if u==nil||u.Scheme!="https"||u.User!=nil||u.Port()!=""||u.Fragment!=""{return false}
 h:=u.Hostname()
 return h=="cas-bridge.xethub.hf.co"||h=="cdn-lfs.huggingface.co"||h=="cdn-lfs.hf.co"||
  (strings.HasPrefix(h,"cdn-lfs-")&&strings.HasSuffix(h,".hf.co")&&!strings.Contains(strings.TrimSuffix(h,".hf.co"),"."))
}
func officialWeight(a mediaWeight)bool{
 for _,kind:=range []string{"image","video","musique"}{
  for _,known:=range curatedWeights(kind){
   if known.Name==a.Name&&known.Folder==a.Folder&&known.URL==a.URL&&known.Digest==a.Digest{return true}
  }
 }
 return false
}
func modelDownloadClient()*http.Client{
 return &http.Client{Transport:&http.Transport{DialContext:(&net.Dialer{Timeout:10*time.Second}).DialContext,TLSHandshakeTimeout:10*time.Second,ResponseHeaderTimeout:30*time.Second,DisableCompression:true},CheckRedirect:func(req *http.Request,via []*http.Request)error{
  if len(via)>4||!modelCDN(req.URL){return errors.New("Redirection de modèle non autorisée")}
  req.Header.Del("Referer")
  return nil
 }}
}
func weightRequest(ctx context.Context,method string,a mediaWeight)(*http.Request,error){
 if !officialWeight(a){return nil,errors.New("Modèle hors catalogue")}
 req,e:=http.NewRequestWithContext(ctx,method,a.URL,nil);if e!=nil{return nil,e}
 req.Header.Set("User-Agent","Claude-local-models/"+appVersion)
 req.Header.Set("Accept-Encoding","identity")
 return req,nil
}
func weightMetadata(ctx context.Context,c *http.Client,a mediaWeight)(mediaWeight,error){
 req,e:=weightRequest(ctx,http.MethodHead,a);if e!=nil{return a,e}
 head:=*c
 head.CheckRedirect=func(*http.Request,[]*http.Request)error{return http.ErrUseLastResponse}
 res,e:=head.Do(req);if e!=nil{return a,e};defer res.Body.Close()
 var digest string
 var size int64
 if res.StatusCode>=300&&res.StatusCode<400{
  digest=strings.Trim(res.Header.Get("X-Linked-Etag"),"\"")
  size,e=strconv.ParseInt(res.Header.Get("X-Linked-Size"),10,64)
  if e!=nil{return a,errors.New("Taille officielle Hugging Face indisponible")}
 }else if res.StatusCode==200{
  digest=strings.Trim(res.Header.Get("X-Linked-Etag"),"\"")
  if digest==""{digest=strings.Trim(res.Header.Get("ETag"),"\"")}
  size=res.ContentLength
 }else{return a,fmt.Errorf("Modèle inaccessible : HTTP %d",res.StatusCode)}
 if !strings.EqualFold(digest,a.Digest)||size<=0||size>maxMediaWeight{return a,errors.New("Empreinte ou taille officielle inattendue : "+a.Name)}
 a.Size=size;return a,nil
}
func(s *Studio) modelInstallRoot(layout string)(string,error){
 if !defaultComfy(s.comfy){return "",errors.New("Installation réservée à ComfyUI local")}
 for _,l:=range findComfyAt(s.root,runtime.GOOS){
  if l.ID!=layout{continue}
  root,e:=filepath.EvalSymlinks(s.root);if e!=nil{return "",e}
  dir,e:=filepath.EvalSymlinks(filepath.Dir(l.script));if e!=nil{return "",e}
  if dir==root||!inside(root,dir){return "",errors.New("ComfyUI situé hors du dossier Claude")}
  return dir,nil
 }
 return "",errors.New("Installation ComfyUI locale introuvable")
}
func modelTarget(root string,a mediaWeight,create bool)(string,bool,error){
 if !officialWeight(a){return "",false,errors.New("Modèle hors catalogue")}
 dir:=root
 for _,part:=range []string{"models",a.Folder}{
  dir=filepath.Join(dir,part)
  st,e:=os.Lstat(dir)
  if os.IsNotExist(e)&&!create{return filepath.Join(root,"models",a.Folder,a.Name),false,nil}
  if os.IsNotExist(e)&&create{
   if e=os.Mkdir(dir,0700);e!=nil&&!os.IsExist(e){return "",false,e}
   st,e=os.Lstat(dir)
  }
  if e!=nil{return "",false,e}
  if !st.IsDir()||st.Mode()&os.ModeSymlink!=0{return "",false,errors.New("Dossier modèle non standard")}
  real,e:=filepath.EvalSymlinks(dir)
  if e!=nil||!inside(root,real)||real==root{return "",false,errors.New("Dossier modèle redirigé hors de ComfyUI")}
 }
 dest:=filepath.Join(dir,a.Name)
 st,e:=os.Lstat(dest)
 if os.IsNotExist(e){return dest,false,nil}
 if e!=nil{return "",false,e}
 if !st.Mode().IsRegular(){return "",false,errors.New("Fichier modèle existant non ordinaire")}
 return dest,true,nil
}
func(s *Studio) makeModelPlan(ctx context.Context,c *http.Client,kind,layout string)(modelInstallPlan,error){
 p:=modelInstallPlan{Kind:kind,Layout:layout,Assets:curatedWeights(kind)}
 if len(p.Assets)==0{return p,errors.New("Atelier inconnu")}
 root,e:=s.modelInstallRoot(layout);if e!=nil{return p,e}
 ctx,cancel:=context.WithTimeout(ctx,60*time.Second);defer cancel()
 for i,a:=range p.Assets{
  _,exists,e:=modelTarget(root,a,false);if e!=nil{return p,e}
  if exists{a.Existing=true;p.Assets[i]=a;continue}
  a,e=weightMetadata(ctx,c,a);if e!=nil{return p,e}
  p.Total+=a.Size;p.Assets[i]=a
 }
 raw,e:=json.Marshal(p);if e!=nil{return p,e}
 hash:=sha256.Sum256(raw);p.Fingerprint=hex.EncodeToString(hash[:]);return p,nil
}
func writeVerifiedWeight(ctx context.Context,r io.Reader,dest string,size int64,digest string,progress func(int))error{
 if size<=0||size>maxMediaWeight||!digestPattern.MatchString(digest){return errors.New("Taille ou empreinte modèle invalide")}
 f,e:=os.CreateTemp(filepath.Dir(dest),".claude-model-*.part");if e!=nil{return e}
 defer os.Remove(f.Name())
 h:=sha256.New()
 meter:=&updateProgressReader{r:io.LimitReader(r,size+1),total:size,notify:progress}
 n,e:=io.Copy(io.MultiWriter(f,h),meter)
 if e==nil{e=f.Sync()};ce:=f.Close();if e==nil{e=ce}
 if e!=nil{return e}
 if n!=size||hex.EncodeToString(h.Sum(nil))!=strings.ToLower(digest){return errors.New("Téléchargement incomplet ou SHA-256 incorrect")}
 if e=ctx.Err();e!=nil{return e}
 // Same-volume atomic no-replace publication (NTFS/ext4). Other volumes
 // fail safely instead of overwriting an existing file.
 if e=os.Link(f.Name(),dest);e!=nil{return fmt.Errorf("Publication sans écrasement impossible (fichier présent ou volume incompatible) : %w",e)}
 return nil
}
func downloadMediaWeight(ctx context.Context,c *http.Client,a mediaWeight,dest string,progress func(int))error{
 req,e:=weightRequest(ctx,http.MethodGet,a);if e!=nil{return e}
 res,e:=c.Do(req);if e!=nil{return e};defer res.Body.Close()
 if res.StatusCode!=200{return fmt.Errorf("Hugging Face : HTTP %d",res.StatusCode)}
 if res.ContentLength>=0&&res.ContentLength!=a.Size{return errors.New("Taille téléchargée inattendue")}
 return writeVerifiedWeight(ctx,res.Body,dest,a.Size,a.Digest,progress)
}
func(s *Studio) installMediaWeights(ctx context.Context,q modelInstallRequest)error{
 c:=modelDownloadClient();defer c.CloseIdleConnections()
 plan,e:=s.makeModelPlan(ctx,c,q.Kind,q.Layout);if e!=nil{return e}
 if plan.Fingerprint!=q.Fingerprint{return errors.New("Le plan a changé ; vérifiez de nouveau avant de télécharger")}
 if plan.Total==0{return errors.New("Fichiers déjà présents ; aucun téléchargement")}
 root,e:=s.modelInstallRoot(q.Layout);if e!=nil{return e}
 var completed int64
 for _,a:=range plan.Assets{
  if a.Existing{continue}
  if e=ctx.Err();e!=nil{return e}
  dest,exists,e:=modelTarget(root,a,true);if e!=nil{return e}
  if exists{return errors.New("Un modèle est apparu depuis la confirmation ; aucun écrasement")}
  s.change(func(j *Job){j.Text="Téléchargement : "+a.Name;j.Progress=fmt.Sprintf("%d %%",completed*100/plan.Total)})
  if e=downloadMediaWeight(ctx,c,a,dest,func(p int){
   percent:=(completed+a.Size*int64(p)/100)*100/plan.Total
   s.change(func(j *Job){j.Progress=fmt.Sprintf("%d %%",percent)})
  });e!=nil{return e}
  completed+=a.Size
 }
 s.change(func(j *Job){j.Text="Fichiers téléchargés et SHA-256 vérifiés. Les modèles déjà présents n'ont pas été remplacés. Redétectez les modèles dans ComfyUI.";j.Progress=""})
 return nil
}
func(s *Studio) modelInstallAPI(w http.ResponseWriter,r *http.Request){
 var q modelInstallRequest
 if r.Method!="POST"{reject(w,405,"Méthode interdite");return}
 if e:=decode(w,r,&q);e!=nil||len(curatedWeights(q.Kind))==0||q.Layout==""{reject(w,400,"Atelier ou installation invalide");return}
 if _,e:=s.modelInstallRoot(q.Layout);e!=nil{reject(w,409,e.Error());return}
 switch r.URL.Path{
 case "/api/comfy/models/plan":
  if q.Fingerprint!=""{reject(w,400,"Vérifiez le plan");return}
  c:=modelDownloadClient();defer c.CloseIdleConnections()
  p,e:=s.makeModelPlan(r.Context(),c,q.Kind,q.Layout);if e!=nil{reject(w,502,e.Error());return}
  writeJSON(w,200,p)
 case "/api/comfy/models/install":
  if !digestPattern.MatchString(q.Fingerprint){reject(w,400,"Confirmez le plan de téléchargement");return}
  j,e:=s.start("model-install",func(ctx context.Context,_ string)error{return s.installMediaWeights(ctx,q)})
  if e!=nil{reject(w,409,e.Error());return};writeJSON(w,202,j)
 default:reject(w,404,"Route inconnue")
 }
}
