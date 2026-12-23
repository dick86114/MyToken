package api

import (
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"time"
)

const maxJSONBody = 10 << 20 // 10 MiB

// Read deadlines for request bodies. The HTTP server's ReadTimeout is a coarse
// upper bound; these finer deadlines are armed right before reading a body via
// http.ResponseController so a slow or stalled body cannot pin a handler.
// Backup uploads carry up to 10 MiB and get an explicitly longer budget.
var (
	bodyReadTimeout         = 30 * time.Second
	backupUploadReadTimeout = 5 * time.Minute
)

type errorBody struct {
	Error apiError `json:"error"`
}

type apiError struct {
	Code    string `json:"code"`
	Message string `json:"message"`
}

func writeJSON(w http.ResponseWriter, status int, value any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(value)
}

func writeAPIError(w http.ResponseWriter, status int, code, message string) {
	writeJSON(w, status, errorBody{Error: apiError{Code: code, Message: message}})
}

// armBodyReadDeadline sets a read deadline before a handler reads the request
// body and returns a cleanup that clears it once the body has been consumed.
// ResponseController returns http.ErrNotSupported for wrappers that do not
// expose SetReadDeadline (for example httptest.ResponseRecorder); that is
// ignored because the real server's connection supports it.
func armBodyReadDeadline(w http.ResponseWriter, timeout time.Duration) func() {
	if timeout <= 0 {
		timeout = bodyReadTimeout
	}
	controller := http.NewResponseController(w)
	if err := controller.SetReadDeadline(time.Now().Add(timeout)); err != nil {
		return func() {}
	}
	return func() {
		_ = controller.SetReadDeadline(time.Time{})
	}
}

// decodeJSON reads one JSON value with a hard size cap and a body read
// deadline. An empty body yields io.EOF, which callers may accept for optional
// request bodies.
func decodeJSON(w http.ResponseWriter, r *http.Request, destination any) error {
	clearDeadline := armBodyReadDeadline(w, bodyReadTimeout)
	defer clearDeadline()
	r.Body = http.MaxBytesReader(w, r.Body, maxJSONBody)
	decoder := json.NewDecoder(r.Body)
	if err := decoder.Decode(destination); err != nil {
		return err
	}
	return nil
}

func isEOF(err error) bool { return errors.Is(err, io.EOF) }
