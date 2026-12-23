package api

import (
	"bufio"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func sendSlowBodyRequest(t *testing.T, addr, path, contentType, payload string, delay time.Duration) string {
	t.Helper()
	conn, err := net.DialTimeout("tcp", addr, time.Second)
	if err != nil {
		t.Fatalf("dial %s: %v", addr, err)
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
	headers := fmt.Sprintf(
		"POST %s HTTP/1.1\r\nHost: %s\r\nContent-Type: %s\r\nContent-Length: %d\r\nConnection: close\r\n\r\n",
		path, addr, contentType, len(payload),
	)
	if _, err := conn.Write([]byte(headers)); err != nil {
		t.Fatalf("write headers: %v", err)
	}
	time.Sleep(delay)
	if _, err := conn.Write([]byte(payload)); err != nil {
		// The server may close the connection after its deadline fired.
		t.Logf("write body after deadline: %v", err)
	}
	response, err := io.ReadAll(conn)
	if err != nil {
		t.Fatalf("read response: %v", err)
	}
	return string(response)
}

func TestSlowJSONBodyIsCutByReadDeadline(t *testing.T) {
	previous := bodyReadTimeout
	bodyReadTimeout = 150 * time.Millisecond
	t.Cleanup(func() { bodyReadTimeout = previous })

	env := newTestEnv(t)
	env.setupAdmin()
	server := httptest.NewServer(env.handler)
	defer server.Close()
	addr := server.Listener.Addr().String()

	// Announce a body and send only part of it; the handler must be released
	// by the body read deadline rather than waiting forever.
	conn, err := net.DialTimeout("tcp", addr, time.Second)
	if err != nil {
		t.Fatalf("dial: %v", err)
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
	request := fmt.Sprintf(
		"POST /api/auth/login HTTP/1.1\r\nHost: %s\r\nContent-Type: application/json\r\nContent-Length: 100\r\nConnection: close\r\n\r\n{\"password\":\"",
		addr,
	)
	started := time.Now()
	if _, err := conn.Write([]byte(request)); err != nil {
		t.Fatalf("write partial request: %v", err)
	}
	reader := bufio.NewReader(conn)
	statusLine, err := reader.ReadString('\n')
	if err != nil {
		t.Fatalf("read status line: %v", err)
	}
	elapsed := time.Since(started)
	if !strings.Contains(statusLine, "400") {
		t.Fatalf("slow body status = %q, want 400 from decodeJSON deadline", statusLine)
	}
	if elapsed > 2*time.Second {
		t.Fatalf("slow body took %s, read deadline did not fire", elapsed)
	}
	body, _ := io.ReadAll(reader)
	if !strings.Contains(string(body), "invalid_json") {
		t.Fatalf("slow body response = %q, want invalid_json", string(body))
	}
}

func TestBackupUploadExplicitlyExtendsReadDeadline(t *testing.T) {
	previousBody := bodyReadTimeout
	previousUpload := backupUploadReadTimeout
	bodyReadTimeout = 100 * time.Millisecond
	backupUploadReadTimeout = 1200 * time.Millisecond
	t.Cleanup(func() {
		bodyReadTimeout = previousBody
		backupUploadReadTimeout = previousUpload
	})

	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		data, err := readBackupUpload(w, r)
		if err != nil {
			http.Error(w, "read_error:"+err.Error(), http.StatusBadRequest)
			return
		}
		w.WriteHeader(http.StatusOK)
		_, _ = fmt.Fprintf(w, "len=%d", len(data))
	})
	server := httptest.NewServer(handler)
	defer server.Close()
	addr := server.Listener.Addr().String()
	payload := `{"schemaVersion":1}`
	contentType := "application/json"

	// The body arrives after the default body budget but inside the extended
	// upload budget: the upload path must still accept it.
	slow := sendSlowBodyRequest(t, addr, "/api/v1/backup/import", contentType, payload, 300*time.Millisecond)
	if !strings.Contains(slow, "200") || !strings.Contains(slow, fmt.Sprintf("len=%d", len(payload))) {
		t.Fatalf("delayed upload within extended deadline = %q", slow)
	}

	// Lower the upload budget below the same delay: now the deadline cuts it.
	backupUploadReadTimeout = 100 * time.Millisecond
	cut := sendSlowBodyRequest(t, addr, "/api/v1/backup/import", contentType, payload, 300*time.Millisecond)
	if !strings.Contains(cut, "400") || !strings.Contains(cut, "read_error") {
		t.Fatalf("delayed upload over extended deadline = %q", cut)
	}
}
