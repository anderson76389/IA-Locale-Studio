package main

import "testing"
import "fmt"

func TestHardwareProfiles(t *testing.T){
 for _,tc:=range []struct{name string;checks []Check;want string}{
  {"AMD",[]Check{
   {"Adaptateurs vidéo","OK",`[{"Name":"AMD Radeon Graphics","DedicatedBytes":536870912},{"Name":"AMD Radeon RX 9060 XT","DedicatedBytes":17179869184}]`},
   {"RAM système (KiB)","OK",`{"TotalVisibleMemorySize":33554432,"FreePhysicalMemory":16777216}`},
  },"AMD Radeon RX 9060 XT"},
  {"NVIDIA",[]Check{
   {"NVIDIA (nom, VRAM totale/utilisée MiB, charge %, °C, pilote)","OK","NVIDIA GeForce RTX 5060 Ti, 16384, 256, 1, 45, 600"},
   {"Adaptateurs vidéo","OK",`{"Name":"NVIDIA GeForce RTX 5060 Ti","DedicatedBytes":0}`},
   {"RAM système","OK","MemTotal: 33554432 kB; MemAvailable: 16777216 kB"},
  },"NVIDIA GeForce RTX 5060 Ti"},
 }{
  t.Run(tc.name,func(t *testing.T){
   h:=hardwareFromReport(Report{Checks:tc.checks})
   if h.Preferred!=tc.want||h.RAMTotal!=32*gib||h.Context!=4096||h.TextModel!="qwen2.5:7b"||h.Budget>=16*gib||h.Budget<8*gib{t.Fatalf("%+v",h)}
  })
 }
}
func TestUnknownHardware(t *testing.T){
 h:=hardwareFromReport(Report{Checks:[]Check{{"Adaptateurs vidéo","OK",`{"Name":"AMD Radeon RX 9060 XT","AdapterRAM":4294967295}`}}})
 if h.Budget!=0||h.Preferred!=""||h.TextModel!="" {t.Fatalf("invented capacity: %+v",h)}
 h=hardwareFromReport(Report{Checks:[]Check{{"AMD sysfs (VRAM octets)","OK","device=0x1234; mem_info_vram_total=17179869184; mem_info_vram_used=0"}}})
 if h.Preferred==""||h.Budget==0||h.GPUs[0].UsedBytes==nil||*h.GPUs[0].UsedBytes!=0 {t.Fatalf("%+v",h)}
}

func TestBusyHardwareBudget(t *testing.T) {
 for _, tc := range []struct{used,free,want int64}{
  {15*gib,16*gib,gib*8/10},{0,4*gib,3*gib},{16*gib,16*gib,0},
 } {
  h:=hardwareFromReport(Report{Checks:[]Check{
   {"AMD sysfs (VRAM octets)","OK",fmt.Sprintf("device=0x1234; mem_info_vram_total=17179869184; mem_info_vram_used=%d",tc.used)},
   {"RAM système","OK",fmt.Sprintf("MemTotal: 33554432 kB; MemAvailable: %d kB",tc.free>>10)},
  }})
  if h.Budget!=tc.want||h.TextModel=="qwen2.5:7b"{t.Fatalf("budget %d: %+v",tc.want,h)}
 }
}
