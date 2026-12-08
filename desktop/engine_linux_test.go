package main

import (
 "archive/tar"
 "bytes"
 "context"
 "os"
 "os/exec"
 "path/filepath"
 "runtime"
 "strings"
 "testing"
)
type linuxTarEntry struct{name,data,link string;flag byte}
func linuxEngineTar(t *testing.T,entries []linuxTarEntry)[]byte{
 t.Helper()
 var b bytes.Buffer
 tw:=tar.NewWriter(&b)
 for _,x:=range entries{
  h:=&tar.Header{Name:x.name,Mode:0644,Typeflag:x.flag,Size:int64(len(x.data)),Linkname:x.link}
  if x.flag==tar.TypeDir{h.Mode=0755}
  if x.name=="./bin/ollama"{h.Mode=0755}
  if e:=tw.WriteHeader(h);e!=nil{t.Fatal(e)}
  if h.Size>0{if _,e:=tw.Write([]byte(x.data));e!=nil{t.Fatal(e)}}
 }
 if e:=tw.Close();e!=nil{t.Fatal(e)}
 return b.Bytes()
}
func linuxEngineFixture()[]linuxTarEntry{
 return []linuxTarEntry{
  {"./","","",tar.TypeDir},
  {"./bin/ollama","never executed","",tar.TypeReg},
  {"./lib/ollama/libfixture.so.1.0","library","",tar.TypeReg},
  {"./lib/ollama/libfixture.so","","libfixture.so.1",tar.TypeSymlink},
  {"./lib/ollama/libfixture.so.1","","libfixture.so.1.0",tar.TypeSymlink},
  {"./lib/ollama/libfixture-copy.so","","./lib/ollama/libfixture.so.1.0",tar.TypeLink},
 }
}
func TestLinuxOllamaPlan(t *testing.T){
 r:=releaseFixture()
 for _,name:=range []string{ollamaLinuxArchive,ollamaLinuxAMDArchive}{
  r.Assets=append(r.Assets,struct{Name string `json:"name"`;Size int64 `json:"size"`;Digest string `json:"digest"`;URL string `json:"browser_download_url"`}{name,100,"sha256:"+strings.Repeat("a",64),engineArchiveURL(r.Tag,name)})
 }
 base,e:=selectEnginePlanFor(r,false,"linux")
 if e!=nil||base.Platform!="linux"||len(base.Assets)!=1||base.Assets[0].Name!=ollamaLinuxArchive{t.Fatal(base,e)}
 amd,e:=selectEnginePlanFor(r,true,"linux")
 if e!=nil||len(amd.Assets)!=2||amd.Assets[1].Name!=ollamaLinuxAMDArchive||amd.Total!=200||amd.Fingerprint==base.Fingerprint{t.Fatal(amd,e)}
 win,e:=selectEnginePlan(r,true)
 if e!=nil||win.Platform!="windows"||win.Fingerprint==amd.Fingerprint{t.Fatal(win,e)}
 if _,e:=selectEnginePlanFor(r,false,"darwin");e==nil{t.Fatal("unsupported platform")}
}
func TestLinuxOllamaExtraction(t *testing.T){
 if runtime.GOOS!="linux"{t.Skip("Linux filesystem semantics")}
 root:=t.TempDir()
 if e:=extractOllamaTar(context.Background(),bytes.NewReader(linuxEngineTar(t,linuxEngineFixture())),root,&extractBudget{});e!=nil{t.Fatal(e)}
 for _,name:=range []string{"libfixture.so","libfixture.so.1","libfixture-copy.so"}{
  b,e:=os.ReadFile(filepath.Join(root,"lib","ollama",name));if e!=nil||string(b)!="library"{t.Fatal(name,b,e)}
 }
 st,e:=os.Stat(filepath.Join(root,"bin","ollama"));if e!=nil||st.Mode().Perm()&0100==0{t.Fatal(st,e)}
 amd:=[]linuxTarEntry{{"lib/ollama/rocm_v7_2/libfixture.so","AMD","",tar.TypeReg}}
 if e=extractOllamaTar(context.Background(),bytes.NewReader(linuxEngineTar(t,amd)),root,&extractBudget{});e!=nil{t.Fatal(e)}
}
func TestLinuxOllamaUnsafe(t *testing.T){
 for _,entry:=range []linuxTarEntry{
  {"../escape","bad","",tar.TypeReg},
  {"/absolute","bad","",tar.TypeReg},
  {"lib/ollama/../../escape","bad","",tar.TypeReg},
  {"lib/ollama/weights.gguf","bad","",tar.TypeReg},
  {"lib/ollama/models/model.bin","bad","",tar.TypeReg},
  {"lib/ollama/blobs/sha256-test","bad","",tar.TypeReg},
  {"lib/ollama/escape","","../../outside",tar.TypeSymlink},
  {"lib/ollama/escape","","/etc/passwd",tar.TypeSymlink},
  {"lib/ollama/escape","","../ollama/file",tar.TypeSymlink},
  {"lib/ollama/escape","","../outside",tar.TypeLink},
  {"lib/ollama/self","","self",tar.TypeSymlink},
  {"lib/ollama/missing","","absent",tar.TypeSymlink},
  {"bin/ollama","","lib/ollama/file",tar.TypeSymlink},
  {"lib/ollama/device","","",tar.TypeFifo},
 }{
  if e:=extractOllamaTar(context.Background(),bytes.NewReader(linuxEngineTar(t,[]linuxTarEntry{entry})),t.TempDir(),&extractBudget{});e==nil{t.Fatal("accepted",entry.name,entry.link)}
 }
 duplicate:=[]linuxTarEntry{{"bin/ollama","one","",tar.TypeReg},{"./bin/ollama","two","",tar.TypeReg}}
 if e:=extractOllamaTar(context.Background(),bytes.NewReader(linuxEngineTar(t,duplicate)),t.TempDir(),&extractBudget{});e==nil{t.Fatal("duplicate binary")}
 ctx,cancel:=context.WithCancel(context.Background());cancel()
 if e:=extractOllamaTar(ctx,bytes.NewReader(linuxEngineTar(t,duplicate)),t.TempDir(),&extractBudget{});e==nil{t.Fatal("ignored cancellation")}
}
func TestLinuxOllamaZstd(t *testing.T){
 if runtime.GOOS!="linux"{t.Skip("Linux zstd integration")}
 exe:=linuxZstd()
 if exe==""{if os.Getenv("CI")!=""{t.Fatal("zstd absent in CI")};t.Skip("install zstd for integration test")}
 dir:=t.TempDir()
 archive:=filepath.Join(dir,"fixture.tar.zst")
 cmd:=exec.Command(exe,"-q","-o",archive)
 cmd.Stdin=bytes.NewReader(linuxEngineTar(t,linuxEngineFixture()))
 if b,e:=cmd.CombinedOutput();e!=nil{t.Fatalf("compress fixture: %v %s",e,b)}
 root:=t.TempDir()
 if e:=extractOllamaZstd(context.Background(),exe,archive,root,&extractBudget{});e!=nil{t.Fatal(e)}
 if !regularAbsolute(filepath.Join(root,"bin","ollama")){t.Fatal("binary absent")}
 if e:=os.WriteFile(archive,[]byte("not zstd"),0600);e!=nil{t.Fatal(e)}
 if e:=extractOllamaZstd(context.Background(),exe,archive,t.TempDir(),&extractBudget{});e==nil{t.Fatal("corrupt archive accepted")}
}
func TestLinuxPortableDiscovery(t *testing.T){
 if runtime.GOOS!="linux"{t.Skip("Linux layout")}
 root:=t.TempDir()
 name:=filepath.Join(root,"engines","ollama","bin","ollama")
 if e:=os.MkdirAll(filepath.Dir(name),0700);e!=nil{t.Fatal(e)}
 if e:=os.WriteFile(name,[]byte("fixture"),0700);e!=nil{t.Fatal(e)}
 if got,portable:=findOllama(root);got!=name||!portable{t.Fatal(got,portable)}
}
