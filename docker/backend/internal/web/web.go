// Package web serves the embedded SPA with history-API fallback.
package web

import (
	"bytes"
	"errors"
	"io"
	"io/fs"
	"mime"
	"net/http"
	"path"
	"strings"
	"time"
)

// Handler serves assets from an fs.FS that contains index.html at its root.
type Handler struct {
	fsys fs.FS
}

// New builds the static handler. fsys is normally fs.Sub(DistFS, "dist").
func New(fsys fs.FS) *Handler { return &Handler{fsys: fsys} }

// IndexHTML returns the built SPA shell. The API injects the embed/share
// configuration into this document instead of keeping a second HTML template.
func (h *Handler) IndexHTML() ([]byte, error) {
	if h.fsys == nil {
		return nil, errors.New("frontend filesystem is missing")
	}
	file, err := h.fsys.Open("index.html")
	if err != nil {
		return nil, err
	}
	defer file.Close()
	return io.ReadAll(file)
}

// spaCSP deliberately keeps script-src free of 'unsafe-inline': the SPA shell's
// only inline script was moved to /theme-init.js. style-src keeps
// 'unsafe-inline' because React uses inline style attributes throughout the UI.
// /embed and /share wrap the shell with their own headers (frame-ancestors +
// no-store) because they inject a server-generated inline config script.
const spaCSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; frame-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'"

// ServeHTTP serves an existing file, falls back to index.html for SPA routes,
// and returns 404 for missing asset files and reserved API paths.
func (h *Handler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		w.Header().Set("Allow", "GET, HEAD")
		http.Error(w, "method not allowed", http.StatusMethodNotAllowed)
		return
	}
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("X-Frame-Options", "DENY")
	w.Header().Set("Referrer-Policy", "strict-origin-when-cross-origin")
	w.Header().Set("Content-Security-Policy", spaCSP)

	if strings.HasPrefix(r.URL.Path, "/api/") || r.URL.Path == "/mcp" {
		http.NotFound(w, r)
		return
	}

	cleaned := path.Clean("/" + r.URL.Path)
	relative := strings.TrimPrefix(cleaned, "/")
	if relative == "" {
		relative = "index.html"
	}
	if h.serveFile(w, r, relative) {
		return
	}
	// Missing files with an extension are real 404s; extension-less paths are
	// client-side routes and fall back to the SPA shell.
	if path.Ext(relative) != "" && relative != "index.html" {
		http.NotFound(w, r)
		return
	}
	if !h.serveFile(w, r, "index.html") {
		http.Error(w, "frontend build is missing", http.StatusInternalServerError)
	}
}

func (h *Handler) serveFile(w http.ResponseWriter, r *http.Request, name string) bool {
	file, err := h.fsys.Open(name)
	if err != nil {
		return false
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil || info.IsDir() {
		return false
	}
	data, err := io.ReadAll(file)
	if err != nil {
		return false
	}
	contentType := mime.TypeByExtension(path.Ext(name))
	if contentType == "" {
		contentType = http.DetectContentType(data)
	}
	w.Header().Set("Content-Type", contentType)
	if strings.HasPrefix(name, "assets/") {
		w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
	} else {
		w.Header().Set("Cache-Control", "no-cache")
	}
	modTime := info.ModTime()
	if modTime.IsZero() {
		modTime = time.Unix(0, 0)
	}
	http.ServeContent(w, r, name, modTime, bytes.NewReader(data))
	return true
}
