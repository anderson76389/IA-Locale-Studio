package main

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"
)

func ggufFixture() []byte {
	data := make([]byte, 300000)
	copy(data, []byte{'G', 'G', 'U', 'F', 3, 0, 0, 0, 1})
	return data
}

func sendGGUF(s *Studio, name string, data []byte) int {
	r := httptest.NewRequest("POST", "http://localhost:1420/api/gguf?model="+name, bytes.NewReader(data))
	r.Header.Set("X-Studio-Token", s.token)
	w := httptest.NewRecorder()
	s.serve(w, r)
	return w.Code
}

func TestImportGGUF(t *testing.T) {
	data := ggufFixture()
	digest := fmt.Sprintf("sha256:%x", sha256.Sum256(data))
	for _, scenario := range []string{"success", "duplicate", "refused", "missing"} {
		t.Run(scenario, func(t *testing.T) {
			created := make(chan struct{})
			s := studioWith(t, func(w http.ResponseWriter, r *http.Request) {
				switch r.Method + " " + r.URL.Path {
				case "GET /api/tags":
					if scenario == "duplicate" {
						io.WriteString(w, `{"models":[{"name":"demo:latest","remote_host":"remote"}]}`)
						return
					}
					select {
					case <-created:
						if scenario == "success" {
							io.WriteString(w, `{"models":[{"name":"demo:latest","size":300000,"details":{"format":"gguf"}}]}`)
							return
						}
					default:
					}
					io.WriteString(w, `{"models":[]}`)
				case "POST /api/blobs/" + digest:
					raw, _ := io.ReadAll(r.Body)
					if scenario == "duplicate" || !bytes.Equal(raw, data) {
						t.Error("unexpected blob")
					}
					w.WriteHeader(201)
				case "POST /api/create":
					var body struct {
						Model string
						Files map[string]string
					}
					if json.NewDecoder(r.Body).Decode(&body) != nil || body.Model != "demo" || body.Files["model.gguf"] != digest {
						t.Error("incorrect manifest")
					}
					close(created)
					if scenario == "refused" {
						io.WriteString(w, `{"error":"unsupported architecture"}`)
						return
					}
					fmt.Fprintln(w, `{"status":"parsing GGUF"}`)
					fmt.Fprintln(w, `{"status":"success"}`)
				default:
					t.Errorf("unexpected request %s", r.URL)
					w.WriteHeader(404)
				}
			})
			if sendGGUF(s, "demo", data) != 202 {
				t.Fatal("job not accepted")
			}
			j := await(t, s)
			if scenario == "success" {
				if j.State != "done" || !strings.Contains(j.Text, "demo:latest") {
					t.Fatal(j)
				}
			} else if j.State != "error" {
				t.Fatal(j)
			}
			if parts, _ := filepath.Glob(filepath.Join(s.root, ".studio-*.part")); len(parts) != 0 {
				t.Fatal(parts)
			}
		})
	}
}

func TestGGUFValidation(t *testing.T) {
	s := studioWith(t, func(http.ResponseWriter, *http.Request) { t.Error("unexpected engine call") })
	data := ggufFixture()
	for _, name := range []string{"a/b", "foo:cloud", "..", "cloud", ""} {
		if sendGGUF(s, name, data) != 400 {
			t.Fatal(name)
		}
	}
	if sendGGUF(s, "demo", data[:24]) != 400 {
		t.Fatal("empty model")
	}
	if sendGGUF(s, "demo", make([]byte, 100)) != 202 || await(t, s).State != "error" {
		t.Fatal("invalid header")
	}
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	for _, c := range []context.Context{context.Background(), ctx} {
		if _, _, err := s.stageGGUF(c, bytes.NewReader(data), int64(len(data)+1)); err == nil {
			t.Fatal("partial or cancelled file accepted")
		}
	}
	if parts, _ := filepath.Glob(filepath.Join(s.root, ".studio-*.part")); len(parts) != 0 {
		t.Fatal(parts)
	}
}
