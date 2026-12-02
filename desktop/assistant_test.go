package main
import("testing";"strings";"os";"path/filepath")
func TestAssistantContext(t *testing.T){
 p:=defaultAssistant()
 if e:=p.apply(assistantChange{Kind:"memory",Action:"put",Name:"Langue",Content:"Français",Enabled:true});e!=nil{t.Fatal(e)}
 if e:=p.apply(assistantChange{Kind:"skills",Action:"put",Name:"Code",Content:"Ajouter des tests",Enabled:true});e!=nil{t.Fatal(e)}
 if x:=p.context();!strings.Contains(x,"Français")||!strings.Contains(x,"Ajouter des tests"){t.Fatal(x)}
 p.MemoryEnabled=false;if strings.Contains(p.context(),"Français"){t.Fatal("disabled memory included")}
 p.SkillsEnabled=false;if p.context()!=""{t.Fatal("disabled skills included")}
 if e:=p.apply(assistantChange{Kind:"plugins",Action:"put",Name:"maj",Content:"upper",Enabled:true});e!=nil{t.Fatal(e)}
 if !p.handles("/maj bonjour"){t.Fatal("plugin command missing")}
 if e:=p.apply(assistantChange{Kind:"plugins",Action:"put",Name:"shell",Content:"exec",Enabled:true});e==nil{t.Fatal("executable plugin accepted")}
 if e:=p.apply(assistantChange{Kind:"memory",Action:"clear"});e!=nil||len(p.Memory)!=0{t.Fatal(e)}
}
func TestLocalCalculator(t *testing.T){
 for in,want:=range map[string]string{"2+3*4":"14","(2+4)*2":"12","8%3":"2","1,5+2":"3.5"}{got,e:=calculator(in);if e!=nil||got!=want{t.Fatal(in,got,e)}}
 for _,bad:=range []string{"1/0","exec(1)","1<<4","1;2"}{if _,e:=calculator(bad);e==nil{t.Fatal(bad)}}
}
func TestAssistantPersistence(t *testing.T){
 s:=&Studio{root:t.TempDir()};if e:=os.MkdirAll(filepath.Join(s.root,"data"),0700);e!=nil{t.Fatal(e)}
 if a,e:=s.executeLocalCommand("/memoriser J'aime le thé");e!=nil||!strings.Contains(a,"thé"){t.Fatal(a,e)}
 p,e:=s.readAssistant();if e!=nil||!strings.Contains(p.context(),"thé"){t.Fatal(p,e)}
 p.MemoryEnabled=false;if e=s.writeAssistant(p);e!=nil{t.Fatal(e)}
 p,e=s.readAssistant();if e!=nil||p.context()!=""{t.Fatal(p,e)}
 if a,e:=s.executeLocalCommand("/calcul 2+3*4");e!=nil||a!="14"{t.Fatal(a,e)}
}
