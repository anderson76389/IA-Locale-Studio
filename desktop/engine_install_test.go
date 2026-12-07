package main

import (
 "archive/zip"
 "context"
 "crypto/sha256"
 "encoding/hex"
 "io"
 "net/http"
 "net/url"
 "os"
 "path/filepath"
 "strings"
 "testing"
)

func releaseFixture()engineRelease{
 var r engineRelease
 r.Tag="v0.40.20"
 for _,name:=range []string{ollamaBaseZip,ollamaAMDZip}{
  r.Assets=append(r.Assets,struct{Name string `json:"name"`;Size int64 `json:"size"`;Digest string `json:"digest"`;URL string `json:"browser_download_url"`}{name,100,"sha256:"+strings.Repeat("a",64),engineArchiveURL(r.Tag,name)})
 }
 return r
}
func TestEnginePlan(t *testing.T){
 r:=releaseFixture()
 base,e:=selectEnginePlan(r,false);if e!=nil||len(base.Assets)!=1||base.Total!=100{t.Fatal(base,e)}
 amd,e:=selectEnginePlan(r,true);if e!=nil||amd.Total!=200||len(amd.Assets)!=2||amd.Fingerprint==base.Fingerprint{t.Fatal(amd,e)}
 same,e:=selectEnginePlan(r,true);if e!=nil||same.Fingerprint!=amd.Fingerprint{t.Fatal(same,e)}
 r.Assets[0].Digest="";if _,e=selectEnginePlan(r,false);e==nil{t.Fatal("accepted missing hash")}
 r=releaseFixture();r.Preview=true;if _,e=selectEnginePlan(r,false);e==nil{t.Fatal("accepted prerelease")}
 r=releaseFixture();r.Assets[0].URL="https://evil.example/engine.zip";if _,e=selectEnginePlan(r,false);e==nil{t.Fatal("accepted foreign URL")}
 r=releaseFixture();r.Assets=append(r.Assets,r.Assets[0]);if _,e=selectEnginePlan(r,false);e==nil{t.Fatal("accepted duplicate asset")}
 r=releaseFixture();r.Assets=r.Assets[:1];if _,e=selectEnginePlan(r,true);e==nil{t.Fatal("accepted missing AMD package")}
}
func TestEngineURLs(t *testing.T){
 for _,raw:=range []string{ollamaReleaseAPI,engineArchiveURL("v0.40.20",ollamaBaseZip),"https://release-assets.githubusercontent.com/github-production-release-asset/a?sig=x"}{
  u,_:=url.Parse(raw);if !allowedEngineURL(u){t.Fatal(raw)}
 }
 for _,raw:=range []string{"http://github.com/ollama/ollama/releases/download/v1.0.0/"+ollamaBaseZip,"https://github.com/ollama/ollama/releases/download/v1.0.0/install.ps1","https://github.com/other/ollama/releases/download/v1.0.0/"+ollamaBaseZip,"https://api.github.com/repos/ollama/ollama/releases/latest?x=1","https://release-assets.githubusercontent.com.evil.example/a","https://user@github.com/ollama/ollama/releases/download/v1.0.0/"+ollamaBaseZip}{
  u,_:=url.Parse(raw);if allowedEngineURL(u){t.Fatal(raw)}
 }
}
func makeEngineZip(t *testing.T,names []string,symlink bool)string{
 t.Helper()
 path:=filepath.Join(t.TempDir(),"test.zip")
 out,e:=os.Create(path);if e!=nil{t.Fatal(e)}
 w:=zip.NewWriter(out)
 for _,name:=range names{
  h:=&zip.FileHeader{Name:name,Method:zip.Store}
  if symlink{h.SetMode(os.ModeSymlink|0777)}
  file,e:=w.CreateHeader(h);if e!=nil{t.Fatal(e)}
  if _,e=file.Write([]byte("fixture"));e!=nil{t.Fatal(e)}
 }
 if e=w.Close();e!=nil{t.Fatal(e)};if e=out.Close();e!=nil{t.Fatal(e)}
 return path
}
func TestEngineZipSafety(t *testing.T){
 for _,name:=range []string{"../outside","/absolute","C:/file","a\\b","a/../b","x:stream","CON.txt","foo/NUL","foo/COM1.bin","foo/evil. ","foo//file"}{
  if _,e:=safeEngineEntry(name,false);e==nil{t.Fatal("accepted",name)}
 }
 target:=t.TempDir();ctx:=context.Background();b:=extractBudget{}
 archive:=makeEngineZip(t,[]string{"ollama.exe","lib/ollama/test.dll"},false)
 if e:=extractEngineZip(ctx,archive,target,&b);e!=nil{t.Fatal(e)}
 raw,e:=os.ReadFile(filepath.Join(target,"ollama.exe"));if e!=nil||string(raw)!="fixture"||b.Bytes!=14{t.Fatal(string(raw),e,b)}
 if e=extractEngineZip(ctx,archive,target,&b);e==nil{t.Fatal("overwrote existing file")}
 if e=extractEngineZip(ctx,makeEngineZip(t,[]string{"../outside"},false),t.TempDir(),&extractBudget{});e==nil{t.Fatal("accepted traversal")}
 if e=extractEngineZip(ctx,makeEngineZip(t,[]string{"link"},true),t.TempDir(),&extractBudget{});e==nil{t.Fatal("accepted symlink")}
 if e=extractEngineZip(ctx,archive,t.TempDir(),&extractBudget{Bytes:maxEngineExtract});e==nil{t.Fatal("ignored size bound")}
 stopped,cancel:=context.WithCancel(ctx);cancel()
 if e=extractEngineZip(stopped,archive,t.TempDir(),&extractBudget{});e==nil{t.Fatal("ignored cancellation")}
}
func TestEngineInstallAuthentication(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){t.Error("unexpected request")})
 for _,path:=range []string{"/api/engine/install/plan","/api/engine/install"}{
  if w:=req(t,s,"POST",path,map[string]any{},false);w.Code!=403{t.Fatal(path,w.Code)}
  if w:=req(t,s,"POST",path,map[string]any{"url":"https://evil.example"},true);w.Code!=400{t.Fatal(path,w.Code)}
 }
}

