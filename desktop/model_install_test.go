package main
import (
 "context"
 "crypto/sha256"
 "fmt"
 "io"
 "net/http"
 "net/url"
 "os"
 "path/filepath"
 "strings"
 "testing"
)
type modelFixtureTransport func(*http.Request)(*http.Response,error)
func (f modelFixtureTransport) RoundTrip(r *http.Request)(*http.Response,error){return f(r)}
func TestCuratedModelSources(t *testing.T){
 for _,kind:=range []string{"image","video","musique"}{
  for _,a:=range curatedWeights(kind){
   if !officialWeight(a)||!digestPattern.MatchString(a.Digest)||!strings.HasPrefix(a.URL,"https://huggingface.co/"){t.Fatal(a)}
   a.URL="https://example.org/model";if officialWeight(a){t.Fatal("untrusted URL")}
  }
 }
 if len(curatedWeights("video"))!=3||len(curatedWeights("texte"))!=0{t.Fatal("catalogue")}
 for _,raw:=range []string{"https://cas-bridge.xethub.hf.co/file","https://cdn-lfs-us-1.hf.co/file"}{
  u,_:=url.Parse(raw);if !modelCDN(u){t.Fatal(raw)}
 }
 for _,raw:=range []string{"http://cas-bridge.xethub.hf.co/file","https://cdn-lfs.hf.co.evil.org/file","https://cdn-lfs-a.evil.hf.co/file","https://evil.org/file"}{
  u,_:=url.Parse(raw);if modelCDN(u){t.Fatal(raw)}
 }
}
func TestModelMetadata(t *testing.T){
 a:=curatedWeights("image")[0]
 client:=&http.Client{Transport:modelFixtureTransport(func(r *http.Request)(*http.Response,error){
  if r.Method!="HEAD"||r.URL.String()!=a.URL{t.Fatal(r)}
  h:=make(http.Header);h.Set("X-Linked-Etag",a.Digest);h.Set("X-Linked-Size","12345");h.Set("Location","https://cas-bridge.xethub.hf.co/file")
  return &http.Response{StatusCode:302,Header:h,Body:io.NopCloser(strings.NewReader("")),Request:r},nil
 })}
 got,e:=weightMetadata(context.Background(),client,a);if e!=nil||got.Size!=12345{t.Fatal(got,e)}
 a.Digest=strings.Repeat("0",64);if _,e=weightMetadata(context.Background(),client,a);e==nil{t.Fatal("untrusted digest")}
}
func TestModelVerifiedPublication(t *testing.T){
 dir:=t.TempDir();dest:=filepath.Join(dir,"model.safetensors")
 data:="fixture data";digest:=fmt.Sprintf("%x",sha256.Sum256([]byte(data)))
 ctx:=context.Background()
 if e:=writeVerifiedWeight(ctx,strings.NewReader(data),dest,int64(len(data)),strings.Repeat("0",64),nil);e==nil{t.Fatal("bad digest accepted")}
 if _,e:=os.Stat(dest);!os.IsNotExist(e){t.Fatal("unverified file published")}
 if e:=writeVerifiedWeight(ctx,strings.NewReader(data),dest,int64(len(data)),digest,nil);e!=nil{t.Fatal(e)}
 if e:=writeVerifiedWeight(ctx,strings.NewReader(data),dest,int64(len(data)),digest,nil);e==nil{t.Fatal("existing model replaced")}
 got,e:=os.ReadFile(dest);if e!=nil||string(got)!=data{t.Fatal(got,e)}
 entries,e:=os.ReadDir(dir);if e!=nil||len(entries)!=1{t.Fatal(entries,e)}
 canceled,cancel:=context.WithCancel(ctx);cancel()
 other:=filepath.Join(dir,"other.safetensors")
 if e=writeVerifiedWeight(canceled,strings.NewReader(data),other,int64(len(data)),digest,nil);e==nil{t.Fatal("canceled file published")}
}
func TestModelTargetAndAuth(t *testing.T){
 root:=t.TempDir();a:=curatedWeights("video")[0]
 dest,exists,e:=modelTarget(root,a,true);if e!=nil||exists||!inside(root,dest){t.Fatal(dest,exists,e)}
 if e=os.WriteFile(dest,[]byte("existing"),0600);e!=nil{t.Fatal(e)}
 _,exists,e=modelTarget(root,a,false);if e!=nil||!exists{t.Fatal(exists,e)}
 bad:=a;bad.Folder="../escape";if _,_,e=modelTarget(root,bad,true);e==nil{t.Fatal("path traversal")}
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){t.Fatal("unexpected network")})
 for _,path:=range []string{"/api/comfy/models/plan","/api/comfy/models/install"}{
  q:=modelInstallRequest{Kind:"video",Layout:"unknown"}
  if w:=req(t,s,"POST",path,q,false);w.Code!=403{t.Fatal(w.Code)}
  if w:=req(t,s,"POST",path,q,true);w.Code!=409{t.Fatal(w.Code)}
 }
}
