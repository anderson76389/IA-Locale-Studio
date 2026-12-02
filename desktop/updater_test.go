package main
import("testing";"net/url";"crypto/sha256";"fmt";"os";"path/filepath";"strings";"io")
func TestUpdateVersion(t *testing.T){
 for _,v:=range []struct{a,b string;want bool}{{"0.2.10","0.2.9",true},{"0.2.1","0.2.10",false},{"0.3.0","0.2.999",true},{"v1.0.0","0.2.10",true},{"preview-123","0.2.0",false},{"0.2.0","0.2.0",false}}{if newer(v.a,v.b)!=v.want{t.Fatal(v)}}
}
func TestUpdateSelection(t *testing.T){
 r:=releaseInfo{Tag:"v0.2.999",Assets:[]releaseAsset{{"IA-Locale-Studio.exe",123},{"SHA256SUMS.txt",200}}}
 if o,e:=selectRelease(r,"0.2.4","IA-Locale-Studio.exe");e!=nil||!o.Available||o.Size!=123{t.Fatal(o,e)}
 r.Preview=true;if _,e:=selectRelease(r,"0.2.4","IA-Locale-Studio.exe");e==nil{t.Fatal("preview accepted")};r.Preview=false
 r.Assets=append(r.Assets,r.Assets[0]);if _,e:=selectRelease(r,"0.2.4","IA-Locale-Studio.exe");e==nil{t.Fatal("duplicate accepted")}
}
func TestUpdateDigestAndURL(t *testing.T){
 dir:=t.TempDir();p:=filepath.Join(dir,"binary");data:=[]byte("fixture");if e:=os.WriteFile(p,data,0600);e!=nil{t.Fatal(e)}
 digest:=fmt.Sprintf("%x",sha256.Sum256(data));line:=digest+"  IA-Locale-Studio.exe\n"
 if h,e:=assetDigest(line,"IA-Locale-Studio.exe");e!=nil||h!=digest{t.Fatal(h,e)}
 if _,e:=assetDigest(line+line,"IA-Locale-Studio.exe");e==nil{t.Fatal("ambiguous checksum accepted")}
 if e:=verifyFile(p,digest);e!=nil{t.Fatal(e)};if e:=verifyFile(p,fmt.Sprintf("%064d",0));e==nil{t.Fatal("bad hash accepted")}
 for _,s:=range []string{"http://github.com/"+updateRepo+"/releases/download/v0.2.1/a","https://evil.example/","https://github.com.evil.example/","https://github.com/other/repo/releases/download/v1/a"}{u,_:=url.Parse(s);if allowedUpdateURL(u){t.Fatal(s)}}
 u,_:=url.Parse(releaseURL("0.2.1","IA-Locale-Studio.exe"));if !allowedUpdateURL(u){t.Fatal(u)}
}

func TestUpdateProgressReader(t *testing.T){
 var observed []int
 p:=&updateProgressReader{r:strings.NewReader("1234567890"),total:10,notify:func(n int){observed=append(observed,n)}}
 b,e:=io.ReadAll(p)
 if e!=nil||len(b)!=10||len(observed)==0||observed[len(observed)-1]!=100{t.Fatal(b,e,observed)}
 for _,n:=range observed{if n<0||n>100{t.Fatal(observed)}}
}
