package main

import "testing"

func TestCreativeOptions(t *testing.T) {
	for shape, expected := range map[string][2]int{"portrait": {576, 768}, "landscape": {768, 576}, "square": {768, 768}} {
		graph, err := buildImagePreset(imagePresetRequest{Checkpoint: "sdxl.safetensors", Size: 768, Shape: shape}, 1)
		if err != nil {
			t.Fatal(err)
		}
		in := graph["4"].(map[string]any)["inputs"].(map[string]any)
		if in["width"] != expected[0] || in["height"] != expected[1] {
			t.Fatal(in)
		}
	}
	if validImagePreset(imagePresetRequest{Checkpoint: "sdxl.safetensors", Size: 768, Shape: "other"}) {
		t.Fatal("unexpected shape")
	}
	for _, fps := range []int{12, 16, 24} {
		q := videoRequest()
		q.FPS = fps
		graph, err := buildMediaPreset("video", q, nil, 1)
		if err != nil {
			t.Fatal(err)
		}
		if graph["7"].(map[string]any)["inputs"].(map[string]any)["length"] != q.Seconds*fps+1 || graph["10"].(map[string]any)["inputs"].(map[string]any)["fps"] != float64(fps) {
			t.Fatal(fps)
		}
	}
	q := videoRequest()
	q.FPS = 999
	if validMediaPreset("video", q) {
		t.Fatal("unbounded frame rate")
	}
}

func TestSampling(t *testing.T) {
	if n := cpuPercent(200, 100, 100, 75); n == nil || *n != 75 {
		t.Fatal(n)
	}
	if cpuPercent(100, 50, 0, 0) != nil || cpuPercent(100, 50, 101, 50) != nil || percent("-1") != nil || percent("N/A") != nil || percent("101") != nil {
		t.Fatal("invalid reading")
	}
}