type engineTestTransport func(*http.Request)(*http.Response,error)
func (f engineTestTransport)RoundTrip(r *http.Request)(*http.Response,error){return f(r)}

func TestEngineDownloadVerification(t *testing.T){
 body:="verified test bytes"
 sum:=sha256.Sum256([]byte(body))
 asset:=engineAsset{Name:ollamaBaseZip,Size:int64(len(body)),Digest:hex.EncodeToString(sum[:])}
 client:=&http.Client{Transport:engineTestTransport(func(r *http.Request)(*http.Response,error){
  if r.URL.String()!=engineArchiveURL("v0.40.20",ollamaBaseZip){t.Fatal(r.URL)}
  return &http.Response{StatusCode:200,Body:io.NopCloser(strings.NewReader(body)),ContentLength:int64(len(body))},nil
 })}
 dest:=filepath.Join(t.TempDir(),"archive.zip")
 if e:=downloadEngineAsset(context.Background(),client,"v0.40.20",asset,dest,nil);e!=nil{t.Fatal(e)}
 b,e:=os.ReadFile(dest);if e!=nil||string(b)!=body{t.Fatal(e,string(b))}
 asset.Digest=strings.Repeat("0",64)
 if e=downloadEngineAsset(context.Background(),client,"v0.40.20",asset,filepath.Join(t.TempDir(),"bad.zip"),nil);e==nil{t.Fatal("accepted incorrect digest")}
 asset.Digest=hex.EncodeToString(sum[:]);asset.Size++
 if e=downloadEngineAsset(context.Background(),client,"v0.40.20",asset,filepath.Join(t.TempDir(),"truncated.zip"),nil);e==nil{t.Fatal("accepted truncated download")}
}
