package main

import (
 "encoding/csv"
 "encoding/json"
 "runtime"
 "strconv"
 "strings"
)

const gib int64 = 1 << 30

type gpuInfo struct {
 Load *int `json:"load,omitempty"`
 Name string `json:"name"`
 Vendor string `json:"vendor"`
 DedicatedBytes int64 `json:"dedicated_bytes,omitempty"`
 UsedBytes *int64 `json:"used_bytes,omitempty"`
 Source string `json:"source"`
}

type hardwareProfile struct {
 CPU *int `json:"cpu,omitempty"`
 GPUs []gpuInfo `json:"gpus"`
 RAMTotal int64 `json:"ram_total,omitempty"`
 RAMAvailable int64 `json:"ram_available,omitempty"`
 Threads int `json:"logical_threads"`
 Preferred string `json:"preferred_gpu,omitempty"`
 Backend string `json:"backend_hint"`
 Budget int64 `json:"model_budget,omitempty"`
 Context int `json:"recommended_context"`
 Tokens int `json:"recommended_tokens"`
 TextModel string `json:"text_model,omitempty"`
 CodeModel string `json:"code_model,omitempty"`
}

func positiveInt(s string) int64 {
 n, err := strconv.ParseInt(strings.TrimSpace(s), 10, 64)
 if err != nil || n <= 0 { return 0 }
 return n
}

func gpuVendor(name string) string {
 n:=strings.ToLower(name)
 switch {
 case strings.Contains(n,"nvidia"), strings.Contains(n,"geforce"), strings.Contains(n,"quadro"): return "NVIDIA"
 case strings.Contains(n,"amd"),strings.Contains(n,"radeon"): return "AMD"
 case strings.Contains(n,"intel"): return "Intel"
 default: return ""
 }
}

func hardwareFromReport(r Report) hardwareProfile {
 h:=hardwareProfile{GPUs:[]gpuInfo{},Threads:runtime.NumCPU(),Context:2048,Tokens:512,Backend:"CPU / accélération non vérifiée"}
 add:=func(g gpuInfo){
  if g.Name=="" { return }
  for i, old:=range h.GPUs {
   if strings.EqualFold(old.Name,g.Name) {
    if old.DedicatedBytes==0 && g.DedicatedBytes>0 { h.GPUs[i]=g }
    return
   }
  }
  h.GPUs=append(h.GPUs,g)
 }
 for _, c:=range r.Checks {
  if c.State!="OK" { continue }
  switch {
  case strings.HasPrefix(c.Name,"NVIDIA ("):
   rows,_:=csv.NewReader(strings.NewReader(c.Detail)).ReadAll()
   for _, row:=range rows {
    if len(row)<3 {continue}
    n:=positiveInt(row[1]); if n>1<<20 {n=0}
    g:=gpuInfo{Name:strings.TrimSpace(row[0]),Vendor:"NVIDIA",DedicatedBytes:n<<20,Source:"nvidia-smi"}
    if u,e:=strconv.ParseInt(strings.TrimSpace(row[2]),10,64);e==nil&&u>=0&&n>0&&u<=n {v:=u<<20;g.UsedBytes=&v}
    if len(row)>3 {g.Load=percent(row[3])}
    add(g)
   }
  case c.Name=="Adaptateurs vidéo":
   type adapter struct {Name string; DedicatedBytes int64}
   var devices []adapter
   if json.Unmarshal([]byte(c.Detail),&devices)!=nil {
    var one adapter
    if json.Unmarshal([]byte(c.Detail),&one)==nil {devices=[]adapter{one}}
   }
   for _, d:=range devices {
    n:=d.DedicatedBytes
    if n<0||n>1024*gib {n=0}
    add(gpuInfo{Name:d.Name,Vendor:gpuVendor(d.Name),DedicatedBytes:n,Source:"registre pilote Windows"})
   }
  case strings.HasPrefix(c.Name,"AMD sysfs ("):
   var id string; var total int64; var used *int64; var load *int
   for _, kv:=range strings.Split(c.Detail,"; ") {
    pair:=strings.SplitN(kv,"=",2);if len(pair)!=2 {continue}
    switch pair[0] {
    case "device": id=pair[1]
    case "gpu_busy_percent":load=percent(pair[1])
    case "mem_info_vram_total":total=positiveInt(pair[1])
    case "mem_info_vram_used":
     if v,e:=strconv.ParseInt(pair[1],10,64);e==nil&&v>=0 {used=&v}
    }
   }
   if total>1024*gib {total=0}
   if used!=nil&&(total==0||*used>total) {used=nil}
   add(gpuInfo{Name:"AMD "+id,Vendor:"AMD",DedicatedBytes:total,UsedBytes:used,Load:load,Source:"sysfs"})
  case c.Name=="RAM système (KiB)":
   var m struct{TotalVisibleMemorySize,FreePhysicalMemory int64}
   if json.Unmarshal([]byte(c.Detail),&m)==nil {
    if m.TotalVisibleMemorySize>0&&m.TotalVisibleMemorySize<1<<40 {h.RAMTotal=m.TotalVisibleMemorySize<<10}
    if m.FreePhysicalMemory>0&&m.FreePhysicalMemory<=m.TotalVisibleMemorySize {h.RAMAvailable=m.FreePhysicalMemory<<10}
   }
  case c.Name=="RAM système":
   for _,line:=range strings.Split(c.Detail,"; "){
    f:=strings.Fields(line);if len(f)<2{continue}
    n:=positiveInt(f[1]);if n>1<<40{continue}
    if f[0]=="MemTotal:"{h.RAMTotal=n<<10}
    if f[0]=="MemAvailable:"{h.RAMAvailable=n<<10}
   }
  }
 }
 var best gpuInfo
 for _,g:=range h.GPUs {
  if g.DedicatedBytes>=4*gib && g.DedicatedBytes>best.DedicatedBytes {best=g}
 }
 if best.DedicatedBytes>0 {
  h.Preferred=best.Name
  h.Budget=best.DedicatedBytes*65/100
  switch best.Vendor {
  case "NVIDIA":h.Backend="CUDA à confirmer dans le moteur"
  case "AMD":h.Backend="ROCm/HIP ou Vulkan à confirmer dans le moteur"
  default:h.Backend="Accélération à confirmer dans le moteur"
  }
 } else if h.RAMTotal>=8*gib {
  h.Budget=h.RAMTotal/3
  h.Backend="Estimation CPU (VRAM dédiée non mesurée)"
 }
 // Never spend the full RAM budget or promise GPU offload.
 if h.RAMTotal>0 && h.Budget>h.RAMTotal/2 {h.Budget=h.RAMTotal/2}
 // Leave headroom for the OS, activations and other applications.
 if best.UsedBytes!=nil && *best.UsedBytes>=0 && *best.UsedBytes<=best.DedicatedBytes {
  h.Budget=min(h.Budget,(best.DedicatedBytes-*best.UsedBytes)*8/10)
 }
 if h.RAMAvailable>0 {h.Budget=min(h.Budget,h.RAMAvailable*3/4)}
 if h.Budget>=5*gib {
  h.Context=4096;h.Tokens=1024
  h.TextModel="qwen2.5:7b";h.CodeModel="qwen2.5-coder:7b"
 } else if h.Budget>=2*gib {
  h.TextModel="qwen2.5:3b";h.CodeModel="qwen2.5-coder:3b"
 }
 return h
}
