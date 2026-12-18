package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestTextDelta(t *testing.T) {
	s := studioWith(t, func(http.ResponseWriter, *http.Request) {})
	s.job = Job{ID: "first", Kind: "texte", State: "running", Text: "é🙂 <code>"}
	path := "/api/job?stream=first&from="
	if req(t, s, "GET", path+"2", nil, false).Code != 403 {
		t.Fatal("stream without authentication")
	}
	var got textDelta
	w := req(t, s, "GET", path+"2", nil, true)
	if err := json.Unmarshal(w.Body.Bytes(), &got); err != nil || got != (textDelta{"first", 2, len(s.job.Text), "🙂 <code>"}) {
		t.Fatal(w.Body.String(), err)
	}
	for _, url := range []string{"/api/job", path + "-1", path + "1", path + "999", path + "x", "/api/job?stream=old&from=2"} {
		var full Job
		if err := json.Unmarshal(req(t, s, "GET", url, nil, true).Body.Bytes(), &full); err != nil || full.Text != s.job.Text {
			t.Fatal(url, err, full)
		}
	}
	for _, state := range []string{"stopping", "done", "error", "stopped"} {
		s.job.State = state
		var full Job
		if err := json.Unmarshal(req(t, s, "GET", path+"2", nil, true).Body.Bytes(), &full); err != nil || full.Text != s.job.Text || full.State != state {
			t.Fatal(state, err, full)
		}
	}
}

func TestStreamWakeAndCancel(t *testing.T) {
	for _, cancelRead := range []bool{false, true} {
		s := &Studio{token: "secret", job: Job{ID: "a", Kind: "code", State: "running"}}
		ctx, cancel := context.WithCancel(context.Background())
		t.Cleanup(cancel)
		done := make(chan string, 1)
		go func() {
			r := httptest.NewRequest("GET", "http://localhost:1420/api/job?stream=a&from=0", nil).WithContext(ctx)
			r.Header.Set("X-Studio-Token", s.token)
			w := httptest.NewRecorder()
			s.serve(w, r)
			done <- w.Body.String()
		}()
		deadline := time.Now().Add(time.Second)
		for {
			s.mu.Lock()
			waiting := s.streamWait != nil
			s.mu.Unlock()
			if waiting {
				break
			}
			if time.Now().After(deadline) {
				t.Fatal("reader not waiting")
			}
			time.Sleep(time.Millisecond)
		}
		if cancelRead {
			cancel()
		} else {
			s.change(func(j *Job) { j.Text = "abc" })
		}
		select {
		case msg := <-done:
			if cancelRead && msg != "" || !cancelRead && !strings.Contains(msg, `"delta":"abc"`) {
				t.Fatal(msg)
			}
		case <-time.After(time.Second):
			t.Fatal("blocked reader")
		}
	}
}
