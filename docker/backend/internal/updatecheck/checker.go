// Package updatecheck compares the running MyToken version with the newest
// stable tag published to Docker Hub. Queries are cached for at least an hour
// and every failure is silent: the caller simply receives no latest tag.
package updatecheck

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	// DefaultImage is the public Docker Hub repository checked by default.
	DefaultImage = "dick86114/mytoken"
	// DefaultTTL keeps upstream traffic to at most one Docker Hub request/hour.
	DefaultTTL = time.Hour
	// DefaultTimeout bounds one Docker Hub request.
	DefaultTimeout = 3 * time.Second
	// defaultAPIBase is Docker Hub's public v2 API.
	defaultAPIBase = "https://hub.docker.com"
	// maxTags caps the tag page we parse.
	maxTags = 100
	// maxResponseBytes bounds the Docker Hub JSON body.
	maxResponseBytes = 1 << 20
)

// Result is the version check payload returned to the SPA.
type Result struct {
	Current         string  `json:"current"`
	Latest          *string `json:"latest"`
	UpdateAvailable bool    `json:"updateAvailable"`
	Image           string  `json:"image"`
}

// Options configures a Checker. Zero values select production defaults.
type Options struct {
	Current string
	Image   string
	// APIBase overrides https://hub.docker.com in tests.
	APIBase string
	Client  *http.Client
	// Timeout bounds one Docker Hub request (default 3s).
	Timeout time.Duration
	// TTL is the cache lifetime (default 1h; values below 1h are raised to 1h).
	TTL time.Duration
	Now func() time.Time
}

// Checker performs at most one Docker Hub tag query per cache window.
type Checker struct {
	current string
	image   string
	apiBase string
	client  *http.Client
	timeout time.Duration
	ttl     time.Duration
	now     func() time.Time

	mu       sync.Mutex
	cached   Result
	expires  time.Time
	hasCache bool
}

// New builds a Checker with production-safe defaults.
func New(options Options) *Checker {
	current := strings.TrimSpace(options.Current)
	image := strings.TrimSpace(options.Image)
	if image == "" {
		image = DefaultImage
	}
	timeout := options.Timeout
	if timeout <= 0 {
		timeout = DefaultTimeout
	}
	ttl := options.TTL
	if ttl < DefaultTTL {
		ttl = DefaultTTL
	}
	apiBase := strings.TrimRight(strings.TrimSpace(options.APIBase), "/")
	if apiBase == "" {
		apiBase = defaultAPIBase
	}
	now := options.Now
	if now == nil {
		now = time.Now
	}
	client := options.Client
	if client == nil {
		client = &http.Client{Timeout: timeout}
	}
	return &Checker{
		current: current,
		image:   image,
		apiBase: apiBase,
		client:  client,
		timeout: timeout,
		ttl:     ttl,
		now:     now,
	}
}

// Check returns the current version and the newest stable Docker Hub tag. Any
// upstream, timeout or parsing failure yields Latest == nil and
// UpdateAvailable == false; Check never returns an error.
func (c *Checker) Check(ctx context.Context) Result {
	c.mu.Lock()
	defer c.mu.Unlock()

	now := c.now()
	if c.hasCache && now.Before(c.expires) {
		return c.cached
	}

	result := Result{
		Current: c.current,
		Image:   c.image,
	}
	current, ok := parseSemver(c.current)
	if ok {
		if latest, found := c.fetchLatest(ctx); found {
			result.Latest = &latest
			latestVersion, latestOK := parseSemver(latest)
			result.UpdateAvailable = latestOK && compareSemver(latestVersion, current) > 0
		}
	}

	c.cached = result
	c.expires = now.Add(c.ttl)
	c.hasCache = true
	return result
}

