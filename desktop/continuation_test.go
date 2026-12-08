package main

import (
 "encoding/json"
 "io"
 "net/http"
 "os"
 "path/filepath"
 "strings"
 "sync/atomic"
 "testing"
 "time"
)
func waitPartialText(t *testing.T,s *Studio,want string){
 t.Helper()
 until:=time.Now().Add(5*time.Second)
 for time.Now().Before(until){
  j:=s.snapshot()
  if j.Text==want&&j.State=="running"{return}
  if j.State=="error"||j.State=="done"{t.Fatal(j)}
  time.Sleep(20*time.Millisecond)
 }
 t.Fatal("partial text absent",s.snapshot())
}
func TestContinueStoppedLocalResponse(t *testing.T){
 var calls atomic.Int32
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){
  switch r.URL.Path{
  case "/api/tags":
   io.WriteString(w,"{\"models\":[{\"name\":\"x:1\",\"size\":123,\"details\":{\"format\":\"gguf\"}}]}")
  case "/api/chat":
   var body struct{
    Model string
    Messages []Message
    Options map[string]int
   }
   if e:=json.NewDecoder(r.Body).Decode(&body);e!=nil{t.Error(e);w.WriteHeader(400);return}
   if body.Model!="x:1"||body.Options["num_ctx"]!=2048||body.Options["num_predict"]!=128{t.Error(body)}
   n:=calls.Add(1)
   if n==1{
    if len(body.Messages)!=3||body.Messages[2].Content!="Question originale"{t.Error(body.Messages)}
    io.WriteString(w,"{\"message\":{\"content\":\"Premiere partie\"},\"done\":false}\n")
    w.(http.Flusher).Flush()
    select{case <-r.Context().Done():case <-time.After(10*time.Second):}
    return
   }
   if n!=2||len(body.Messages)!=5||body.Messages[0].Content!="Contexte"||body.Messages[2].Content!="Question originale"||body.Messages[3].Role!="assistant"||body.Messages[3].Content!="Premiere partie"||body.Messages[4].Content!=continuationInstruction{t.Error(body.Messages)}
   io.WriteString(w,"{\"message\":{\"content\":\" et suite.\"},\"done\":true}\n")
  default:t.Error(r.URL.Path);w.WriteHeader(404)
  }
 })
 q:=Request{Kind:"texte",Model:"x:1",Prompt:"Question originale",Context:2048,Tokens:128,History:[]Message{{Role:"user",Content:"Contexte"},{Role:"assistant",Content:"OK"}}}
 launch(t,s,q);waitPartialText(t,s,"Premiere partie")
 old:=s.snapshot().ID
 if w:=req(t,s,"POST","/api/generate/continue",continuationRequest{JobID:old,Confirmed:true},true);w.Code!=409{t.Fatal(w.Code)}
 if w:=req(t,s,"POST","/api/stop",map[string]any{},true);w.Code!=200{t.Fatal(w.Code)}
 stopped:=await(t,s)
 if stopped.State!="stopped"||!stopped.Continuable||stopped.Text!="Premiere partie"{t.Fatal(stopped)}
 p:="/api/generate/continue"
 rq:=continuationRequest{JobID:old,Confirmed:true}
 if w:=req(t,s,"POST",p,rq,false);w.Code!=403{t.Fatal(w.Code)}
 if w:=req(t,s,"POST",p,continuationRequest{JobID:old},true);w.Code!=400{t.Fatal(w.Code)}
 if w:=req(t,s,"POST",p,continuationRequest{JobID:strings.Repeat("a",32),Confirmed:true},true);w.Code!=409{t.Fatal(w.Code)}
 w:=req(t,s,"POST",p,rq,true)
 var j continuationReply
 if w.Code!=202||json.Unmarshal(w.Body.Bytes(),&j)!=nil||j.ID==old||j.Prompt!=q.Prompt||j.Text!="Premiere partie"{t.Fatal(w.Code,w.Body.String())}
 result:=await(t,s)
 if result.State!="done"||result.Text!="Premiere partie et suite."||result.Continuable{t.Fatal(result)}
 if calls.Load()!=2{t.Fatal(calls.Load())}
 b,e:=os.ReadFile(filepath.Join(s.outputDir(result.ID),"reponse.txt"))
 if e!=nil||string(b)!=result.Text{t.Fatal(string(b),e)}
 raw,e:=os.ReadFile(filepath.Join(s.outputDir(result.ID),"conversation.json"));if e!=nil{t.Fatal(e)}
 var chat struct{Messages []Message}
 if e=json.Unmarshal(raw,&chat);e!=nil||len(chat.Messages)!=4||chat.Messages[2].Content!=q.Prompt||chat.Messages[3].Content!=result.Text{t.Fatal(string(raw),e)}
 if strings.Contains(string(raw),continuationInstruction){t.Fatal("technical prompt persisted")}
 rows,e:=s.turns();if e!=nil||len(rows)!=1||rows[0].Prompt!=q.Prompt{t.Fatal(rows,e)}
 if w:=req(t,s,"POST",p,rq,true);w.Code!=409{t.Fatal("stale continuation",w.Code)}
}
func TestDiscardStoppedLocalResponse(t *testing.T){
 s:=studioWith(t,func(w http.ResponseWriter,r *http.Request){
  if r.URL.Path=="/api/tags"{io.WriteString(w,"{\"models\":[{\"name\":\"x:1\",\"size\":123,\"details\":{\"format\":\"gguf\"}}]}");return}
  io.WriteString(w,"{\"message\":{\"content\":\"partial\"},\"done\":false}\n")
  w.(http.Flusher).Flush()
  select{case <-r.Context().Done():case <-time.After(10*time.Second):}
 })
 launch(t,s,Request{Kind:"code",Model:"x:1",Prompt:"test",Context:2048,Tokens:128})
 waitPartialText(t,s,"partial")
 if w:=req(t,s,"POST","/api/stop",map[string]any{},true);w.Code!=200{t.Fatal(w.Code)}
 j:=await(t,s);if !j.Continuable{t.Fatal(j)}
 q:=continuationRequest{JobID:j.ID,Confirmed:true}
 if w:=req(t,s,"POST","/api/generate/discard",q,false);w.Code!=403{t.Fatal(w.Code)}
 if w:=req(t,s,"POST","/api/generate/discard",q,true);w.Code!=200{t.Fatal(w.Code)}
 if got:=s.snapshot();got.ID!=""||got.Continuable{t.Fatal(got)}
 if w:=req(t,s,"POST","/api/generate/continue",q,true);w.Code!=409{t.Fatal(w.Code)}
 rows,e:=s.turns();if e!=nil||len(rows)!=0{t.Fatal(rows,e)}
}
