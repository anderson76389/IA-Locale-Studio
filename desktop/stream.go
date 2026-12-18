package main

import (
	"net/http"
	"strconv"
	"time"
	"unicode/utf8"
)

// All tabs waiting for this job share one notification. Allocate a channel
// only while a reader is caught up, never per token.
func (s *Studio) wakeStreamLocked() {
	if s.streamWait != nil {
		close(s.streamWait)
		s.streamWait = nil
	}
}

type textDelta struct {
	ID    string `json:"id"`
	From  int    `json:"from"`
	Next  int    `json:"next"`
	Delta string `json:"delta"`
}

// Only running text jobs are append-only. A change of job, invalid UTF-8
// boundary, cancellation or completion always returns a full snapshot.
func (s *Studio) serveJob(w http.ResponseWriter, r *http.Request) {
	query := r.URL.Query()
	id := query.Get("stream")
	from, err := strconv.Atoi(query.Get("from"))
	if id == "" || err != nil || from < 0 {
		writeJSON(w, http.StatusOK, s.snapshot())
		return
	}
	for waited := false; ; waited = true {
		s.mu.Lock()
		j := s.job
		if j.ID != id || j.State != "running" || (j.Kind != "texte" && j.Kind != "code") ||
			from > len(j.Text) || (from < len(j.Text) && !utf8.RuneStart(j.Text[from])) {
			s.mu.Unlock()
			writeJSON(w, http.StatusOK, s.snapshot())
			return
		}
		if from < len(j.Text) || waited {
			s.mu.Unlock()
			writeJSON(w, http.StatusOK, textDelta{j.ID, from, len(j.Text), j.Text[from:]})
			return
		}
		if s.streamWait == nil {
			s.streamWait = make(chan struct{})
		}
		notify := s.streamWait
		s.mu.Unlock()
		timeout := time.NewTimer(1200 * time.Millisecond)
		select {
		case <-r.Context().Done():
			timeout.Stop()
			return
		case <-notify:
			timeout.Stop()
		case <-timeout.C:
		}
	}
}
