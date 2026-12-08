package main

// Ollama has no portable checkpoint/resume API for a running inference.
// Continue a stopped text/code response with a fresh local request using
// the same prompt, context, model and partial answer. Never claim that the
// native KV cache or sampling state was resumed.
import (
 "context"
 "net/http"
)

const maxContinuationBytes=128<<10
const continuationInstruction="Continue la réponse précédente à partir du dernier caractère produit. Ne répète pas la partie déjà écrite et ajoute uniquement la suite, avec les espaces ou retours à la ligne nécessaires. Respecte la demande originale."

type chatContinuation struct{
 Request Request
 Prefix string
}
type continuationRequest struct{
 JobID string `json:"job_id"`
 Confirmed bool `json:"confirmed"`
}
type continuationReply struct{
 Job
 Prompt string `json:"prompt"`
 Thread string `json:"thread"`
}
func(s *Studio) rememberContinuation(job string,q Request,prefix string){
 if (q.Kind!="texte"&&q.Kind!="code")||len(prefix)==0||len(prefix)>maxContinuationBytes{return}
 s.mu.Lock();defer s.mu.Unlock()
 if s.job.ID!=job||!s.active(){return}
 s.continuation=&chatContinuation{Request:q,Prefix:prefix}
 s.job.Continuable=true
}
func(s *Studio) continuationAPI(w http.ResponseWriter,r *http.Request){
 if r.Method!="POST"{reject(w,405,"Méthode interdite");return}
 var q continuationRequest
 if e:=decode(w,r,&q);e!=nil||!validID.MatchString(q.JobID)||!q.Confirmed{reject(w,400,"Identifiant et confirmation requis");return}
 s.mu.Lock()
 defer s.mu.Unlock()
 if s.active()||s.job.ID!=q.JobID||s.job.State!="stopped"||s.continuation==nil||!s.job.Continuable{
  reject(w,409,"Aucune réponse interrompue disponible");return
 }
 if r.URL.Path=="/api/generate/discard"{
  s.continuation=nil;s.job=Job{}
  writeJSON(w,200,map[string]bool{"discarded":true});return
 }
 c:=*s.continuation
 j,e:=s.startLocked(c.Request.Kind,func(ctx context.Context,job string)error{
  if e:=s.chatWithPrefix(ctx,job,c.Request,c.Prefix);e!=nil{return e}
  return s.saveTurn(job,c.Request)
 })
 if e!=nil{reject(w,409,e.Error());return}
 // This response retains the prefix from the very first frame. startLocked
 // holds the mutex until the complete metadata has been set.
 s.job.Text=c.Prefix
 j=s.job
 writeJSON(w,202,continuationReply{Job:j,Prompt:c.Request.Prompt,Thread:c.Request.Thread})
}
