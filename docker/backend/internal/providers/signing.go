package providers

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"fmt"
	"net/url"
	"sort"
	"strings"
	"time"
)

// VolcengineCredential is the access-key pair plus the signing region.
type VolcengineCredential struct {
	AccessKeyID     string
	SecretAccessKey string
	Region          string
}

// VolcengineRequestSigner ports RoutinUsage/Providers/VolcengineSigning.swift:
// service "ark", request type "request", X-Date/X-Content-Sha256 headers and the
// four-step HMAC-SHA256 key derivation.
type VolcengineRequestSigner struct {
	Service     string
	RequestType string
}

func (s VolcengineRequestSigner) service() string {
	if s.Service == "" {
		return "ark"
	}
	return s.Service
}

func (s VolcengineRequestSigner) requestType() string {
	if s.RequestType == "" {
		return "request"
	}
	return s.RequestType
}

// Sign returns a copy of headers with Host, X-Date, X-Content-Sha256 and
// Authorization added. The caller must use the returned Host value as the HTTP
// request host (Go ignores a "Host" entry in Header).
func (s VolcengineRequestSigner) Sign(
	method string,
	target *url.URL,
	headers map[string]string,
	body []byte,
	credential VolcengineCredential,
	date time.Time,
) map[string]string {
	timestamp := date.UTC().Format("20060102T150405Z")
	dateStamp := timestamp[:8]
	payloadHash := sha256Hex(body)

	signedHeaders := make(map[string]string, len(headers)+3)
	for key, value := range headers {
		signedHeaders[key] = value
	}
	signedHeaders["Host"] = target.Host
	signedHeaders["X-Date"] = timestamp
	signedHeaders["X-Content-Sha256"] = payloadHash

	type headerPair struct {
		name  string
		value string
	}
	pairs := make([]headerPair, 0, len(signedHeaders))
	for key, value := range signedHeaders {
		pairs = append(pairs, headerPair{
			name:  strings.ToLower(key),
			value: strings.TrimSpace(value),
		})
	}
	sort.Slice(pairs, func(left, right int) bool {
		if pairs[left].name == pairs[right].name {
			return pairs[left].value < pairs[right].value
		}
		return pairs[left].name < pairs[right].name
	})

	var canonicalHeaders strings.Builder
	names := make([]string, 0, len(pairs))
	for _, pair := range pairs {
		canonicalHeaders.WriteString(pair.name)
		canonicalHeaders.WriteString(":")
		canonicalHeaders.WriteString(pair.value)
		canonicalHeaders.WriteString("\n")
		names = append(names, pair.name)
	}
	signedHeaderNames := strings.Join(names, ";")

	path := target.Path
	if path == "" {
		path = "/"
	}
	canonicalRequest := strings.Join([]string{
		strings.ToUpper(method),
		path,
		canonicalQueryString(target),
		canonicalHeaders.String(),
		signedHeaderNames,
		payloadHash,
	}, "\n")

	scope := fmt.Sprintf("%s/%s/%s/%s", dateStamp, credential.Region, s.service(), s.requestType())
	stringToSign := strings.Join([]string{
		"HMAC-SHA256",
		timestamp,
		scope,
		sha256Hex([]byte(canonicalRequest)),
	}, "\n")

	dateKey := hmacSHA256([]byte(credential.SecretAccessKey), dateStamp)
	regionKey := hmacSHA256(dateKey, credential.Region)
	serviceKey := hmacSHA256(regionKey, s.service())
	signingKey := hmacSHA256(serviceKey, s.requestType())
	signature := hex.EncodeToString(hmacSHA256(signingKey, stringToSign))

	signedHeaders["Authorization"] = fmt.Sprintf(
		"HMAC-SHA256 Credential=%s/%s, SignedHeaders=%s, Signature=%s",
		credential.AccessKeyID,
		scope,
		signedHeaderNames,
		signature,
	)
	return signedHeaders
}

func canonicalQueryString(target *url.URL) string {
	if target == nil || target.RawQuery == "" {
		return ""
	}
	items := target.Query()
	type queryPair struct {
		name  string
		value string
	}
	pairs := make([]queryPair, 0, len(items))
	for name, values := range items {
		for _, value := range values {
			pairs = append(pairs, queryPair{name: percentEncode(name), value: percentEncode(value)})
		}
	}
	sort.Slice(pairs, func(left, right int) bool {
		if pairs[left].name == pairs[right].name {
			return pairs[left].value < pairs[right].value
		}
		return pairs[left].name < pairs[right].name
	})
	encoded := make([]string, 0, len(pairs))
	for _, pair := range pairs {
		encoded = append(encoded, pair.name+"="+pair.value)
	}
	return strings.Join(encoded, "&")
}

func percentEncode(value string) string {
	const hexDigits = "0123456789ABCDEF"
	var builder strings.Builder
	for index := 0; index < len(value); index++ {
		character := value[index]
		switch {
		case character >= 'a' && character <= 'z',
			character >= 'A' && character <= 'Z',
			character >= '0' && character <= '9',
			character == '-', character == '_', character == '.', character == '~':
			builder.WriteByte(character)
		default:
			builder.WriteByte('%')
			builder.WriteByte(hexDigits[character>>4])
			builder.WriteByte(hexDigits[character&0x0f])
		}
	}
	return builder.String()
}

func sha256Hex(data []byte) string {
	digest := sha256.Sum256(data)
	return hex.EncodeToString(digest[:])
}

func hmacSHA256(key []byte, message string) []byte {
	mac := hmac.New(sha256.New, key)
	_, _ = mac.Write([]byte(message))
	return mac.Sum(nil)
}
