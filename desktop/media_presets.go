package main

// Built-in, local-only presets based on ComfyUI's native Wan 2.1 1.3B
// and ACE-Step v1 templates. No remote model names or arbitrary nodes
// are accepted from the preset request; custom JSON remains a separate mode.
import (
 "context"
 "crypto/rand"
 "encoding/binary"
 "encoding/json"
 "errors"
 "fmt"
 "net/http"
 "path"
 "strings"
 "sync"
 "time"
)

const wanModel="wan2.1_t2v_1.3B_fp16.safetensors"
const wanCLIP="umt5_xxl_fp8_e4m3fn_scaled.safetensors"
const wanVAE="wan_2.1_vae.safetensors"
const aceModel="ace_step_v1_3.5b.safetensors"

type presetNode struct{
 Input struct{
  Required map[string][]json.RawMessage `json:"required"`
  Optional map[string][]json.RawMessage `json:"optional"`
 } `json:"input"`
}
type mediaInventory struct{
 Model []string `json:"model"`
 CLIP []string `json:"clip"`
 VAE []string `json:"vae"`
 Missing []string `json:"missing"`
}
type mediaPresetRequest struct{
 Model string `json:"model"`
 CLIP string `json:"clip"`
 VAE string `json:"vae"`
 Size int `json:"size"`
 Seconds int `json:"seconds"`
 Lyrics string `json:"lyrics"`
}
func presetName(name,want string)bool{
 return safeCheckpoint(name)&&strings.EqualFold(path.Base(strings.ReplaceAll(name,"\\","/")),want)
}
func nodeOptions(n presetNode,key,want string)[]string{
 result:=[]string{}
 row:=n.Input.Required[key]
 if len(row)==0{return result}
 var names []string
 // Traditional COMBO representation, or typed COMBO options object.
 if json.Unmarshal(row[0],&names)!=nil{
  if len(row)<2{return result}
  var opt struct{Options []string `json:"options"`}
  if json.Unmarshal(row[1],&opt)!=nil{return result}
  names=opt.Options
 }
 if len(names)>2000{return result}
 seen:=map[string]bool{}
 for _,name:=range names{if presetName(name,want)&&!seen[name]{seen[name]=true;result=append(result,name)}}
 return result
}
func (s *Studio) presetNodes(ctx context.Context,classes []string)(map[string]presetNode,error){
 ctx,cancel:=context.WithTimeout(ctx,12*time.Second);defer cancel()
 type result struct{name string;node presetNode;err error}
 out:=make(chan result,len(classes))
 var wg sync.WaitGroup
 // Bounded list of core node names defined below, never supplied by a caller.
 for _,name:=range classes{
  wg.Add(1)
  go func(name string){
   defer wg.Done()
   var info map[string]presetNode
   e:=api(ctx,s.c,s.comfy,"/object_info/"+name,nil,&info)
   n,ok:=info[name]
   if e==nil&&!ok{e=fmt.Errorf("Nœud %s indisponible",name)}
   out<-result{name,n,e}
  }(name)
 }
 wg.Wait();close(out)
 nodes:=map[string]presetNode{}
 var missing []string
 for r:=range out{if r.err!=nil{missing=append(missing,r.name)}else{nodes[r.name]=r.node}}
 if len(missing)>0{return nil,fmt.Errorf("ComfyUI inaccessible ou trop ancien ; nœuds requis : %s",strings.Join(missing,", "))}
 return nodes,nil
}
func (s *Studio) mediaInventory(ctx context.Context,kind string)(mediaInventory,map[string]presetNode,error){
 inv:=mediaInventory{Model:[]string{},CLIP:[]string{},VAE:[]string{},Missing:[]string{}}
 var classes []string
 switch kind{
 case "video":classes=[]string{"UNETLoader","CLIPLoader","VAELoader","ModelSamplingSD3","CLIPTextEncode","EmptyHunyuanLatentVideo","KSampler","VAEDecode","CreateVideo","SaveVideo"}
 case "musique":classes=[]string{"CheckpointLoaderSimple","TextEncodeAceStepAudio","EmptyAceStepLatentAudio","ConditioningZeroOut","ModelSamplingSD3","LatentOperationTonemapReinhard","LatentApplyOperationCFG","KSampler","VAEDecodeAudio","SaveAudio"}
 default:return inv,nil,errors.New("Atelier multimédia inconnu")
 }
 nodes,e:=s.presetNodes(ctx,classes);if e!=nil{return inv,nil,e}
 if kind=="video"{
  inv.Model=nodeOptions(nodes["UNETLoader"],"unet_name",wanModel)
  inv.CLIP=nodeOptions(nodes["CLIPLoader"],"clip_name",wanCLIP)
  inv.VAE=nodeOptions(nodes["VAELoader"],"vae_name",wanVAE)
  if len(inv.Model)==0{inv.Missing=append(inv.Missing,wanModel+" (diffusion_models)")}
  if len(inv.CLIP)==0{inv.Missing=append(inv.Missing,wanCLIP+" (text_encoders)")}
  if len(inv.VAE)==0{inv.Missing=append(inv.Missing,wanVAE+" (vae)")}
 }else{
  inv.Model=nodeOptions(nodes["CheckpointLoaderSimple"],"ckpt_name",aceModel)
  if len(inv.Model)==0{inv.Missing=append(inv.Missing,aceModel+" (checkpoints)")}
 }
 return inv,nodes,nil
}
func hasPreset(names []string,name string)bool{
 for _,n:=range names{if n==name{return true}}
 return false
}
func validMediaPreset(kind string,q mediaPresetRequest)bool{
 switch kind{
 case "video":
  return presetName(q.Model,wanModel)&&presetName(q.CLIP,wanCLIP)&&presetName(q.VAE,wanVAE)&&
   (q.Size==480||q.Size==832)&&(q.Seconds==2||q.Seconds==3||q.Seconds==5)&&q.Lyrics==""
 case "musique":
  return presetName(q.Model,aceModel)&&q.CLIP==""&&q.VAE==""&&q.Size==0&&
   (q.Seconds==10||q.Seconds==20||q.Seconds==30||q.Seconds==60)&&len(q.Lyrics)<=4000&&strings.TrimSpace(q.Lyrics)!="{{PROMPT}}"
 }
 return false
}
func presetGraphNode(kind string,inputs map[string]any)any{return map[string]any{"class_type":kind,"inputs":inputs}}
func presetLink(id string,slot int)[]any{return []any{id,slot}}
func buildMediaPreset(kind string,q mediaPresetRequest,nodes map[string]presetNode,seed uint32)(map[string]any,error){
 if !validMediaPreset(kind,q){return nil,errors.New("Modèles ou paramètres du preset incompatibles")}
 n,l:=presetGraphNode,presetLink
 if kind=="video"{
  width,height:=832,480
  if q.Size==480{width,height=480,480}
  save:=map[string]any{"video":l("10",0),"filename_prefix":"Claude/video","format":"mp4"}
  // Legacy SaveVideo uses a required codec combo. New versions use
  // a dynamic format combo with a nested codec; default auto is MP4/H264.
  node:=nodes["SaveVideo"]
  if len(node.Input.Required["codec"])>0{
   save["codec"]="auto"
  }else if len(node.Input.Required["format.codec"])>0||len(node.Input.Optional["format.codec"])>0{
   save["format.codec"]="auto"
  }else{
   // New dynamic-combo SaveVideo expects the nested widget input.
   format:=node.Input.Required["format"]
   if len(format)>0{
    var typ string
    if json.Unmarshal(format[0],&typ)==nil&&strings.Contains(strings.ToUpper(typ),"DYNAMIC"){
     save["format.codec"]="auto"
    }
   }
  }
  return map[string]any{
   "1":n("UNETLoader",map[string]any{"unet_name":q.Model,"weight_dtype":"default"}),
   "2":n("CLIPLoader",map[string]any{"clip_name":q.CLIP,"type":"wan","device":"default"}),
   "3":n("VAELoader",map[string]any{"vae_name":q.VAE}),
   "4":n("ModelSamplingSD3",map[string]any{"model":l("1",0),"shift":8.0}),
   "5":n("CLIPTextEncode",map[string]any{"clip":l("2",0),"text":"{{PROMPT}}"}),
   "6":n("CLIPTextEncode",map[string]any{"clip":l("2",0),"text":"blurry, distorted, low quality, static, subtitles, watermark"}),
   "7":n("EmptyHunyuanLatentVideo",map[string]any{"width":width,"height":height,"length":q.Seconds*16+1,"batch_size":1}),
   "8":n("KSampler",map[string]any{"model":l("4",0),"positive":l("5",0),"negative":l("6",0),"latent_image":l("7",0),"seed":seed,"steps":30,"cfg":6.0,"sampler_name":"uni_pc","scheduler":"simple","denoise":1.0}),
   "9":n("VAEDecode",map[string]any{"samples":l("8",0),"vae":l("3",0)}),
   "10":n("CreateVideo",map[string]any{"images":l("9",0),"fps":16.0}),
   "11":n("SaveVideo",save),
  },nil
 }
 lyrics:=strings.TrimSpace(q.Lyrics)
 if lyrics==""{lyrics="[instrumental]"}
 return map[string]any{
  "1":n("CheckpointLoaderSimple",map[string]any{"ckpt_name":q.Model}),
  "2":n("TextEncodeAceStepAudio",map[string]any{"clip":l("1",1),"tags":"{{PROMPT}}","lyrics":lyrics,"lyrics_strength":1.0}),
  "3":n("ConditioningZeroOut",map[string]any{"conditioning":l("2",0)}),
  "4":n("EmptyAceStepLatentAudio",map[string]any{"seconds":q.Seconds,"batch_size":1}),
  "5":n("ModelSamplingSD3",map[string]any{"model":l("1",0),"shift":5.0}),
  "6":n("LatentOperationTonemapReinhard",map[string]any{"multiplier":1.0}),
  "7":n("LatentApplyOperationCFG",map[string]any{"model":l("5",0),"operation":l("6",0)}),
  "8":n("KSampler",map[string]any{"model":l("7",0),"positive":l("2",0),"negative":l("3",0),"latent_image":l("4",0),"seed":seed,"steps":50,"cfg":5.0,"sampler_name":"euler","scheduler":"simple","denoise":1.0}),
  "9":n("VAEDecodeAudio",map[string]any{"samples":l("8",0),"vae":l("1",2)}),
  "10":n("SaveAudio",map[string]any{"audio":l("9",0),"filename_prefix":"Claude/music"}),
 },nil
}
func(s *Studio) mediaPresetAPI(w http.ResponseWriter,r *http.Request){
 kind:=r.URL.Query().Get("kind")
 if kind!="video"&&kind!="musique"{reject(w,400,"Atelier inconnu");return}
 switch r.Method+" "+r.URL.Path{
 case "GET /api/comfy/media-inventory":
  inv,_,e:=s.mediaInventory(r.Context(),kind)
  if e!=nil{reject(w,502,e.Error());return}
  writeJSON(w,200,inv)
 case "POST /api/comfy/media-workflow":
  var q mediaPresetRequest
  if e:=decode(w,r,&q);e!=nil||!validMediaPreset(kind,q){reject(w,400,"Modèles, durée ou résolution incompatibles");return}
  inv,nodes,e:=s.mediaInventory(r.Context(),kind)
  if e!=nil{reject(w,502,e.Error());return}
  if !hasPreset(inv.Model,q.Model)||(kind=="video"&&(!hasPreset(inv.CLIP,q.CLIP)||!hasPreset(inv.VAE,q.VAE))){
   reject(w,409,"Modèles requis non installés dans ComfyUI");return
  }
  var seed [4]byte
  if _,e=rand.Read(seed[:]);e!=nil{reject(w,500,"Génération de graine impossible");return}
  graph,e:=buildMediaPreset(kind,q,nodes,binary.LittleEndian.Uint32(seed[:]))
  if e!=nil{reject(w,400,e.Error());return}
  writeJSON(w,200,graph)
 default:reject(w,404,"Route de preset inconnue")
 }
}
