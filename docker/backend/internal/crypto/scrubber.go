package crypto

import (
	"io"
	"regexp"
	"sync"
)

const redacted = "[REDACTED]"

var scrubbers = []struct {
	re          *regexp.Regexp
	replacement string
}{
	// Bearer credentials in prose or unquoted headers must run before the
	// generic Authorization key=value scrubber so opaque non-prefixed tokens
	// (e.g. JWTs) are redacted rather than only the literal word "Bearer".
	{
		regexp.MustCompile(`(?i)\b(bearer)\s+[A-Za-z0-9._~+/=-]{8,}`),
		`$1 ` + redacted,
	},
	// Header / JSON / key=value forms. Values run to whitespace or a delimiter.
	{
		regexp.MustCompile(`(?i)\b(authorization|proxy-authorization|x-api-key|x-auth-token|secretaccesskey|secret_access_key|access_key_secret)\b(\s*[:=]\s*)("[^"]*"|[^\s,;}\r\n]+)`),
		`$1$2` + redacted,
	},
	{
		regexp.MustCompile(`(?i)\b(cookie|set-cookie)\b(\s*[:=]\s*)("[^"]*"|[^\r\n]+)`),
		`$1$2` + redacted,
	},
	// URL query parameters that commonly carry tokens or signatures.
	{
		regexp.MustCompile(`(?i)([?&](?:access_token|token|api_key|apikey|key|secret|client_secret|signature|sig|password|passwd|code)=)([^&\s#]+)`),
		`$1` + redacted,
	},
}

var secretTokenPattern = regexp.MustCompile(`\b(?:sk|tp|rt|oc|mt|plan)[-_][A-Za-z0-9._~+/=-]{4,}`)

// Scrub redacts credentials from one log line or error string. It is applied to
// every log write and to client-visible provider errors.
func Scrub(value string) string {
	if value == "" {
		return value
	}
	for _, scrubber := range scrubbers {
		value = scrubber.re.ReplaceAllString(value, scrubber.replacement)
	}
	value = secretTokenPattern.ReplaceAllStringFunc(value, func(token string) string {
		return MaskSecret(token)
	})
	return value
}

type scrubWriter struct {
	mu sync.Mutex
	w  io.Writer
}

// NewScrubWriter wraps a writer (typically stderr) so every log line is
// scrubbed. The process must not log secrets in the first place; this is a
// defense-in-depth net.
func NewScrubWriter(w io.Writer) io.Writer { return &scrubWriter{w: w} }

func (s *scrubWriter) Write(p []byte) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	scrubbed := Scrub(string(p))
	if _, err := s.w.Write([]byte(scrubbed)); err != nil {
		return 0, err
	}
	return len(p), nil
}
