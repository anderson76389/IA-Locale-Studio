package main

// Only official numbered releases are accepted. Local inference does not
// depend on this optional, user-initiated network operation.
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
    "os/exec"
    "path/filepath"
    "regexp"
    "runtime"
    "strconv"
    "strings"
    "time"
)

var appVersion = "0.2.0"
const updateRepo = "anderson76389/IA-Locale-Studio"
const updateMax = 200 << 20
var versionPattern = regexp.MustCompile("^v?([0-9]{1,6})\\.([0-9]{1,6})\\.([0-9]{1,6})$")
var digestPattern = regexp.MustCompile("^[a-fA-F0-9]{64}$")
type releaseAsset struct {
    Name string `json:"name"`
    Size int64 `json:"size"`
}
type releaseInfo struct {
    Tag string `json:"tag_name"`
    Draft bool `json:"draft"`
    Preview bool `json:"prerelease"`
    Assets []releaseAsset `json:"assets"`
}
type updateOffer struct {
    Current string `json:"current"`
    Latest string `json:"latest"`
    Available bool `json:"available"`
    Size int64 `json:"size"`
}
type stagedUpdate struct {
    Version, Dir, Candidate, Target, Digest string
}
type updatePlan struct {
    Version, Target, Candidate, Digest, Root, Ollama, Comfy string
    Port int
}

