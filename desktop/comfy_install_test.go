package main

import (
 "archive/tar"
 "bytes"
 "context"
 "crypto/sha256"
 "encoding/hex"
 "io"
 "net/http"
 "net/url"
 "os"
 "os/exec"
 "path/filepath"
 "runtime"
 "strings"
 "testing"
)

func comfyReleaseFixture()engineRelease{
 var r engineRelease
 r.Tag="v0.47.0"
 for _,gpu:=range []string{"amd","nvidia","intel"}{
  name,_:=comfyPackage(gpu)
  r.Assets=append(r.Assets,struct{Name string `json:"name"`;Size int64 `json:"size"`;Digest string `json:"digest"`;URL string `json:"browser_download_url"`}{name,100,"sha256:"+strings.Repeat("a",64),comfyArchiveURL(r.Tag,name)})
 }
 return r
}
func TestComfyInstallPlan(t *testing.T){
 r:=comfyReleaseFixture()
 for _,gpu:=range []string{"amd","nvidia","intel"}{
  p,e:=selectComfyPlan(r,gpu)
  name,_:=comfyPackage(gpu)
  if e!=nil||p.GPU!=gpu||p.Asset.Name!=name||p.Total!=100||!digestPattern.MatchString(p.Fingerprint){t.Fatal(p,e)}
  again,e:=selectComfyPlan(r,gpu);if e!=nil||again.Fingerprint!=p.Fingerprint{t.Fatal(again,e)}
 }
 if _,e:=selectComfyPlan(r,"auto");e==nil{t.Fatal("unselected GPU")}
 r.Assets[0].Digest="";if _,e:=selectComfyPlan(r,"amd");e==nil{t.Fatal("missing digest")}
 r=comfyReleaseFixture();r.Preview=true;if _,e:=selectComfyPlan(r,"amd");e==nil{t.Fatal("prerelease")}
 r=comfyReleaseFixture();r.Assets[0].URL="https://example.com/archive.7z";if _,e:=selectComfyPlan(r,"amd");e==nil{t.Fatal("foreign URL")}
 r=comfyReleaseFixture();r.Assets=append(r.Assets,r.Assets[0]);if _,e:=selectComfyPlan(r,"amd");e==nil{t.Fatal("duplicate package")}
 for _,raw:=range []string{comfyReleaseAPI,comfyArchiveURL("v0.47.0","ComfyUI_windows_portable_nvidia.7z"),"https://release-assets.githubusercontent.com/asset?sig=x"}{
  u,_:=url.Parse(raw);if !allowedComfyURL(u){t.Fatal(raw)}
 }
 for _,raw:=range []string{"https://github.com/other/ComfyUI/releases/download/v0.47.0/ComfyUI_windows_portable_amd.7z","http://api.github.com/repos/Comfy-Org/ComfyUI/releases/latest","https://api.github.com/repos/Comfy-Org/ComfyUI/releases/latest?x=1","https://release-assets.githubusercontent.com.evil.example/a","https://github.com/Comfy-Org/ComfyUI/releases/download/v0.47.0/installer.exe","https://huggingface.co/example/model.safetensors"}{
  u,_:=url.Parse(raw);if allowedComfyURL(u){t.Fatal(raw)}
 }
}
func TestComfyDownloadVerification(t *testing.T){
 body:="verified fixture"
 sum:=sha256.Sum256([]byte(body))
 p,e:=selectComfyPlan(comfyReleaseFixture(),"amd");if e!=nil{t.Fatal(e)}
 p.Asset.Size=int64(len(body));p.Asset.Digest=hex.EncodeToString(sum[:])
 client:=&http.Client{Transport:engineTestTransport(func(r *http.Request)(*http.Response,error){
  if r.URL.String()!=comfyArchiveURL(p.Version,p.Asset.Name){t.Fatal(r.URL)}
  return &http.Response{StatusCode:200,Body:io.NopCloser(strings.NewReader(body)),ContentLength:int64(len(body))},nil
 })}
 dest:=filepath.Join(t.TempDir(),"good.7z")
 if e=downloadComfyArchive(context.Background(),client,p,dest,nil);e!=nil{t.Fatal(e)}
 p.Asset.Digest=strings.Repeat("0",64)
 if e=downloadComfyArchive(context.Background(),client,p,filepath.Join(t.TempDir(),"bad.7z"),nil);e==nil{t.Fatal("invalid hash")}
}
type comfyTarEntry struct{name,data string;flag byte}
func comfyTar(t *testing.T,entries []comfyTarEntry)[]byte{
 t.Helper()
 var b bytes.Buffer
 tw:=tar.NewWriter(&b)
 for _,entry:=range entries{
  h:=&tar.Header{Name:entry.name,Mode:0600,Typeflag:entry.flag,Size:int64(len(entry.data))}
  if entry.flag==tar.TypeSymlink||entry.flag==tar.TypeLink{h.Linkname="../outside";h.Size=0}
  if e:=tw.WriteHeader(h);e!=nil{t.Fatal(e)}
  if h.Size>0{if _,e:=tw.Write([]byte(entry.data));e!=nil{t.Fatal(e)}}
 }
 if e:=tw.Close();e!=nil{t.Fatal(e)}
 return b.Bytes()
}
func engineFixtureEntries()[]comfyTarEntry{
 prefix:="ComfyUI_windows_portable/"
 return []comfyTarEntry{
  {prefix+"python_embeded/python.exe","never executed",tar.TypeReg},
  {prefix+"ComfyUI/main.py","never executed",tar.TypeReg},
  {prefix+"ComfyUI/models/checkpoints/example.safetensors","must not be installed",tar.TypeReg},
  {prefix+"ComfyUI/models/vae/example.bin","must not be installed",tar.TypeReg},
  {prefix+"ComfyUI/example.gguf","must not be installed",tar.TypeReg},
 }
}
func TestComfyExtractEngineOnly(t *testing.T){
 dir:=t.TempDir()
 if _,e:=extractComfyTar(context.Background(),bytes.NewReader(comfyTar(t,engineFixtureEntries())),dir);e!=nil{t.Fatal(e)}
 for _,name:=range []string{"python_embeded/python.exe","ComfyUI/main.py"}{
  b,e:=os.ReadFile(filepath.Join(dir,name));if e!=nil||string(b)!="never executed"{t.Fatal(name,e)}
 }
 for _,name:=range []string{"ComfyUI/models/checkpoints/example.safetensors","ComfyUI/models/vae/example.bin","ComfyUI/example.gguf"}{
  if _,e:=os.Lstat(filepath.Join(dir,name));!os.IsNotExist(e){t.Fatal("installed weight",name,e)}
 }
 if st,e:=os.Stat(filepath.Join(dir,"ComfyUI","models","checkpoints"));e!=nil||!st.IsDir(){t.Fatal(st,e)}
}
func TestComfyExtractRejectsUnsafeEntries(t *testing.T){
 for _,entry:=range []comfyTarEntry{
  {"../escape","bad",tar.TypeReg},
  {"/absolute","bad",tar.TypeReg},
  {"ComfyUI_windows_portable/../escape","bad",tar.TypeReg},
  {"ComfyUI_windows_portable/dir\\..\\escape","bad",tar.TypeReg},
  {"ComfyUI_windows_portable/CON.txt","bad",tar.TypeReg},
  {"ComfyUI_windows_portable/a:stream","bad",tar.TypeReg},
  {"ComfyUI_windows_portable/a. ","bad",tar.TypeReg},
  {"ComfyUI_windows_portable/link","",tar.TypeSymlink},
  {"ComfyUI_windows_portable/link","",tar.TypeLink},
  {"ComfyUI_windows_portable/python_embeded/python.exe","duplicate",tar.TypeReg},
  {"ComfyUI_windows_portable_amd/other","mixed root",tar.TypeReg},
 }{
  entries:=append(engineFixtureEntries(),entry)
  if _,e:=extractComfyTar(context.Background(),bytes.NewReader(comfyTar(t,entries)),t.TempDir());e==nil{t.Fatal("accepted",entry.name)}
 }
 ctx,cancel:=context.WithCancel(context.Background());cancel()
 if _,e:=extractComfyTar(ctx,bytes.NewReader(comfyTar(t,engineFixtureEntries())),t.TempDir());e==nil{t.Fatal("ignored cancellation")}
 if _,e:=extractComfyTar(context.Background(),bytes.NewReader(comfyTar(t,engineFixtureEntries()[:1])),t.TempDir());e==nil{t.Fatal("incomplete engine")}
}
func TestWindowsComfy7zConversion(t *testing.T){
 if runtime.GOOS!="windows"{t.Skip("Windows system tar integration")}
 exe:=windowsSystemTar();if exe==""{t.Fatal("Windows system tar missing")}
 root:=t.TempDir()
 for _,entry:=range engineFixtureEntries(){
  dest:=filepath.Join(root,filepath.FromSlash(entry.name))
  if e:=os.MkdirAll(filepath.Dir(dest),0700);e!=nil{t.Fatal(e)}
  if e:=os.WriteFile(dest,[]byte(entry.data),0600);e!=nil{t.Fatal(e)}
 }
 archive:=filepath.Join(t.TempDir(),"fixture.7z")
 cmd:=exec.Command(exe,"-c","--format","7zip","-f",archive,"-C",root,"ComfyUI_windows_portable")
 if output,e:=cmd.CombinedOutput();e!=nil{t.Fatalf("create actual 7z: %v %s",e,output)}
 file,e:=os.Open(archive);if e!=nil{t.Fatal(e)}
 magic:=make([]byte,6);_,e=io.ReadFull(file,magic);file.Close()
 if e!=nil||!bytes.Equal(magic,[]byte{0x37,0x7a,0xbc,0xaf,0x27,0x1c}){t.Fatal("not 7z",magic,e)}
 target:=t.TempDir()
 if e=convertComfyArchive(context.Background(),exe,archive,target);e!=nil{t.Fatal(e)}
 if !regularAbsolute(filepath.Join(target,"ComfyUI","main.py")){t.Fatal("engine missing")}
 if _,e=os.Stat(filepath.Join(target,"ComfyUI","models","checkpoints","example.safetensors"));!os.IsNotExist(e){t.Fatal("installed weight",e)}
}
func TestComfyInstallAuth(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){t.Fatal("unexpected network")})
 for _,path:=range []string{"/api/comfy/install/plan","/api/comfy/install"}{
  if w:=req(t,s,"POST",path,map[string]any{"gpu":"amd"},false);w.Code!=403{t.Fatal(w.Code)}
  if w:=req(t,s,"POST",path,map[string]any{"gpu":"amd","url":"https://evil.example"},true);w.Code!=400{t.Fatal(w.Code)}
  if w:=req(t,s,"POST",path,map[string]any{"gpu":"unknown"},true);w.Code!=400{t.Fatal(w.Code)}
  if w:=req(t,s,"POST",path,map[string]any{"gpu":"amd"},true);w.Code!=409{t.Fatal(w.Code)}
 }
}
