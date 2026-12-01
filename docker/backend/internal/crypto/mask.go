package crypto

import "strings"

var knownSecretPrefixes = []string{"sk-", "tp-", "rt-", "oc-", "mt_", "plan-"}

// MaskSecret produces the permanent display form of a secret, for example
// "sk-****9f2a" or "plan-****4c81". Very short secrets become "****".
func MaskSecret(secret string) string {
	secret = strings.TrimSpace(secret)
	if secret == "" {
		return ""
	}
	if len(secret) <= 8 {
		return "****"
	}
	prefix := ""
	for _, candidate := range knownSecretPrefixes {
		if strings.HasPrefix(secret, candidate) {
			prefix = candidate
			break
		}
	}
	payload := secret[len(prefix):]
	if len(payload) <= 4 {
		return prefix + "****"
	}
	suffix := payload[len(payload)-4:]
	return prefix + "****" + suffix
}

// KeySuffix returns the trailing four characters used by the macOS key list.
func KeySuffix(secret string) string {
	secret = strings.TrimSpace(secret)
	if len(secret) < 4 {
		return ""
	}
	return secret[len(secret)-4:]
}
