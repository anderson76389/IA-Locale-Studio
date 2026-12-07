package main

// Linux packages preserve Ollama's native bin/lib layout. zstd only
// decompresses to stdout; all filesystem writes and links are checked here.
import (
 "archive/tar"
 "context"
 "errors"
 "fmt"
 "io"
 "os"
 "os/exec"
 "path"
 "path/filepath"
 "runtime"
 "strings"
)

func linuxZstd()string{
 if runtime.GOOS!="linux"{return ""}
 for _,name:=range []string{"/usr/bin/zstd","/bin/zstd"}{
  if regularAbsolute(name){return name}
 }
 return ""
}
func ollamaLinuxName(name string,dir bool)(string,error){
 name=strings.TrimPrefix(name,"./")
 if dir&&(name==""||name=="."){return "",nil}
 if _,e:=safeEngineEntry(name,dir);e!=nil{return "",e}
 name=strings.TrimSuffix(name,"/")
 if name=="bin"||name=="lib"||name=="lib/ollama"{
  if dir{return name,nil}
  return "",errors.New("Dossier moteur attendu")
 }
 if name=="bin/ollama"&&!dir{return name,nil}
 if !strings.HasPrefix(name,"lib/ollama/"){return "",errors.New("Entrée hors du moteur Ollama")}
 for _,part:=range strings.Split(strings.ToLower(name),"/"){
  if part=="models"||part=="blobs"||part=="manifests"{return "",errors.New("Poids de modèle interdits dans l'installateur")}
 }
 switch strings.ToLower(path.Ext(name)){
 case ".safetensors",".gguf",".ggml",".ckpt":return "",errors.New("Poids de modèle interdits")
 }
 return name,nil
}
type ollamaArchiveLink struct{name,target string;hard bool}
func ollamaLink(h *tar.Header,name string)(ollamaArchiveLink,error){
 out:=ollamaArchiveLink{name:name,hard:h.Typeflag==tar.TypeLink}
 if !strings.HasPrefix(name,"lib/ollama/")||h.Linkname==""||strings.ContainsAny(h.Linkname,"\\:")||strings.HasPrefix(h.Linkname,"/"){
  return out,errors.New("Lien de bibliothèque non autorisé")
 }
 target:=h.Linkname
 if out.hard{
  target=strings.TrimPrefix(target,"./")
 }else{
  parts:=strings.Split(path.Dir(name),"/")
  for _,part:=range strings.Split(target,"/"){
   switch part{
   case "",".":continue
   case "..":
    if len(parts)<=2{return out,errors.New("Lien de bibliothèque sortant")}
    parts=parts[:len(parts)-1]
   default:parts=append(parts,part)
   }
  }
  target=strings.Join(parts,"/")
 }
 target=path.Clean(target)
 checked,e:=ollamaLinuxName(target,false)
 if e!=nil||!strings.HasPrefix(checked,"lib/ollama/")||checked==name{return out,errors.New("Lien de bibliothèque sortant ou invalide")}
 out.target=checked
 return out,nil
}
func completeOllamaLinks(ctx context.Context,root string,links []ollamaArchiveLink)error{
 realRoot,e:=filepath.EvalSymlinks(root);if e!=nil{return e}
 for pass:=0;len(links)>0;pass++{
  if pass>=32{return errors.New("Chaîne de liens de bibliothèque trop longue")}
  if e:=ctx.Err();e!=nil{return e}
  rest:=[]ollamaArchiveLink{}
  for _,l:=range links{
   if e:=ctx.Err();e!=nil{return e}
   dest:=filepath.Join(root,filepath.FromSlash(l.name))
   source:=filepath.Join(root,filepath.FromSlash(l.target))
   // All directory entries were created before links; only links to
   // regular files are permitted. Directory links cannot redirect writes.
   resolved,e:=filepath.EvalSymlinks(source)
   if os.IsNotExist(e){rest=append(rest,l);continue}
   if e!=nil||!inside(realRoot,resolved)||!regularAbsolute(resolved){return errors.New("Cible de bibliothèque non ordinaire")}
   if _,e=os.Lstat(dest);!os.IsNotExist(e){return errors.New("Lien dupliqué ou fichier déjà présent")}
   if e=os.MkdirAll(filepath.Dir(dest),0700);e!=nil{return e}
   if l.hard{
    if e=os.Link(resolved,dest);e!=nil{return e}
   }else{
    rel,e:=filepath.Rel(filepath.Dir(dest),source);if e!=nil{return e}
    if e=os.Symlink(rel,dest);e!=nil{return e}
   }
  }
  if len(rest)==len(links){return errors.New("Lien de bibliothèque manquant ou cyclique")}
  links=rest
 }
 return nil
}
func extractOllamaTar(ctx context.Context,r io.Reader,root string,budget *extractBudget)error{
 tr:=tar.NewReader(r)
 links:=[]ollamaArchiveLink{}
 seen:=map[string]bool{}
 for{
  if e:=ctx.Err();e!=nil{return e}
  h,e:=tr.Next();if e==io.EOF{break};if e!=nil{return e}
  budget.Entries++
  if budget.Entries>maxEngineEntries||h.Size<0||h.Size>maxEngineExtract-budget.Bytes{return errors.New("Limite d'extraction Ollama dépassée")}
  budget.Bytes+=h.Size
  dir:=h.Typeflag==tar.TypeDir
  name,e:=ollamaLinuxName(h.Name,dir);if e!=nil{return e}
  if name==""{continue}
  dest:=filepath.Join(root,filepath.FromSlash(name))
  relParent:=path.Dir(name)
  for relParent!="."{
   parent:=filepath.Join(root,filepath.FromSlash(relParent))
   if st,err:=os.Lstat(parent);err==nil{
    if !st.IsDir()||st.Mode()&os.ModeSymlink!=0{return errors.New("Dossier d'extraction Ollama non ordinaire")}
   }else if !os.IsNotExist(err){return err}
   relParent=path.Dir(relParent)
  }
  if dir{
   if st,err:=os.Lstat(dest);err==nil{
    if !st.IsDir()||st.Mode()&os.ModeSymlink!=0{return errors.New("Dossier Ollama non ordinaire")}
   }else if !os.IsNotExist(err){return err}
   if e=os.MkdirAll(dest,0700);e!=nil{return e}
   continue
  }
  if seen[name]{return errors.New("Entrée Ollama dupliquée")};seen[name]=true
  if _,e=os.Lstat(dest);!os.IsNotExist(e){return errors.New("Fichier Ollama déjà présent")}
  if h.Typeflag==tar.TypeSymlink||h.Typeflag==tar.TypeLink{
   l,e:=ollamaLink(h,name);if e!=nil{return e}
   links=append(links,l);continue
  }
  if h.Typeflag!=tar.TypeReg&&h.Typeflag!=tar.TypeRegA{return errors.New("Type de fichier Ollama interdit")}
  if e=os.MkdirAll(filepath.Dir(dest),0700);e!=nil{return e}
  mode:=os.FileMode(0600)
  if h.Mode&0111!=0||name=="bin/ollama"{mode=0700}
  out,e:=os.OpenFile(dest,os.O_CREATE|os.O_EXCL|os.O_WRONLY,mode);if e!=nil{return e}
  n,e:=io.Copy(out,engineContextReader{ctx,tr})
  ce:=out.Close();if e==nil{e=ce}
  if e!=nil{return e};if n!=h.Size{return errors.New("Fichier Ollama incomplet")}
 }
 return completeOllamaLinks(ctx,root,links)
}
func extractOllamaZstd(ctx context.Context,exe,archive,target string,budget *extractBudget)error{
 if !regularAbsolute(exe)||!regularAbsolute(archive)||!filepath.IsAbs(target){return errors.New("Décompresseur zstd ou archive indisponible")}
 cmd:=exec.CommandContext(ctx,exe,"-d","-c","-M512MB","--",archive)
 log:=&comfyArchiveLog{};cmd.Stderr=log
 stdout,e:=cmd.StdoutPipe();if e!=nil{return e}
 if e=cmd.Start();e!=nil{return e}
 e=extractOllamaTar(ctx,stdout,target,budget)
 if e==nil{
  var n int64
  n,e=io.Copy(io.Discard,io.LimitReader(engineContextReader{ctx,stdout},1<<20+1))
  if e==nil&&n>1<<20{e=errors.New("Fin d'archive Ollama invalide")}
 }
 if e!=nil{_ = cmd.Process.Kill()}
 wait:=cmd.Wait()
 if e!=nil{return e}
 if wait!=nil{return fmt.Errorf("Décompression zstd : %w (%s)",wait,strings.TrimSpace(log.b.String()))}
 return nil
}