func parseVersion(s string) ([3]int, bool) {
    var v [3]int
    parts:=versionPattern.FindStringSubmatch(s)
    if parts==nil{return v,false}
    for i:=range v {n,e:=strconv.Atoi(parts[i+1]);if e!=nil{return v,false};v[i]=n}
    return v,true
}
func newer(a,b string) bool {
    x,ok:=parseVersion(a);y,ok2:=parseVersion(b)
    if !ok||!ok2{return false}
    for i:=range x {if x[i]!=y[i]{return x[i]>y[i]}}
    return false
}
func updateAssetName() string {
    if runtime.GOOS=="windows" && runtime.GOARCH=="amd64" {return "IA-Locale-Studio.exe"}
    if runtime.GOOS=="linux" && runtime.GOARCH=="amd64" {return "IA-Locale-Studio-Linux"}
    return ""
}
func allowedUpdateURL(u *url.URL) bool {
    if u.Scheme!="https"||u.User!=nil||u.Port()!=""||u.Fragment!=""{return false}
    switch u.Hostname(){
    case "api.github.com":return u.Path=="/repos/"+updateRepo+"/releases/latest"
    case "github.com":return strings.HasPrefix(u.Path,"/"+updateRepo+"/releases/download/")
    case "release-assets.githubusercontent.com","objects.githubusercontent.com":return true
    }
    return false
}
func updateClient() *http.Client {
    return &http.Client{Timeout:5*time.Minute,Transport:&http.Transport{DialContext:(&net.Dialer{Timeout:8*time.Second}).DialContext,TLSHandshakeTimeout:10*time.Second,ResponseHeaderTimeout:20*time.Second},
        CheckRedirect:func(req *http.Request, via []*http.Request)error{
            if len(via)>4||!allowedUpdateURL(req.URL){return errors.New("Redirection de mise à jour refusée")}
            return nil
        }}
}
func updateGet(ctx context.Context,c *http.Client,raw string)(*http.Response,error){
    u,e:=url.Parse(raw)
    if e!=nil||!allowedUpdateURL(u){return nil,errors.New("Adresse de mise à jour refusée")}
    req,e:=http.NewRequestWithContext(ctx,"GET",u.String(),nil);if e!=nil{return nil,e}
    req.Header.Set("Accept","application/octet-stream")
    if u.Host=="api.github.com"{req.Header.Set("Accept","application/vnd.github+json")}
    req.Header.Set("User-Agent","Claude-local-updater/"+appVersion)
    res,e:=c.Do(req);if e!=nil{return nil,fmt.Errorf("Mise à jour inaccessible : %w",e)}
    if res.StatusCode!=200{res.Body.Close();return nil,fmt.Errorf("GitHub : HTTP %d",res.StatusCode)}
    return res,nil
}
func readUpdate(ctx context.Context,c *http.Client,raw string,limit int64)([]byte,error){
    res,e:=updateGet(ctx,c,raw);if e!=nil{return nil,e};defer res.Body.Close()
    b,e:=io.ReadAll(io.LimitReader(res.Body,limit+1))
    if e!=nil{return nil,e};if int64(len(b))>limit{return nil,errors.New("Métadonnées trop volumineuses")}
    return b,nil
}
func selectRelease(r releaseInfo,current,name string)(updateOffer,error){
    o:=updateOffer{Current:current}
    if name==""||r.Draft||r.Preview||!strings.HasPrefix(r.Tag,"v"){return o,errors.New("Release officielle incompatible")}
    if _,ok:=parseVersion(r.Tag);!ok{return o,errors.New("Numéro de version invalide")}
    o.Latest=strings.TrimPrefix(r.Tag,"v")
    var files,checks int
    for _,a:=range r.Assets{
        if a.Name==name {files++;o.Size=a.Size}
        if a.Name=="SHA256SUMS.txt"&&a.Size>0&&a.Size<=16384{checks++}
    }
    if files!=1||checks!=1||o.Size<=0||o.Size>updateMax{return o,errors.New("Fichiers de release manquants ou invalides")}
    o.Available=newer(o.Latest,current)
    return o,nil
}
func checkUpdate(ctx context.Context,c *http.Client)(updateOffer,error){
    b,e:=readUpdate(ctx,c,"https://api.github.com/repos/"+updateRepo+"/releases/latest",1<<20)
    if e!=nil{return updateOffer{},e}
    var r releaseInfo
    if e=json.Unmarshal(b,&r);e!=nil{return updateOffer{},e}
    return selectRelease(r,appVersion,updateAssetName())
}
func releaseURL(version,name string)string{return "https://github.com/"+updateRepo+"/releases/download/v"+version+"/"+name}
func assetDigest(text,name string)(string,error){
    result:=""
    for _,line:=range strings.Split(text,"\n"){
        fields:=strings.Fields(line)
        if len(fields)!=2||strings.TrimPrefix(fields[1],"*")!=name{continue}
        if result!=""||!digestPattern.MatchString(fields[0]){return "",errors.New("Empreinte ambiguë ou invalide")}
        result=strings.ToLower(fields[0])
    }
    if result==""{return "",errors.New("Empreinte du fichier absente")}
    return result,nil
}
func hashFile(path string)(string,error){
    f,e:=os.Open(path);if e!=nil{return "",e};defer f.Close()
    h:=sha256.New();n,e:=io.Copy(h,io.LimitReader(f,updateMax+1))
    if e!=nil{return "",e};if n<=0||n>updateMax{return "",errors.New("Taille de fichier invalide")}
    return hex.EncodeToString(h.Sum(nil)),nil
}
func verifyFile(path,digest string)error{
    h,e:=hashFile(path);if e!=nil{return e}
    if !digestPattern.MatchString(digest)||h!=strings.ToLower(digest){return errors.New("SHA-256 incorrect : fichier refusé")}
    return nil
}
// Progress is measured from actual bytes received, never a timer.
type updateProgressReader struct {
    r io.Reader
    received,total int64
    last time.Time
    notify func(int)
}
func (p *updateProgressReader) Read(b []byte)(int,error){
    n,e:=p.r.Read(b)
    p.received+=int64(n)
    now:=time.Now()
    if p.notify!=nil&&p.total>0&&(p.last.IsZero()||now.Sub(p.last)>=250*time.Millisecond||e==io.EOF){
        percent:=p.received*100/p.total
        if percent>100{percent=100}
        p.notify(int(percent));p.last=now
    }
    return n,e
}