func (c *Checker) fetchLatest(ctx context.Context) (string, bool) {
	repository, ok := dockerHubRepository(c.image)
	if !ok {
		return "", false
	}
	requestCtx, cancel := context.WithTimeout(ctx, c.timeout)
	defer cancel()

	endpoint := fmt.Sprintf("%s/v2/repositories/%s/tags?page_size=%d&ordering=last_updated",
		c.apiBase, repository, maxTags)
	request, err := http.NewRequestWithContext(requestCtx, http.MethodGet, endpoint, nil)
	if err != nil {
		return "", false
	}
	request.Header.Set("Accept", "application/json")
	request.Header.Set("User-Agent", "mytoken-version-check")

	response, err := c.client.Do(request)
	if err != nil {
		return "", false
	}
	defer response.Body.Close()
	if response.StatusCode < 200 || response.StatusCode > 299 {
		return "", false
	}

	payload, err := io.ReadAll(io.LimitReader(response.Body, maxResponseBytes+1))
	if err != nil || len(payload) > maxResponseBytes {
		return "", false
	}
	var page struct {
		Results []struct {
			Name string `json:"name"`
		} `json:"results"`
	}
	if err := json.Unmarshal(payload, &page); err != nil {
		return "", false
	}

	latest := ""
	var latestVersion semver
	for _, tag := range page.Results {
		version, ok := parseSemver(tag.Name)
		if !ok {
			continue
		}
		if latest == "" || compareSemver(version, latestVersion) > 0 {
			latest = normalizeTag(tag.Name)
			latestVersion = version
		}
	}
	return latest, latest != ""
}

// dockerHubRepository accepts "namespace/repo" (optionally prefixed with
// docker.io/) and rejects schemes, ports, queries and deeper paths.
func dockerHubRepository(image string) (string, bool) {
	value := strings.TrimSpace(image)
	value = strings.TrimPrefix(value, "https://")
	value = strings.TrimPrefix(value, "http://")
	value = strings.TrimPrefix(value, "docker.io/")
	value = strings.TrimPrefix(value, "index.docker.io/")
	value = strings.Trim(value, "/")
	if value == "" || strings.ContainsAny(value, "?#@ \\\t\r\n") {
		return "", false
	}
	parts := strings.Split(value, "/")
	if len(parts) == 1 {
		parts = []string{"library", parts[0]}
	}
	if len(parts) != 2 {
		return "", false
	}
	for _, part := range parts {
		if part == "" || part == "." || part == ".." {
			return "", false
		}
		for _, ch := range part {
			if !(ch == '-' || ch == '_' || ch == '.' ||
				(ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') ||
				(ch >= '0' && ch <= '9')) {
				return "", false
			}
		}
	}
	return url.PathEscape(parts[0]) + "/" + url.PathEscape(parts[1]), true
}

func normalizeTag(raw string) string {
	tag := strings.TrimSpace(raw)
	if strings.HasPrefix(tag, "v") || strings.HasPrefix(tag, "V") {
		if _, ok := parseSemver(tag[1:]); ok {
			return tag[1:]
		}
	}
	return tag
}

type semver [3]int

// parseSemver accepts release versions only (X.Y.Z with an optional v prefix);
// prerelease and build-metadata tags are ignored by the update reminder.
func parseSemver(raw string) (semver, bool) {
	value := strings.TrimSpace(raw)
	if strings.HasPrefix(value, "v") || strings.HasPrefix(value, "V") {
		value = value[1:]
	}
	if value == "" || strings.ContainsAny(value, "-+") {
		return semver{}, false
	}
	parts := strings.Split(value, ".")
	if len(parts) != 3 {
		return semver{}, false
	}
	var version semver
	for index, part := range parts {
		if part == "" {
			return semver{}, false
		}
		parsed, err := strconv.Atoi(part)
		if err != nil || parsed < 0 {
			return semver{}, false
		}
		version[index] = parsed
	}
	return version, true
}

func compareSemver(left, right semver) int {
	for index := 0; index < 3; index++ {
		switch {
		case left[index] < right[index]:
			return -1
		case left[index] > right[index]:
			return 1
		}
	}
	return 0
}
