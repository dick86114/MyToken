package updatecheck

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"
)

func tagServer(t *testing.T, names []string, calls *atomic.Int32) *httptest.Server {
	t.Helper()
	return httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if calls != nil {
			calls.Add(1)
		}
		if r.URL.Path != "/v2/repositories/dick86114/mytoken/tags" {
			t.Errorf("unexpected Docker Hub path %q", r.URL.Path)
			http.NotFound(w, r)
			return
		}
		results := make([]map[string]string, 0, len(names))
		for _, name := range names {
			results = append(results, map[string]string{"name": name})
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(map[string]any{"results": results})
	}))
}

func TestCheckPicksNewestStableTagAndCachesForAnHour(t *testing.T) {
	var calls atomic.Int32
	server := tagServer(t, []string{
		"latest", "dev", "0.0.6", "0.0.7", "0.0.8-rc.1", "v0.0.10", "0.0.9", "1.0.0+build",
	}, &calls)
	defer server.Close()

	now := time.Date(2026, 12, 2, 12, 0, 0, 0, time.UTC)
	checker := New(Options{
		Current: "0.0.6",
		Image:   DefaultImage,
		APIBase: server.URL,
		Client:  server.Client(),
		Now:     func() time.Time { return now },
	})

	first := checker.Check(context.Background())
	if first.Latest == nil || *first.Latest != "0.0.10" {
		t.Fatalf("latest = %v, want 0.0.10", first.Latest)
	}
	if !first.UpdateAvailable {
		t.Fatal("expected an update for 0.0.6 -> 0.0.10")
	}
	if first.Current != "0.0.6" || first.Image != DefaultImage {
		t.Fatalf("result = %+v", first)
	}

	now = now.Add(30 * time.Minute)
	if cached := checker.Check(context.Background()); cached.Latest == nil || *cached.Latest != "0.0.10" {
		t.Fatalf("cached result = %+v", cached)
	}
	if calls.Load() != 1 {
		t.Fatalf("Docker Hub calls after 30m = %d, want 1", calls.Load())
	}

	now = now.Add(31 * time.Minute)
	_ = checker.Check(context.Background())
	if calls.Load() != 2 {
		t.Fatalf("Docker Hub calls after 61m = %d, want 2", calls.Load())
	}
}

func TestCheckDoesNotOfferDowngradeOrPrereleaseCurrent(t *testing.T) {
	var calls atomic.Int32
	server := tagServer(t, []string{"0.0.9", "0.0.10"}, &calls)
	defer server.Close()

	checker := New(Options{
		Current: "0.0.10",
		Image:   DefaultImage,
		APIBase: server.URL,
		Client:  server.Client(),
	})
	result := checker.Check(context.Background())
	if result.UpdateAvailable {
		t.Fatalf("current 0.0.10 reported an update: %+v", result)
	}
	if result.Latest == nil || *result.Latest != "0.0.10" {
		t.Fatalf("latest = %v, want 0.0.10", result.Latest)
	}

	prerelease := New(Options{
		Current: "0.0.11-rc.1",
		Image:   DefaultImage,
		APIBase: server.URL,
		Client:  server.Client(),
	})
	result = prerelease.Check(context.Background())
	if result.UpdateAvailable || result.Latest != nil {
		t.Fatalf("prerelease current produced a reminder: %+v", result)
	}
}

func TestCheckFailuresAreSilent(t *testing.T) {
	t.Run("http error", func(t *testing.T) {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			http.Error(w, "boom", http.StatusBadGateway)
		}))
		defer server.Close()
		checker := New(Options{Current: "0.0.6", Image: DefaultImage, APIBase: server.URL, Client: server.Client()})
		result := checker.Check(context.Background())
		if result.Latest != nil || result.UpdateAvailable {
			t.Fatalf("http failure produced a reminder: %+v", result)
		}
	})

	t.Run("invalid json", func(t *testing.T) {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			_, _ = w.Write([]byte("<html>not json</html>"))
		}))
		defer server.Close()
		checker := New(Options{Current: "0.0.6", Image: DefaultImage, APIBase: server.URL, Client: server.Client()})
		result := checker.Check(context.Background())
		if result.Latest != nil || result.UpdateAvailable {
			t.Fatalf("invalid json produced a reminder: %+v", result)
		}
	})

	t.Run("timeout", func(t *testing.T) {
		server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			time.Sleep(300 * time.Millisecond)
			_, _ = w.Write([]byte(`{"results":[]}`))
		}))
		defer server.Close()
		checker := New(Options{
			Current: "0.0.6",
			Image:   DefaultImage,
			APIBase: server.URL,
			Client:  server.Client(),
			Timeout: 20 * time.Millisecond,
		})
		started := time.Now()
		result := checker.Check(context.Background())
		if elapsed := time.Since(started); elapsed > 200*time.Millisecond {
			t.Fatalf("timeout took %v, want a silent early return", elapsed)
		}
		if result.Latest != nil || result.UpdateAvailable {
			t.Fatalf("timeout produced a reminder: %+v", result)
		}
	})
}

func TestDockerHubRepositoryValidation(t *testing.T) {
	valid := map[string]string{
		"dick86114/mytoken":           "dick86114/mytoken",
		"docker.io/dick86114/mytoken": "dick86114/mytoken",
		"mytoken":                     "library/mytoken",
	}
	for input, want := range valid {
		got, ok := dockerHubRepository(input)
		if !ok || got != want {
			t.Fatalf("dockerHubRepository(%q) = %q, %v; want %q", input, got, ok, want)
		}
	}
	for _, input := range []string{
		"",
		"https://ghcr.io/a/b",
		"ghcr.io/a/b",
		"a/b/c",
		"a/b?x=1",
		"a/b c",
		"a/../b",
	} {
		if got, ok := dockerHubRepository(input); ok {
			t.Fatalf("dockerHubRepository(%q) = %q, want rejection", input, got)
		}
	}
}

func TestSemverComparison(t *testing.T) {
	cases := []struct {
		left, right string
		want        int
	}{
		{"1.2.3", "1.2.3", 0},
		{"1.2.3", "1.2.4", -1},
		{"1.2.10", "1.2.9", 1},
		{"v2.0.0", "1.99.99", 1},
		{"0.0.9", "0.0.10", -1},
	}
	for _, testCase := range cases {
		left, leftOK := parseSemver(testCase.left)
		right, rightOK := parseSemver(testCase.right)
		if !leftOK || !rightOK {
			t.Fatalf("parse %q/%q failed", testCase.left, testCase.right)
		}
		if got := compareSemver(left, right); got != testCase.want {
			t.Fatalf("compareSemver(%s, %s) = %d, want %d", testCase.left, testCase.right, got, testCase.want)
		}
	}
	for _, raw := range []string{"", "1.2", "1.2.3.4", "1.2.3-rc.1", "1.2.3+build", "v", "a.b.c", "-1.2.3"} {
		if _, ok := parseSemver(raw); ok {
			t.Fatalf("parseSemver(%q) accepted an invalid release", raw)
		}
	}
}
