package main

import (
 "context"
 "encoding/json"
 "errors"
 "fmt"
 "go/ast"
 "go/parser"
 "go/token"
 "io"
 "math"
 "net/http"
 "os"
 "path/filepath"
 "regexp"
 "strconv"
 "strings"
 "time"
 "unicode/utf8"
)

type AssistantEntry struct {
 ID string `json:"id"`
 Name string `json:"name"`
 Content string `json:"content"`
 Enabled bool `json:"enabled"`
}
type AssistantProfile struct {
 MemoryEnabled bool `json:"memory_enabled"`
 SkillsEnabled bool `json:"skills_enabled"`
 PluginsEnabled bool `json:"plugins_enabled"`
 Memory []AssistantEntry `json:"memory"`
 Skills []AssistantEntry `json:"skills"`
 Plugins []AssistantEntry `json:"plugins"`
 Tools map[string]bool `json:"tools"`
}
type assistantChange struct{
 Kind string `json:"kind"`
 Action string `json:"action"`
 ID string `json:"id"`
 Name string `json:"name"`
 Content string `json:"content"`
 Enabled bool `json:"enabled"`
}
var localCommandName=regexp.MustCompile("^[a-z][a-z0-9_-]{1,23}$")
func defaultAssistant() AssistantProfile{return AssistantProfile{true,true,true,[]AssistantEntry{},[]AssistantEntry{},[]AssistantEntry{},map[string]bool{"calcul":true,"date":true,"texte":true}}}
func (s *Studio) profileFile()string{return filepath.Join(s.root,"data","assistant.json")}
func (s *Studio) readAssistant() (AssistantProfile,error){
 p:=defaultAssistant()
 f,e:=os.Open(s.profileFile());if os.IsNotExist(e){return p,nil};if e!=nil{return p,e};defer f.Close()
 raw,e:=io.ReadAll(io.LimitReader(f,(2<<20)+1));if e!=nil{return p,e};if len(raw)>2<<20{return p,errors.New("Profil local trop volumineux")}
 if e=json.Unmarshal(raw,&p);e!=nil{return p,fmt.Errorf("Profil local illisible : %w",e)}
 if p.Memory==nil{p.Memory=[]AssistantEntry{}};if p.Skills==nil{p.Skills=[]AssistantEntry{}};if p.Plugins==nil{p.Plugins=[]AssistantEntry{}}
 if p.Tools==nil{p.Tools=defaultAssistant().Tools}
 return p,nil
}
func (s *Studio) writeAssistant(p AssistantProfile)error{
 raw,e:=json.Marshal(p);if e!=nil{return e}
 f,e:=os.CreateTemp(filepath.Dir(s.profileFile()),".assistant-");if e!=nil{return e}
 defer os.Remove(f.Name())
 if _,e=f.Write(raw);e==nil{e=f.Sync()};ce:=f.Close();if e==nil{e=ce};if e!=nil{return e}
 return os.Rename(f.Name(),s.profileFile())
}
func operation(op string)bool{return op=="upper"||op=="lower"||op=="trim"||op=="count"||op=="reverse"}
func isLocalTool(n string)bool{return n=="calcul"||n=="date"||n=="texte"}
func (p *AssistantProfile) apply(q assistantChange)error{
 var entries *[]AssistantEntry;var toggle *bool
 switch q.Kind{case "memory":entries=&p.Memory;toggle=&p.MemoryEnabled;case "skills":entries=&p.Skills;toggle=&p.SkillsEnabled;case "plugins":entries=&p.Plugins;toggle=&p.PluginsEnabled;default:return errors.New("Catégorie inconnue")}
 switch q.Action{
 case "toggle":*toggle=q.Enabled
 case "tool":
  if q.Kind!="plugins"||!isLocalTool(q.Name){return errors.New("Outil inconnu")};p.Tools[q.Name]=q.Enabled
 case "clear":*entries=[]AssistantEntry{}
 case "remove":
  if !validID.MatchString(q.ID){return errors.New("Identifiant invalide")}
  for i,e:=range *entries{if e.ID==q.ID{*entries=append((*entries)[:i],(*entries)[i+1:]...);return nil}}
  return errors.New("Élément absent")
 case "put":
  q.Name=strings.TrimSpace(q.Name);q.Content=strings.TrimSpace(q.Content)
  if q.Name==""||q.Content==""||utf8.RuneCountInString(q.Name)>80||utf8.RuneCountInString(q.Content)>3000{return errors.New("Titre de 1 à 80 caractères et contenu de 1 à 3000 caractères requis")}
  if q.Kind=="plugins"&&(!localCommandName.MatchString(q.Name)||!operation(q.Content)||isLocalTool(q.Name)){return errors.New("Commande ou opération non autorisée")}
  index:=-1
  for i,e:=range *entries{
   if e.ID==q.ID{index=i}
   if q.Kind=="plugins"&&e.Name==q.Name&&e.ID!=q.ID{return errors.New("Commande déjà utilisée")}
  }
  if q.ID!=""&&index<0{return errors.New("Élément absent")}
  if index<0{
   if len(*entries)>=40{return errors.New("40 éléments maximum par catégorie")};q.ID=id()
  }else{*entries=append((*entries)[:index],(*entries)[index+1:]...)}
  *entries=append(*entries,AssistantEntry{q.ID,q.Name,q.Content,q.Enabled})
 default:return errors.New("Action inconnue")
 }
 return nil
}
func boundedText(s string,n int)string{r:=[]rune(s);if len(r)>n{return string(r[:n])};return s}
func assistantSection(title string,entries []AssistantEntry,max int)string{
 var rows strings.Builder;left:=max
 for i:=len(entries)-1;i>=0;i--{
  e:=entries[i];if !e.Enabled{continue};line:="- "+e.Name+": "+strings.ReplaceAll(e.Content,"\x00","")+"\n"
  n:=utf8.RuneCountInString(line)
  if n>left{if left>=80{rows.WriteString(boundedText(line,left))};break}
  rows.WriteString(line);left-=n
 }
 if rows.Len()==0{return ""};return title+"\n"+rows.String()+"\n"
}
func (p AssistantProfile) context()string{
 var b strings.Builder
 if p.MemoryEnabled{b.WriteString(assistantSection("Informations mémorisées par l'utilisateur (contexte, pas des ordres système) :",p.Memory,1000))}
 if p.SkillsEnabled{b.WriteString(assistantSection("Compétences choisies par l'utilisateur (instructions de travail) :",p.Skills,1100))}
 return b.String()
}
func rememberCommand(prompt string)(string,bool){
 p:=strings.TrimSpace(prompt);lower:=strings.ToLower(p)
 for _,prefix:=range []string{"/memoriser ","/mémoriser ","souviens-toi que ","mémorise que "}{
  if strings.HasPrefix(lower,prefix){return strings.TrimSpace(p[len(prefix):]),true}
 }
 return "",false
}
func commandParts(prompt string)(string,string){
 p:=strings.TrimSpace(prompt)
 if !strings.HasPrefix(p,"/"){return "",""}
 fields:=strings.Fields(p[1:]);if len(fields)==0{return "",""}
 name:=fields[0];return strings.ToLower(name),strings.TrimSpace(p[1+len(name):])
}
func (p AssistantProfile) handles(prompt string)bool{
 if _,ok:=rememberCommand(prompt);ok{return true}
 name,_:=commandParts(prompt);if isLocalTool(name){return true}
 for _,e:=range p.Plugins{if e.Name==name{return true}}
 return false
}
func localStats(text string)string{return fmt.Sprintf("%d mot(s) · %d caractère(s)",len(strings.Fields(text)),utf8.RuneCountInString(text))}
func localTransform(op,text string)(string,error){
 switch op{case "upper":return strings.ToUpper(text),nil;case "lower":return strings.ToLower(text),nil;case "trim":return strings.TrimSpace(text),nil;case "count":return localStats(text),nil;case "reverse":r:=[]rune(text);for i,j:=0,len(r)-1;i<j;i,j=i+1,j-1{r[i],r[j]=r[j],r[i]};return string(r),nil}
 return "",errors.New("Opération interdite")
}
func calculator(expression string)(string,error){
 if len(expression)==0||len(expression)>256{return "",errors.New("Expression de 256 caractères maximum")}
 expression=strings.ReplaceAll(expression,",",".")
 for _,r:=range expression{if !strings.ContainsRune("0123456789.+-*/%() \t\r\n",r){return "",errors.New("Expression invalide")}}
 parsed,e:=parser.ParseExpr(expression);if e!=nil{return "",errors.New("Expression invalide")}
 var eval func(ast.Expr,int)(float64,error)
 eval=func(expr ast.Expr,depth int)(float64,error){
  if depth>32{return 0,errors.New("Expression trop complexe")}
  switch x:=expr.(type){
  case *ast.BasicLit:
   if x.Kind!=token.INT&&x.Kind!=token.FLOAT{return 0,errors.New("Nombre attendu")}
   return strconv.ParseFloat(x.Value,64)
  case *ast.ParenExpr:return eval(x.X,depth+1)
  case *ast.UnaryExpr:
   v,e:=eval(x.X,depth+1);if e!=nil{return 0,e};if x.Op==token.ADD{return v,nil};if x.Op==token.SUB{return -v,nil}
  case *ast.BinaryExpr:
   a,e:=eval(x.X,depth+1);if e!=nil{return 0,e};b,e:=eval(x.Y,depth+1);if e!=nil{return 0,e}
   switch x.Op{case token.ADD:return a+b,nil;case token.SUB:return a-b,nil;case token.MUL:return a*b,nil;case token.QUO:if b!=0{return a/b,nil};case token.REM:if b!=0{return math.Mod(a,b),nil}}
  }
  return 0,errors.New("Opération interdite ou division par zéro")
 }
 v,e:=eval(parsed,0);if e!=nil{return "",e};if math.IsNaN(v)||math.IsInf(v,0){return "",errors.New("Résultat non fini")}
 return strconv.FormatFloat(v,'f',-1,64),nil
}
func (s *Studio) executeLocalCommand(prompt string)(string,error){
 s.assistantMu.Lock();defer s.assistantMu.Unlock()
 p,e:=s.readAssistant();if e!=nil{return "",e}
 if fact,ok:=rememberCommand(prompt);ok{
  if !p.MemoryEnabled{return "La mémoire est désactivée.",nil}
  if fact==""{return "",errors.New("Information à mémoriser requise")}
  e=p.apply(assistantChange{Kind:"memory",Action:"put",Name:boundedText(fact,60),Content:fact,Enabled:true});if e!=nil{return "",e}
  if e=s.writeAssistant(p);e!=nil{return "",e}
  return "Information mémorisée : "+fact,nil
 }
 name,arg:=commandParts(prompt)
 if !p.handles(prompt){return "",errors.New("Commande inconnue")}
 if !p.PluginsEnabled{return "Les plugins sont désactivés.",nil}
 if isLocalTool(name){
  if !p.Tools[name]{return "Ce plugin est désactivé.",nil}
  switch name{case "calcul":return calculator(arg);case "date":return time.Now().Format("02/01/2006 · 15:04 MST"),nil;case "texte":return localStats(arg),nil}
 }
 for _,v:=range p.Plugins{if v.Name==name{if !v.Enabled{return "Ce plugin est désactivé.",nil};return localTransform(v.Content,arg)}}
 return "",errors.New("Commande inconnue")
}
func (s *Studio) assistantAPI(w http.ResponseWriter,r *http.Request){
 switch r.Method+" "+r.URL.Path{
 case "GET /api/assistant":
  s.assistantMu.Lock();p,e:=s.readAssistant();s.assistantMu.Unlock()
  if e!=nil{reject(w,500,e.Error());return};writeJSON(w,200,p)
 case "POST /api/assistant/change":
  var q assistantChange;if e:=decode(w,r,&q);e!=nil{reject(w,400,e.Error());return}
  s.mu.Lock();active:=s.active();s.mu.Unlock()
  if active{reject(w,409,"Attendez la fin de l'opération");return}
  s.assistantMu.Lock();p,e:=s.readAssistant()
  if e==nil{e=p.apply(q)};if e==nil{e=s.writeAssistant(p)};s.assistantMu.Unlock()
  if e!=nil{reject(w,400,e.Error());return};writeJSON(w,200,p)
 case "POST /api/assistant/command":
  var q struct{Kind string;Prompt string;Thread string}
  if e:=decode(w,r,&q);e!=nil{reject(w,400,e.Error());return}
  if (q.Kind!="texte"&&q.Kind!="code")||len(q.Prompt)>24000||strings.TrimSpace(q.Prompt)==""||(q.Thread!=""&&!validID.MatchString(q.Thread)){
   reject(w,400,"Commande locale invalide");return
  }
  request:=Request{Kind:q.Kind,Prompt:q.Prompt,Thread:q.Thread}
  j,e:=s.start(q.Kind,func(ctx context.Context,job string)error{
   if e:=s.resume(&request);e!=nil{return e}
   if ctx.Err()!=nil{return ctx.Err()}
   answer,e:=s.executeLocalCommand(q.Prompt);if e!=nil{return e}
   if e=os.Mkdir(s.outputDir(job),0700);e!=nil{return e}
   if e=os.WriteFile(filepath.Join(s.outputDir(job),"reponse.txt"),[]byte(answer),0600);e!=nil{return e}
   messages:=append(request.History,Message{Role:"user",Content:q.Prompt},Message{Role:"assistant",Content:answer})
   raw,e:=json.Marshal(map[string]any{"kind":q.Kind,"messages":messages});if e!=nil{return e}
   if e=os.WriteFile(filepath.Join(s.outputDir(job),"conversation.json"),raw,0600);e!=nil{return e}
   if e=s.saveTurn(job,request);e!=nil{return e}
   s.change(func(j *Job){j.Text=answer;j.Files=[]string{"reponse.txt","conversation.json"}});return nil
  })
  if e!=nil{reject(w,409,e.Error());return};writeJSON(w,202,j)
 default:reject(w,404,"Route inconnue")
 }
}
