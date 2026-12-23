package config

import (
	"strings"
	"testing"
)

// frameAncestorsValueOfBytes builds a syntactically valid policy value of
// exactly size bytes: "'self'" plus 15 https origins across the remaining
// space (always 16 tokens, within MaxFrameAncestorsTokens).
func frameAncestorsValueOfBytes(t *testing.T, size int) string {
	t.Helper()
	const tokenCount = 15
	remaining := size - len("'self'") - tokenCount
	if remaining < tokenCount*(len("https://")+len(".example.com")+1) {
		t.Fatalf("requested size %d is too small", size)
	}
	tokens := make([]string, tokenCount)
	per := remaining / tokenCount
	extra := remaining % tokenCount
	for index := range tokens {
		length := per
		if index < extra {
			length++
		}
		hostLength := length - len("https://")
		filler := hostLength - len(".example.com")
		tokens[index] = "https://" + strings.Repeat("a", filler) + ".example.com"
	}
	value := "'self' " + strings.Join(tokens, " ")
	if len(value) != size {
		t.Fatalf("built value length = %d, want %d", len(value), size)
	}
	return value
}

func TestFrameAncestorsByteLimitBoundary(t *testing.T) {
	if MaxFrameAncestorsBytes != 512 {
		t.Fatalf("MaxFrameAncestorsBytes = %d, want 512 (must match embedPolicy.ts and API.md)", MaxFrameAncestorsBytes)
	}
	atLimit := frameAncestorsValueOfBytes(t, MaxFrameAncestorsBytes)
	normalized, err := ValidateFrameAncestors(atLimit)
	if err != nil {
		t.Fatalf("512-byte frame-ancestors rejected: %v", err)
	}
	if normalized != atLimit {
		t.Fatalf("512-byte frame-ancestors normalized unexpectedly")
	}
	overLimit := frameAncestorsValueOfBytes(t, MaxFrameAncestorsBytes+1)
	if _, err := ValidateFrameAncestors(overLimit); err == nil || !strings.Contains(err.Error(), "exceeds 512 bytes") {
		t.Fatalf("513-byte frame-ancestors error = %v, want byte limit error", err)
	}
}