func downloadUpdate(ctx context.Context,c *http.Client,offer updateOffer,target string,progress func(int))(stagedUpdate,error){
    var stage stagedUpdate
    if !offer.Available||!newer(offer.Latest,appVersion){return stage,errors.New("Aucune version plus récente")}
    name:=updateAssetName()
    sums,e:=readUpdate(ctx,c,releaseURL(offer.Latest,"SHA256SUMS.txt"),16384);if e!=nil{return stage,e}
    digest,e:=assetDigest(string(sums),name);if e!=nil{return stage,e}
    dir,e:=os.MkdirTemp(filepath.Dir(target),".claude-update-");if e!=nil{return stage,fmt.Errorf("Dossier d'application non accessible : %w",e)}
    success:=false;defer func(){if !success{os.RemoveAll(dir)}}()
    candidate:=filepath.Join(dir,name)
    res,e:=updateGet(ctx,c,releaseURL(offer.Latest,name));if e!=nil{return stage,e}
    defer res.Body.Close()
    f,e:=os.OpenFile(candidate,os.O_CREATE|os.O_EXCL|os.O_WRONLY,0700);if e!=nil{return stage,e}
    h:=sha256.New()
    meter:=&updateProgressReader{r:io.LimitReader(res.Body,offer.Size+1),total:offer.Size,notify:progress}
    n,e:=io.Copy(io.MultiWriter(f,h),meter)
    if e==nil{e=f.Sync()};ce:=f.Close();if e==nil{e=ce}
    if e!=nil{return stage,e}
    if n!=offer.Size||hex.EncodeToString(h.Sum(nil))!=digest{return stage,errors.New("Téléchargement incomplet ou empreinte incorrecte")}
    success=true
    return stagedUpdate{Version:offer.Latest,Dir:dir,Candidate:candidate,Target:target,Digest:digest},nil
}

