package main

// Explicit, local memory management. Never delete weights, install models,
// kill a server or interrupt another client's workflow.
import (
 "bytes"
 "context"
 "encoding/json"
 "errors"
 "fmt"
 "io"
 "net/http"
 "strings"
 "time"
)
type residentModel struct{
 Name string `json:"name"`
 Bytes int64 `json:"bytes"`
 VRAM *int64 `json:"vram_bytes,omitempty"`
}
type resourceStatus struct{
 Loaded []residentModel `json:"loaded"`
 OllamaError string `json:"ollama_error,omitempty"`
 ComfyIdle bool `json:"comfy_idle"`
 ComfyError string `json:"comfy_error,omitempty"`
}
type releaseResourcesRequest struct{
 Engine string `json:"engine"`
 Model string `json:"model,omitempty"`
 Confirmed bool `json:"confirmed"`
}
func(s *Studio) residentModels(ctx context.Context)([]residentModel,error){
 var running modelList
 if e:=api(ctx,s.c,s.ollama,"/api/ps",nil,&running);e!=nil{return nil,e}
 if running.Models==nil{return nil,errors.New("Inventaire des modèles chargés non reconnu")}
 // Cross-check the running names against local, non-cloud GGUF models.
 // This avoids sending an unload request to a remote model alias.
 local,e:=s.localModels(ctx);if e!=nil{return nil,e}
 known:=map[string]bool{}
 for _,m:=range local{known[modelName(m)]=true}
 seen:=map[string]bool{}
 result:=[]residentModel{}
 for _,m:=range running.Models{
  name:=modelName(m)
  if !known[name]||seen[name]||m.Size<=0||m.RemoteHost!=""||m.RemoteModel!=""{continue}
  seen[name]=true
  v:=m.SizeVRAM
  if v!=nil&&(*v<0||*v>m.Size){v=nil}
  result=append(result,residentModel{Name:name,Bytes:m.Size,VRAM:v})
  if len(result)>256{return nil,errors.New("Inventaire de modèles chargés trop volumineux")}
 }
 return result,nil
}
func(s *Studio) comfyIdle(ctx context.Context)(bool,error){
 var queue struct{
  Running []json.RawMessage `json:"queue_running"`
  Pending []json.RawMessage `json:"queue_pending"`
 }
 if e:=api(ctx,s.c,s.comfy,"/queue",nil,&queue);e!=nil{return false,e}
 if queue.Running==nil||queue.Pending==nil{return false,errors.New("File ComfyUI non reconnue")}
 return len(queue.Running)==0&&len(queue.Pending)==0,nil
}
func(s *Studio) resourceStatus(ctx context.Context)resourceStatus{
 ctx,cancel:=context.WithTimeout(ctx,8*time.Second);defer cancel()
 out:=resourceStatus{Loaded:[]residentModel{}}
 // This inventory is requested by the user, not continuously polled.
 if m,e:=s.residentModels(ctx);e!=nil{out.OllamaError=e.Error()}else{out.Loaded=m}
 if idle,e:=s.comfyIdle(ctx);e!=nil{out.ComfyError=e.Error()}else{out.ComfyIdle=idle}
 return out
}
func containsResident(m []residentModel,name string)bool{
 for _,v:=range m{if v.Name==name{return true}}
 return false
}
func(s *Studio) releaseOllamaMemory(ctx context.Context,name string)error{
 m,e:=s.residentModels(ctx);if e!=nil{return fmt.Errorf("Ollama : %w",e)}
 if !containsResident(m,name){return errors.New("Ce modèle local n'est plus chargé")}
 var reply generation
 if e=api(ctx,s.c,s.ollama,"/api/generate",map[string]any{"model":name,"prompt":"","stream":false,"keep_alive":0},&reply);e!=nil{return e}
 if !reply.Done||reply.Error!=""||reply.DoneReason!="unload"{return errors.New("Ollama n'a pas confirmé la demande de déchargement")}
 // The request expires the runner; its actual release can be deferred.
 for i:=0;i<5;i++{
  m,e=s.residentModels(ctx)
  if e!=nil{
   s.change(func(j *Job){j.Text="Déchargement accepté par Ollama ; impossible de vérifier la mémoire libérée."})
   return nil
  }
  if !containsResident(m,name){
   s.change(func(j *Job){j.Text="Modèle absent de la liste des modèles chargés. Fichiers conservés."})
   return nil
  }
  select{case <-ctx.Done():return ctx.Err();case <-time.After(750*time.Millisecond):}
 }
 s.change(func(j *Job){j.Text="Déchargement demandé ; modèle encore signalé comme chargé. Attendez la fin des usages externes puis actualisez."})
 return nil
}
func(s *Studio) releaseComfyMemory(ctx context.Context)error{
 idle,e:=s.comfyIdle(ctx)
 if e!=nil{return fmt.Errorf("ComfyUI : %w",e)}
 if !idle{return errors.New("ComfyUI a des tâches actives ou en attente ; aucun déchargement demandé")}
 // /free returns an empty 200 response in upstream ComfyUI. It sets
 // engine flags; it does not certify that a given number of bytes is free.
 req,e:=http.NewRequestWithContext(ctx,"POST",s.comfy+"/free",bytes.NewBufferString(`{"unload_models":true,"free_memory":true}`))
 if e!=nil{return e}
 req.Header.Set("Content-Type","application/json")
 res,e:=s.c.Do(req);if e!=nil{return e};defer res.Body.Close()
 if res.StatusCode!=http.StatusOK{return fmt.Errorf("ComfyUI /free : HTTP %d",res.StatusCode)}
 if n,e:=io.Copy(io.Discard,io.LimitReader(res.Body,4097));e!=nil||n>4096{return errors.New("Réponse de libération ComfyUI invalide")}
 s.change(func(j *Job){j.Text="ComfyUI a accepté la libération des modèles et caches. Le moteur reste actif ; actualisez les mesures pour constater l'effet."})
 return nil
}
func(s *Studio) resourcesAPI(w http.ResponseWriter,r *http.Request){
 switch r.Method+" "+r.URL.Path{
 case "GET /api/resources":
  writeJSON(w,200,s.resourceStatus(r.Context()))
 case "POST /api/resources/release":
  var q releaseResourcesRequest
  if e:=decode(w,r,&q);e!=nil||!q.Confirmed{reject(w,400,"Confirmation explicite requise");return}
  switch q.Engine{
  case "ollama":
   if !modelID.MatchString(q.Model)||strings.Contains(strings.ToLower(q.Model),":cloud")||strings.HasSuffix(strings.ToLower(q.Model),"-cloud"){reject(w,400,"Modèle local invalide");return}
  case "comfy":
   if q.Model!=""{reject(w,400,"Aucun modèle individuel attendu pour ComfyUI");return}
  default:reject(w,400,"Moteur inconnu");return
  }
  j,e:=s.start("resources",func(ctx context.Context,_ string)error{
   ctx,cancel:=context.WithTimeout(ctx,25*time.Second);defer cancel()
   if q.Engine=="ollama"{return s.releaseOllamaMemory(ctx,q.Model)}
   return s.releaseComfyMemory(ctx)
  })
  if e!=nil{reject(w,409,e.Error());return};writeJSON(w,202,j)
 default:reject(w,404,"Route inconnue")
 }
}
