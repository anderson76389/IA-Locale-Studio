package main

// Linux has no official self-contained portable ComfyUI release. Install a
// verified upstream commit and GPU-specific wheels in a private virtualenv.
// Never run a shell, install system packages, custom nodes or model weights.
import (
 "context"
 "crypto/sha256"
 "encoding/hex"
 "encoding/json"
 "errors"
 "fmt"
 "io"
 "os"
 "os/exec"
 "path/filepath"
 "runtime"
 "strings"
 "time"
)

const linuxComfyVersion="v0.47.0"
const linuxComfyCommit="4ff9e8438fef74e5953a852e9ce22b738f0c837a"
const linuxComfyRepo="https://github.com/Comfy-Org/ComfyUI.git"
const comfyInstallingMarker=".claude-installing"

func linuxComfyIndex(gpu string)string{
 switch gpu{
 case "amd":return "https://download.pytorch.org/whl/rocm7.2"
 case "nvidia":return "https://download.pytorch.org/whl/cu130"
 case "intel":return "https://download.pytorch.org/whl/xpu"
 }
 return ""
}
func linuxComfyTools()(git,python string){
 if runtime.GOOS!="linux"||runtime.GOARCH!="amd64"{return "",""}
 for _,p:=range []string{"/usr/bin/git","/bin/git"}{if regularAbsolute(p){git=p;break}}
 for _,p:=range []string{"/usr/bin/python3.13","/usr/bin/python3.12","/usr/bin/python3.14","/usr/bin/python3"}{if regularAbsolute(p){python=p;break}}
 return
}
func linuxComfyPlan(gpu string)(comfyInstallPlan,error){
 index:=linuxComfyIndex(gpu)
 p:=comfyInstallPlan{Version:linuxComfyVersion,GPU:gpu,Platform:"linux",Commit:linuxComfyCommit,Index:index}
 if index==""{return p,errors.New("Choisissez AMD, NVIDIA ou Intel")}
 raw,e:=json.Marshal(p);if e!=nil{return p,e}
 hash:=sha256.Sum256(raw);p.Fingerprint=hex.EncodeToString(hash[:]);return p,nil
}
func(s *Studio) linuxComfyTarget()(string,error){
 if runtime.GOOS!="linux"||runtime.GOARCH!="amd64"||!defaultComfy(s.comfy){return "",errors.New("Installation Linux x64 locale indisponible")}
 git,py:=linuxComfyTools()
 if git==""||py==""{return "",errors.New("Git et Python 3.12–3.14 avec venv doivent être installés")}
 target:=filepath.Join(s.root,"engines","ComfyUI")
 if _,e:=os.Lstat(target);!os.IsNotExist(e){return "",errors.New("Dossier ComfyUI déjà présent (y compris une installation incomplète). Aucun écrasement")}
 return target,nil
}
func linuxComfyEnv(base []string)[]string{
 // Ignore user Git/Python/pip configuration and package index overrides.
 // Keep HOME, locale, system certificate stores and the standard OS env.
 out:=[]string{}
 for _,v:=range base{
  k,_,ok:=strings.Cut(v,"=");k=strings.ToUpper(k)
  if ok&&(strings.HasPrefix(k,"GIT_")||strings.HasPrefix(k,"PIP_")||strings.HasPrefix(k,"PYTHON")||strings.HasPrefix(k,"HF_")||strings.HasPrefix(k,"HUGGINGFACE_")||strings.HasPrefix(k,"TRANSFORMERS_")||k=="LD_PRELOAD"||k=="LD_LIBRARY_PATH"||k=="VIRTUAL_ENV"){continue}
  out=append(out,v)
 }
 return append(out,"GIT_CONFIG_NOSYSTEM=1","GIT_CONFIG_GLOBAL=/dev/null","GIT_TERMINAL_PROMPT=0","GIT_LFS_SKIP_SMUDGE=1","PIP_CONFIG_FILE=/dev/null","PIP_DISABLE_PIP_VERSION_CHECK=1","PYTHONNOUSERSITE=1","HF_HUB_OFFLINE=1","TRANSFORMERS_OFFLINE=1","HF_DATASETS_OFFLINE=1","PIP_REQUIRE_VIRTUALENV=1")
}
type comfyLinuxStep struct{
 name,exe string
 args []string
}
func linuxGitArgs(args ...string)[]string{
 return append([]string{"-c","core.hooksPath=/dev/null","-c","protocol.file.allow=never","-c","protocol.ext.allow=never","-c","credential.helper="},args...)
}
func linuxPipArgs(index string,packages ...string)[]string{
 return append([]string{"-I","-m","pip","--isolated","--disable-pip-version-check","--no-input","install","--no-cache-dir","--only-binary=:all:","--index-url",index},packages...)
}
func linuxComfySteps(git,python,venv,gpu string)[]comfyLinuxStep{
 return []comfyLinuxStep{
  {"Initialisation du dépôt local",git,linuxGitArgs("init","--quiet","--template=")},
  {"Récupération du code ComfyUI officiel",git,linuxGitArgs("fetch","--quiet","--depth=1","--no-tags","--no-recurse-submodules",linuxComfyRepo,linuxComfyCommit)},
  {"Sélection du commit vérifié",git,linuxGitArgs("checkout","--quiet","--detach",linuxComfyCommit)},
  {"Création de l'environnement Python isolé",python,[]string{"-I","-m","venv",".venv"}},
  {"Installation de PyTorch "+strings.ToUpper(gpu),venv,linuxPipArgs(linuxComfyIndex(gpu),"torch","torchvision","torchaudio")},
  {"Installation des dépendances ComfyUI",venv,linuxPipArgs("https://pypi.org/simple","-r","requirements.txt")},
  {"Vérification des dépendances",venv,[]string{"-I","-m","pip","--isolated","check"}},
 }
}
func runComfyLinuxCommand(ctx context.Context,dir,exe string,args []string,log io.Writer)error{
 if !regularAbsolute(exe){return errors.New("Exécutable système ou Python local indisponible")}
 cmd:=exec.CommandContext(ctx,exe,args...)
 cmd.Dir=dir;cmd.Env=linuxComfyEnv(os.Environ())
 cmd.Stdout=log;cmd.Stderr=log
 configureComfyInstallProcess(cmd)
 return cmd.Run()
}
func verifyComfyPython(ctx context.Context,python,dir string)error{
 // Check version and venv support before reserving a destination.
 check,cancel:=context.WithTimeout(ctx,10*time.Second);defer cancel()
 return runComfyLinuxCommand(check,dir,python,[]string{"-I","-c","import sys, venv, ensurepip; assert (3,12) <= sys.version_info[:2] <= (3,14), 'Python 3.12–3.14 requis'"},io.Discard)
}
func verifyComfyGit(ctx context.Context,git,dir string)error{
 log:=&comfyArchiveLog{}
 if e:=runComfyLinuxCommand(ctx,dir,git,linuxGitArgs("rev-parse","HEAD"),log);e!=nil{return e}
 if strings.TrimSpace(log.b.String())!=linuxComfyCommit{return errors.New("Le commit ComfyUI récupéré ne correspond pas au commit attendu")}
 return nil
}
func verifyNoComfyWeights(root string)error{
 return filepath.WalkDir(root,func(p string,d os.DirEntry,e error)error{
  if e!=nil{return e}
  if d.IsDir(){
   if p!=root&&d.Name()==".git"{return filepath.SkipDir}
   return nil
  }
  if d.Type()&os.ModeSymlink!=0{return errors.New("Lien inattendu dans le code ComfyUI")}
  rel,e:=filepath.Rel(root,p);if e!=nil{return e}
  slash:=strings.ToLower(filepath.ToSlash(rel))
  switch filepath.Ext(slash){
  case ".gguf",".safetensors",".ckpt",".pt",".pth",".onnx":return errors.New("Poids de modèle inattendu dans le code ComfyUI")
  }
  if strings.HasPrefix(slash,"models/"){
   if strings.HasPrefix(slash,"models/configs/")&&strings.HasSuffix(slash,".yaml"){return nil}
   st,e:=d.Info();if e!=nil{return e}
   if st.Size()!=0||!strings.HasPrefix(d.Name(),"put_"){return errors.New("Fichier modèle inattendu dans le code ComfyUI")}
  }
  return nil
 })
}
func linuxBackendProbe(gpu string)string{
 switch gpu{
 case "amd":return "import torch; assert torch.version.hip, 'PyTorch ROCm absent'; print('ROCm',torch.version.hip,'GPU utilisable:',torch.cuda.is_available())"
 case "nvidia":return "import torch; assert torch.version.cuda and not torch.version.hip, 'PyTorch CUDA absent'; print('CUDA',torch.version.cuda,'GPU utilisable:',torch.cuda.is_available())"
 case "intel":return "import torch; assert hasattr(torch,'xpu') and torch.version.xpu, 'PyTorch XPU absent'; print('XPU',torch.version.xpu,'GPU utilisable:',torch.xpu.is_available())"
 }
 return ""
}
func(s *Studio) installComfyLinux(parent context.Context,q comfyInstallRequest)error{
 target,e:=s.linuxComfyTarget();if e!=nil{return e}
 plan,e:=linuxComfyPlan(q.GPU);if e!=nil{return e}
 if q.Fingerprint!=plan.Fingerprint{return errors.New("Plan ComfyUI modifié ; vérifiez de nouveau avant installation")}
 if s.comfyReady(parent){return errors.New("ComfyUI déjà actif ; aucun moteur remplacé")}
 ctx,cancel:=context.WithTimeout(parent,90*time.Minute);defer cancel()
 git,python:=linuxComfyTools()
 if e=verifyComfyPython(ctx,python,s.root);e!=nil{return errors.New("Python 3.12–3.14 avec venv et ensurepip requis")}
 if e=os.MkdirAll(filepath.Dir(target),0700);e!=nil{return e}
 // Python virtualenvs are not relocatable. Reserve the final destination
 // with an exclusive mkdir; hide incomplete installs until all checks pass.
 if e=os.Mkdir(target,0700);e!=nil{return e}
 marker:=filepath.Join(target,comfyInstallingMarker)
 if e=os.WriteFile(marker,[]byte("Installation incomplète ; ne pas lancer.\n"),0600);e!=nil{return e}
 log,e:=os.CreateTemp(filepath.Join(s.root,"data","logs"),"comfy-install-*.log")
 if e!=nil{return e};defer log.Close()
 writer:=&comfyLog{file:log,left:2<<20}
 venv:=filepath.Join(target,".venv","bin","python")
 steps:=linuxComfySteps(git,python,venv,q.GPU)
 for i,step:=range steps{
  if e=ctx.Err();e!=nil{return e}
  s.change(func(j *Job){j.Text=fmt.Sprintf("Étape %d/%d : %s",i+1,len(steps)+1,step.name);j.Progress=fmt.Sprintf("%d/%d",i+1,len(steps)+1)})
  fmt.Fprintf(writer,"\n--- %s ---\n",step.name)
  if e=runComfyLinuxCommand(ctx,target,step.exe,step.args,writer);e!=nil{
   // Leave the reserved folder marked incomplete. Never delete files a
   // user might have added during the installation.
   return fmt.Errorf("%s : %w. Journal data/logs/%s ; dossier incomplet conservé dans engines/ComfyUI",step.name,e,filepath.Base(log.Name()))
  }
  if i==2{
   if e=verifyComfyGit(ctx,git,target);e!=nil{return e}
   if e=verifyNoComfyWeights(target);e!=nil{return e}
   if !regularAbsolute(filepath.Join(target,"main.py"))||!regularAbsolute(filepath.Join(target,"requirements.txt")){return errors.New("Source ComfyUI incomplète")}
  }
 }
 s.change(func(j *Job){j.Text="Vérification du backend PyTorch (sans modèle)";j.Progress=fmt.Sprintf("%d/%d",len(steps)+1,len(steps)+1)})
 if e=runComfyLinuxCommand(ctx,target,venv,[]string{"-I","-c",linuxBackendProbe(q.GPU)},writer);e!=nil{return fmt.Errorf("Backend PyTorch incompatible : %w. Voir data/logs/%s",e,filepath.Base(log.Name()))}
 if e=ctx.Err();e!=nil{return e}
 data,e:=json.MarshalIndent(plan,"","  ");if e!=nil{return e}
 if e=os.WriteFile(filepath.Join(target,"claude-engine-release.json"),data,0600);e!=nil{return e}
 if e=os.Remove(marker);e!=nil{return e}
 s.change(func(j *Job){j.Text="ComfyUI installé sans modèles. Backend PyTorch vérifié ; vérifiez le GPU au démarrage. Journal : "+filepath.Base(log.Name());j.Progress=""})
 return nil
}