func executableTarget()(string,error){
    p,e:=os.Executable();if e!=nil{return "",e};return filepath.EvalSymlinks(p)
}
func (s *Studio) updateAPI(w http.ResponseWriter,r *http.Request){
    switch r.Method+" "+r.URL.Path{
    case "GET /api/update/version":
        writeJSON(w,200,map[string]string{"version":appVersion})
    case "GET /api/update/staged":
        s.mu.Lock();version:=s.staged.Version;s.mu.Unlock()
        writeJSON(w,200,map[string]string{"version":version})
    case "POST /api/update/check":
        ctx,cancel:=context.WithTimeout(r.Context(),25*time.Second);defer cancel()
        o,e:=checkUpdate(ctx,updateClient());if e!=nil{reject(w,502,e.Error());return}
        writeJSON(w,200,o)
    case "POST /api/update/download":
        var q struct{Version string `json:"version"`};if e:=decode(w,r,&q);e!=nil{reject(w,400,e.Error());return}
        j,e:=s.start("update",func(ctx context.Context,_ string)error{
            o,e:=checkUpdate(ctx,updateClient());if e!=nil{return e}
            if !o.Available||o.Latest!=q.Version{return errors.New("La release a changé ; vérifiez de nouveau")}
            target,e:=executableTarget();if e!=nil{return e}
            s.change(func(j *Job){j.Text="Téléchargement de Claude "+o.Latest+"…"})
            stage,e:=downloadUpdate(ctx,updateClient(),o,target,func(p int){
                s.change(func(j *Job){j.Progress=fmt.Sprintf("%d %%",p)})
            });if e!=nil{return e}
            s.mu.Lock();old:=s.staged;s.staged=stage;s.mu.Unlock()
            if old.Dir!=""{_ = os.RemoveAll(old.Dir)}
            s.change(func(j *Job){j.Text="Version "+o.Latest+" téléchargée et vérifiée. Redémarrage à confirmer.";j.Progress=""})
            return nil
        })
        if e!=nil{reject(w,409,e.Error());return};writeJSON(w,202,j)
    case "POST /api/update/apply":
        var q struct{Version string `json:"version"`};if e:=decode(w,r,&q);e!=nil{reject(w,400,e.Error());return}
        s.mu.Lock()
        stage:=s.staged
        if s.active()||stage.Version==""||stage.Version!=q.Version||s.shutdownForUpdate==nil{
            s.mu.Unlock();reject(w,409,"Mise à jour non prête ou opération en cours");return
        }
        s.job=Job{ID:id(),Kind:"update",State:"running",Text:"Redémarrage de Claude…",Started:time.Now()}
        s.mu.Unlock()
        plan:=updatePlan{Version:stage.Version,Target:stage.Target,Candidate:stage.Candidate,Digest:stage.Digest,Root:s.root,Port:s.updatePort,Ollama:s.ollama,Comfy:s.comfy}
        if e:=spawnUpdateHelper(stage,plan);e!=nil{
            s.change(func(j *Job){j.State="error";j.Error=e.Error()})
            reject(w,500,e.Error());return
        }
        writeJSON(w,200,map[string]string{"status":"restarting","version":stage.Version})
        if f,ok:=w.(http.Flusher);ok{f.Flush()}
        go s.shutdownForUpdate()
    default:reject(w,404,"Route de mise à jour inconnue")
    }
}
func spawnUpdateHelper(stage stagedUpdate,p updatePlan)error{
    if e:=verifyFile(stage.Candidate,stage.Digest);e!=nil{return e}
    helper:=filepath.Join(stage.Dir,"helper"+filepath.Ext(stage.Target))
    source,e:=os.Open(stage.Target);if e!=nil{return e};defer source.Close()
    out,e:=os.OpenFile(helper,os.O_CREATE|os.O_TRUNC|os.O_WRONLY,0700);if e!=nil{return e}
    _,e=io.Copy(out,source);ce:=out.Close();if e==nil{e=ce};if e!=nil{return e}
    raw,e:=json.Marshal(p);if e!=nil{return e}
    planPath:=filepath.Join(stage.Dir,"plan.json")
    if e=os.WriteFile(planPath,raw,0600);e!=nil{return e}
    logFile,e:=os.OpenFile(filepath.Join(stage.Dir,"update.log"),os.O_CREATE|os.O_WRONLY|os.O_APPEND,0600);if e!=nil{return e}
    defer logFile.Close()
    cmd:=exec.Command(helper,"--apply-update",planPath);cmd.Dir=stage.Dir;cmd.Stdout=logFile;cmd.Stderr=logFile
    if e=cmd.Start();e!=nil{return e}
    return cmd.Process.Release()
}
func updateArgs(p updatePlan)[]string{
    return []string{"-root",p.Root,"-port",strconv.Itoa(p.Port),"-ollama",p.Ollama,"-comfy",p.Comfy,"-no-browser"}
}
func runUpdateHelper(path string)error{
    raw,e:=os.ReadFile(path);if e!=nil{return e}
    var p updatePlan;if e=json.Unmarshal(raw,&p);e!=nil{return e}
    dir:=filepath.Dir(path)
    self,e:=os.Executable();if e!=nil{return e}
    if filepath.Dir(self)!=dir||!strings.HasPrefix(filepath.Base(dir),".claude-update-")||
        filepath.Dir(p.Target)!=filepath.Dir(dir)||filepath.Dir(p.Candidate)!=dir||
        filepath.Base(p.Candidate)!=updateAssetName()||!filepath.IsAbs(p.Root)||p.Port<1||p.Port>65535||
        !newer(p.Version,appVersion){return errors.New("Plan de mise à jour invalide")}
    if e=verifyFile(p.Candidate,p.Digest);e!=nil{return e}
    addr:=fmt.Sprintf("127.0.0.1:%d",p.Port)
    backup:=filepath.Join(dir,"previous"+filepath.Ext(p.Target))
    if _,e=os.Stat(backup);!os.IsNotExist(e){return errors.New("Sauvegarde déjà présente")}
    // Wait until the old server closes, then retry rename for Windows'
    // executable file lock. The data directory is never moved.
    deadline:=time.Now().Add(25*time.Second)
    for {
        conn,err:=net.DialTimeout("tcp",addr,300*time.Millisecond)
        if err==nil{conn.Close()}else if e=os.Rename(p.Target,backup);e==nil{break}
        if time.Now().After(deadline){return errors.New("Claude n'a pas terminé son arrêt ; aucun fichier remplacé")}
        time.Sleep(250*time.Millisecond)
    }
    restore:=func(cause error)error{
        if _,err:=os.Stat(p.Target);err==nil{if err=os.Remove(p.Target);err!=nil{return fmt.Errorf("%v ; sauvegarde conservée : %s",cause,backup)}}
        if err:=os.Rename(backup,p.Target);err!=nil{return fmt.Errorf("%v ; restauration manuelle : %s",cause,backup)}
        old:=exec.Command(p.Target,updateArgs(p)...);old.Dir=filepath.Dir(p.Target)
        if err:=old.Start();err==nil{
            _ = os.WriteFile(filepath.Join(dir,"child.pid"),[]byte(strconv.Itoa(old.Process.Pid)),0600)
            _ = old.Process.Release()
        }
        return cause
    }
    if e=os.Rename(p.Candidate,p.Target);e!=nil{return restore(e)}
    next:=exec.Command(p.Target,updateArgs(p)...);next.Dir=filepath.Dir(p.Target)
    if e=next.Start();e!=nil{return restore(e)}
    _ = os.WriteFile(filepath.Join(dir,"child.pid"),[]byte(strconv.Itoa(next.Process.Pid)),0600)
    done:=make(chan error,1);go func(){done<-next.Wait()}()
    healthy:=false
    client:=&http.Client{Timeout:time.Second}
    for i:=0;i<40&&!healthy;i++{
        select{case <-done:return restore(errors.New("La nouvelle version s'est arrêtée"));default:}
        base:="http://"+addr
        res,err:=client.Get(base+"/api/session")
        if err==nil{
            var session map[string]string
            err=json.NewDecoder(io.LimitReader(res.Body,4096)).Decode(&session);res.Body.Close()
            if err==nil&&session["token"]!=""{
                req,_:=http.NewRequest("GET",base+"/api/update/version",nil);req.Header.Set("X-Studio-Token",session["token"])
                r,err:=client.Do(req)
                if err==nil{
                    var v map[string]string
                    err=json.NewDecoder(io.LimitReader(r.Body,4096)).Decode(&v);r.Body.Close()
                    if err==nil&&r.StatusCode==200&&v["version"]!=""&&v["version"]!=p.Version{
                        _ = next.Process.Kill();<-done
                        return restore(errors.New("Numéro de version inattendu"))
                    }
                    healthy=err==nil&&r.StatusCode==200&&v["version"]==p.Version
                }
            }
        }
        if !healthy{time.Sleep(500*time.Millisecond)}
    }
    if !healthy{_ = next.Process.Kill();<-done;return restore(errors.New("Nouvelle version non joignable ; retour à la précédente"))}
    // The verified new process is running. Keep no second full application.
    _ = os.Remove(backup)
    _ = os.WriteFile(filepath.Join(dir,"complete"),[]byte(p.Version),0600)
    return nil
}
func cleanupCompletedUpdates(){
    target,e:=executableTarget();if e!=nil{return}
    matches,_:=filepath.Glob(filepath.Join(filepath.Dir(target),".claude-update-*"))
    for _,dir:=range matches{
        marker,e:=os.ReadFile(filepath.Join(dir,"complete"))
        if e!=nil{continue}
        if _,ok:=parseVersion(string(marker));!ok{continue}
        // Never recursively delete an arbitrary user-created directory.
        for _,name:=range []string{"helper"+filepath.Ext(target),"plan.json","update.log","child.pid","complete"}{_ = os.Remove(filepath.Join(dir,name))}
        _ = os.Remove(dir)
    }
}
