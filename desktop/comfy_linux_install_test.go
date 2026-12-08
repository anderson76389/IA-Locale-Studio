package main

import (
 "context"
 "encoding/json"
 "net/http"
 "os"
 "path/filepath"
 "runtime"
 "strings"
 "testing"
 "time"
)

func TestLinuxComfyPlans(t *testing.T){
 for gpu,index:=range map[string]string{
  "amd":"https://download.pytorch.org/whl/rocm7.2",
  "nvidia":"https://download.pytorch.org/whl/cu130",
  "intel":"https://download.pytorch.org/whl/xpu",
 }{
  p,e:=linuxComfyPlan(gpu)
  if e!=nil||p.Platform!="linux"||p.GPU!=gpu||p.Index!=index||p.Commit!=linuxComfyCommit||p.Total!=0||!digestPattern.MatchString(p.Fingerprint){t.Fatal(p,e)}
  again,e:=linuxComfyPlan(gpu);if e!=nil||again.Fingerprint!=p.Fingerprint{t.Fatal(again,e)}
  steps:=linuxComfySteps("/usr/bin/git","/usr/bin/python3","/private/ComfyUI/.venv/bin/python",gpu)
  if len(steps)!=7||steps[0].exe!="/usr/bin/git"||steps[4].exe!="/private/ComfyUI/.venv/bin/python"{t.Fatal(steps)}
  fetch:=strings.Join(steps[1].args," ")
  if !strings.Contains(fetch,linuxComfyRepo)||!strings.Contains(fetch,linuxComfyCommit)||!strings.Contains(fetch,"--no-recurse-submodules"){t.Fatal(fetch)}
  pip:=strings.Join(steps[4].args," ")
  if !strings.Contains(pip,index)||!strings.Contains(pip,"--only-binary=:all:")||!strings.Contains(pip,"torch torchvision torchaudio"){t.Fatal(pip)}
  if !strings.Contains(strings.Join(steps[5].args," "),"https://pypi.org/simple -r requirements.txt"){t.Fatal(steps[5])}
  if linuxBackendProbe(gpu)==""{t.Fatal(gpu)}
 }
 if _,e:=linuxComfyPlan("custom");e==nil{t.Fatal("arbitrary GPU accepted")}
 a,_:=linuxComfyPlan("amd");b,_:=linuxComfyPlan("nvidia")
 if a.Fingerprint==b.Fingerprint{t.Fatal("GPU absent from confirmation fingerprint")}
}
func TestLinuxComfyInstallEnv(t *testing.T){
 env:=strings.Join(linuxComfyEnv([]string{"PATH=/usr/bin","HOME=/home/user","GIT_CONFIG_COUNT=1","GIT_CONFIG_KEY_0=url.evil.insteadOf","GIT_CONFIG_VALUE_0=evil","PIP_INDEX_URL=evil","PIP_EXTRA_INDEX_URL=evil","PYTHONPATH=evil","LD_PRELOAD=evil","HF_TOKEN=evil","TRANSFORMERS_OFFLINE=0","VIRTUAL_ENV=evil"}),"\n")
 for _,want:=range []string{"PATH=/usr/bin","HOME=/home/user","GIT_CONFIG_GLOBAL=/dev/null","PIP_CONFIG_FILE=/dev/null","PIP_REQUIRE_VIRTUALENV=1","HF_HUB_OFFLINE=1","TRANSFORMERS_OFFLINE=1"}{
  if !strings.Contains(env,want){t.Fatal(want,env)}
 }
 if strings.Contains(env,"evil")||strings.Contains(env,"OFFLINE=0"){t.Fatal(env)}
}
func TestComfySourceNoModelWeights(t *testing.T){
 root:=t.TempDir()
 write:=func(name,value string){
  t.Helper()
  p:=filepath.Join(root,filepath.FromSlash(name))
  if e:=os.MkdirAll(filepath.Dir(p),0700);e!=nil{t.Fatal(e)}
  if e:=os.WriteFile(p,[]byte(value),0600);e!=nil{t.Fatal(e)}
 }
 write("main.py","fixture")
 write("models/checkpoints/put_checkpoints_here","")
 write("models/configs/v1.yaml","fixture config")
 if e:=verifyNoComfyWeights(root);e!=nil{t.Fatal(e)}
 for _,name:=range []string{"models/checkpoints/model.bin","models/vae/put_fake_here","example.safetensors","example.gguf","models/configs/model.pt"}{
  write(name,"unexpected weight")
  if e:=verifyNoComfyWeights(root);e==nil{t.Fatal("accepted",name)}
  if e:=os.Remove(filepath.Join(root,filepath.FromSlash(name)));e!=nil{t.Fatal(e)}
 }
}
func TestIncompleteComfyCannotLaunch(t *testing.T){
 root:=t.TempDir()
 dir:=filepath.Join(root,"engines","ComfyUI")
 python:=filepath.Join(dir,".venv","bin","python")
 if e:=os.MkdirAll(filepath.Dir(python),0700);e!=nil{t.Fatal(e)}
 for _,name:=range []string{python,filepath.Join(dir,"main.py"),filepath.Join(dir,comfyInstallingMarker)}{
  if e:=os.WriteFile(name,[]byte("fixture"),0700);e!=nil{t.Fatal(e)}
 }
 if got:=findComfyAt(root,"linux");len(got)!=0{t.Fatal("incomplete engine detected",got)}
 if e:=os.Remove(filepath.Join(dir,comfyInstallingMarker));e!=nil{t.Fatal(e)}
 if got:=findComfyAt(root,"linux");len(got)!=1||got[0].ID!="manual-venv"{t.Fatal(got)}
}
func TestLinuxComfyInstallAPISafePlan(t *testing.T){
 if runtime.GOOS!="linux"||runtime.GOARCH!="amd64"{t.Skip("Linux API plan")}
 git,py:=linuxComfyTools();if git==""||py==""{t.Skip("system prerequisites absent")}
 s,e:=newStudio(t.TempDir(),"http://127.0.0.1:11434","http://127.0.0.1:8188")
 if e!=nil{t.Fatal(e)}
 path:="/api/comfy/install/plan"
 if w:=req(t,s,"POST",path,map[string]any{"gpu":"amd"},false);w.Code!=403{t.Fatal(w.Code)}
 w:=req(t,s,"POST",path,map[string]any{"gpu":"amd"},true)
 var p comfyInstallPlan
 if w.Code!=http.StatusOK||json.Unmarshal(w.Body.Bytes(),&p)!=nil||p.Platform!="linux"||p.Commit!=linuxComfyCommit||p.Total!=0{t.Fatal(w.Code,w.Body.String())}
 if w=req(t,s,"POST",path,map[string]any{"gpu":"amd","fingerprint":p.Fingerprint},true);w.Code!=400{t.Fatal(w.Code)}
 if w=req(t,s,"POST","/api/comfy/install",map[string]any{"gpu":"amd","fingerprint":"bad"},true);w.Code!=400{t.Fatal(w.Code)}
 dest:=filepath.Join(s.root,"engines","ComfyUI")
 if e=os.MkdirAll(dest,0700);e!=nil{t.Fatal(e)}
 sentinel:=filepath.Join(dest,"user-file.txt")
 if e=os.WriteFile(sentinel,[]byte("preserve"),0600);e!=nil{t.Fatal(e)}
 if w=req(t,s,"POST","/api/comfy/install",map[string]any{"gpu":"amd","fingerprint":p.Fingerprint},true);w.Code!=409{t.Fatal(w.Code,w.Body.String())}
 if b,e:=os.ReadFile(sentinel);e!=nil||string(b)!="preserve"{t.Fatal(b,e)}
}
func TestLinuxComfyCommandCancel(t *testing.T){
 if runtime.GOOS!="linux"{t.Skip("Linux process group")}
 if !regularAbsolute("/bin/sleep"){t.Skip("sleep unavailable")}
 ctx,cancel:=context.WithTimeout(context.Background(),150*time.Millisecond);defer cancel()
 start:=time.Now()
 e:=runComfyLinuxCommand(ctx,t.TempDir(),"/bin/sleep",[]string{"30"},&comfyArchiveLog{})
 if e==nil||time.Since(start)>5*time.Second{t.Fatal("command cancellation failed",e)}
}
