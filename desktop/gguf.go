package main

import (
	"bufio"
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"regexp"
	"strings"
	"time"
)

var importName = regexp.MustCompile(`^[a-z0-9][a-z0-9._-]{0,62}$`)

func (s *Studio) importGGUF(w http.ResponseWriter, r *http.Request) {
	name := r.URL.Query().Get("model")
	if !importName.MatchString(name) || !pullModelID(name) {
		reject(w, 400, "Choisissez un nom local simple, sans espace ni étiquette.")
		return
	}
	size := r.ContentLength
	if size <= 24 || size > 256<<30 {
		reject(w, 400, "Taille du GGUF absente, incomplète ou supérieure à 256 Gio.")
		return
	}
	// The normal 30 s read limit is too short for multi-GiB files.
	rc := http.NewResponseController(w)
	deadline := time.Now().Add(2 * time.Hour)
	_ = rc.SetReadDeadline(deadline)
	_ = rc.SetWriteDeadline(deadline)
	staged := make(chan struct{})
	j, err := s.start("gguf", func(ctx context.Context, _ string) error {
		f, digest, err := s.stageGGUF(ctx, r.Body, size)
		close(staged) // No access to the request body after this point.
		if err != nil {
			return err
		}
		defer os.Remove(f.Name())
		defer f.Close()
		return s.registerGGUF(ctx, f, size, name, digest)
	})
	if err != nil {
		reject(w, 409, err.Error())
		return
	}
	<-staged
	writeJSON(w, 202, j)
}

func (s *Studio) stageGGUF(ctx context.Context, in io.Reader, size int64) (*os.File, string, error) {
	var header [24]byte
	if _, err := io.ReadFull(in, header[:]); err != nil || string(header[:4]) != "GGUF" {
		return nil, "", errors.New("En-tête GGUF manquant ou incomplet.")
	}
	version := binary.LittleEndian.Uint32(header[4:])
	if (version != 2 && version != 3) || binary.LittleEndian.Uint64(header[8:]) == 0 {
		return nil, "", errors.New("Choisissez un GGUF v2 ou v3 contenant les poids du modèle.")
	}
	f, err := os.CreateTemp(s.root, ".studio-*.part")
	if err != nil {
		return nil, "", fmt.Errorf("Copie temporaire impossible : %w", err)
	}
	h := sha256.New()
	out := io.MultiWriter(f, h)
	_, err = out.Write(header[:])
	buf := make([]byte, 256<<10)
	last := int64(-1)
	for copied := int64(len(header)); err == nil && copied < size; {
		if err = ctx.Err(); err != nil {
			break
		}
		if percent := copied * 100 / size; percent != last {
			last = percent
			s.change(func(j *Job) {
				j.Text = "Vérification du fichier GGUF"
				j.Progress = fmt.Sprintf("%d %%", percent)
			})
		}
		block := buf[:min(int64(len(buf)), size-copied)]
		if _, err = io.ReadFull(in, block); err == nil {
			_, err = out.Write(block)
			copied += int64(len(block))
		}
	}
	if err == nil {
		_, err = f.Seek(0, io.SeekStart)
	}
	if err != nil {
		f.Close()
		os.Remove(f.Name())
		return nil, "", fmt.Errorf("Copie interrompue : %w", err)
	}
	return f, fmt.Sprintf("sha256:%x", h.Sum(nil)), nil
}

func (s *Studio) checkGGUFName(ctx context.Context, name string) error {
	// Check the full list, including names omitted from the chat selector.
	var all modelList
	if err := api(ctx, s.c, s.ollama, "/api/tags", nil, &all); err != nil || all.Models == nil {
		return errors.New("Impossible de vérifier les noms déjà utilisés dans Ollama.")
	}
	for _, m := range all.Models {
		if strings.TrimSuffix(strings.ToLower(modelName(m)), ":latest") == name {
			return errors.New("Ce nom existe déjà dans Ollama. Choisissez un autre nom.")
		}
	}
	return nil
}

func (s *Studio) registerGGUF(ctx context.Context, file *os.File, size int64, name, digest string) error {
	if err := s.checkGGUFName(ctx, name); err != nil {
		return err
	}
	s.change(func(j *Job) { j.Text, j.Progress = "Transfert vers Ollama sur ce PC…", "" })
	path := s.ollama + "/api/blobs/" + digest
	// The HTTP transport may close its request body asynchronously.
	req, err := http.NewRequestWithContext(ctx, "POST", path, io.NewSectionReader(file, 0, size))
	if err != nil {
		return err
	}
	req.ContentLength = size
	req.Header.Set("Content-Type", "application/octet-stream")
	res, err := s.c.Do(req)
	if err != nil {
		return fmt.Errorf("Transfert vers Ollama impossible : %w", err)
	}
	res.Body.Close()
	if res.StatusCode != http.StatusCreated && res.StatusCode != http.StatusOK {
		return fmt.Errorf("Ollama a refusé le fichier (HTTP %d). Vérifiez l’espace disque.", res.StatusCode)
	}

	if err := s.checkGGUFName(ctx, name); err != nil {
		return err
	}
	s.change(func(j *Job) { j.Text = "Création du modèle local…" })
	body, _ := json.Marshal(map[string]any{
		"model": name, "files": map[string]string{"model.gguf": digest}, "stream": true,
	})
	req, err = http.NewRequestWithContext(ctx, "POST", s.ollama+"/api/create", bytes.NewReader(body))
	if err != nil {
		return err
	}
	req.Header.Set("Content-Type", "application/json")
	res, err = s.c.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode != 200 {
		return fmt.Errorf("Création refusée par Ollama (HTTP %d). Vérifiez la compatibilité du GGUF.", res.StatusCode)
	}
	scan := bufio.NewScanner(res.Body)
	for scan.Scan() {
		var event struct{ Status, Error string }
		if err := json.Unmarshal(scan.Bytes(), &event); err != nil {
			return err
		}
		if event.Error != "" {
			return fmt.Errorf("Ollama : %s", event.Error)
		}
		if event.Status == "success" {
			models, err := s.localModels(ctx)
			if err != nil {
				return err
			}
			for _, m := range models {
				if n := modelName(m); n == name || n == name+":latest" {
					s.change(func(j *Job) { j.Text = "Modèle disponible dans Texte et Code · " + n })
					return nil
				}
			}
			return errors.New("Import terminé mais le modèle GGUF local reste introuvable.")
		}
	}
	if err := scan.Err(); err != nil {
		return err
	}
	return errors.New("Import interrompu avant confirmation par Ollama.")
}
