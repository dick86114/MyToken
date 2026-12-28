// Command mytoken-server is the MyToken Docker backend. It serves the embedded
// SPA, the REST API and the SSE stream, and owns the local SQLite cache. The
// real scheduler owns every upstream request; read paths only touch SQLite.
package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"log/slog"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"strconv"
	"syscall"
	"time"

	assets "github.com/mytoken/server"
	"github.com/mytoken/server/internal/alerts"
	"github.com/mytoken/server/internal/analytics"
	"github.com/mytoken/server/internal/api"
	"github.com/mytoken/server/internal/config"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/insights"
	"github.com/mytoken/server/internal/llmconfig"
	"github.com/mytoken/server/internal/providers"
	"github.com/mytoken/server/internal/scheduler"
	"github.com/mytoken/server/internal/storage"
	"github.com/mytoken/server/internal/transfer"
	"github.com/mytoken/server/internal/updatecheck"
	"github.com/mytoken/server/internal/web"
)

var version = "dev"

func main() {
	slog.SetDefault(slog.New(slog.NewTextHandler(mtcrypto.NewScrubWriter(os.Stderr), &slog.HandlerOptions{
		Level: slog.LevelInfo,
	})))
	if len(os.Args) > 1 && os.Args[1] == "-healthcheck" {
		os.Exit(runHealthcheck())
	}
	if err := run(); err != nil {
		slog.Error("server exited", "error", mtcrypto.Scrub(err.Error()))
		os.Exit(1)
	}
}

func run() error {
	cfg, err := config.Load()
	if err != nil {
		return err
	}
	slog.Info("starting MyToken server",
		"version", version,
		"port", cfg.Port,
		"dataDir", cfg.DataDir,
		"syncWorkers", cfg.SyncWorkers,
		"refreshCooldownSec", int(cfg.RefreshCooldown/time.Second),
		"allowPrivateUpstream", cfg.AllowPrivateUpstream,
		"metricsEnabled", cfg.MetricsEnabled,
		"metricsPublic", cfg.MetricsPublic,
		"mcpQueryTokenEnabled", cfg.MCPQueryTokenEnabled,
	)
	if cfg.MasterKeyGenerated() {
		slog.Warn("master key was generated; back it up now. The key value is never written to logs.",
			"path", cfg.MasterKeyPath)
	}

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	store, err := storage.Open(ctx, filepath.Join(cfg.DataDir, "mytoken.db"))
	if err != nil {
		return err
	}
	defer store.Close()
	if mode, err := store.JournalMode(ctx); err == nil {
		slog.Info("sqlite ready", "journalMode", mode, "path", filepath.Join(cfg.DataDir, "mytoken.db"))
	}

	cipher, err := mtcrypto.NewCipher(cfg.MasterKey)
	if err != nil {
		return err
	}
	auth, err := api.NewAuth(store, cfg.MasterKey, cfg.AdminPassword, api.WithForceResetPassword(cfg.ForceResetPassword))
	if err != nil {
		return err
	}
	if needsSetup, err := auth.NeedsSetup(context.Background()); err == nil && needsSetup {
		slog.Warn("no accounts exist yet; the first browser visit will request setup")
	}

	registry := providers.NewRegistry()
	if err := providers.RegisterDefaultsWithDependencies(registry, providers.Dependencies{
		AllowPrivateUpstream: cfg.AllowPrivateUpstream,
	}); err != nil {
		return err
	}
	hub := scheduler.NewHub()
	analyticsService, err := analytics.New(analytics.Options{Store: store})
	if err != nil {
		return err
	}
	alertCipher, err := mtcrypto.NewCipherWithInfo(cfg.MasterKey, mtcrypto.AlertConfigKeyInfo)
	if err != nil {
		return err
	}
	alertEngine, err := alerts.New(alerts.Options{
		Store:        store,
		Cipher:       alertCipher,
		Publisher:    hub,
		ETA:          analyticsService,
		AllowPrivate: cfg.AllowPrivateUpstream,
	})
	if err != nil {
		return err
	}
	refreshScheduler, err := scheduler.New(scheduler.Options{
		Store:    store,
		Registry: registry,
		Hub:      hub,
		Decrypt:  cipher.DecryptString,
		Alerts:   alertEngine,
		Workers:  cfg.SyncWorkers,
		Cooldown: cfg.RefreshCooldown,
	})
	if err != nil {
		return err
	}
	transferService := transfer.NewService(store, cipher)

	// AI insights are configured from the web settings page. The environment
	// stays as an optional fallback; the service always exists so enabling the
	// feature from the browser takes effect without a restart.
	llmCipher, err := mtcrypto.NewCipherWithInfo(cfg.MasterKey, mtcrypto.LLMConfigKeyInfo)
	if err != nil {
		return err
	}
	llmSettings, err := llmconfig.New(llmconfig.Options{
		Store:  store,
		Cipher: llmCipher,
		Env:    cfg.LLM,
	})
	if err != nil {
		return err
	}
	insightsService, err := insights.NewService(insights.Options{Timeout: cfg.LLM.Timeout})
	if err != nil {
		return err
	}
	if cfg.LLM.Enabled() {
		slog.Info("AI insights env fallback configured",
			"provider", cfg.LLM.Provider, "model", cfg.LLM.Model,
			"note", "web settings take precedence when saved")
	} else {
		slog.Info("AI insights is not configured; enable it in the web settings page")
	}

	dist, err := fs.Sub(assets.DistFS, "dist")
	if err != nil {
		return fmt.Errorf("open embedded frontend: %w", err)
	}
	server, err := api.New(api.Deps{
		Store:     store,
		Cipher:    cipher,
		Auth:      auth,
		Registry:  registry,
		Scheduler: refreshScheduler,
		Hub:       hub,
		Transfer:  transferService,
		Analytics: analyticsService,
		Alerts:    alertEngine,
		Insights:  insightsService,
		LLMConfig: llmSettings,
		Static:    web.New(dist),
		Version:   version,
		UpdateChecker: updatecheck.New(updatecheck.Options{
			Current: version,
			Image:   cfg.UpdateImage,
		}),
		AllowPrivateUpstream: cfg.AllowPrivateUpstream,
		LANAllowLoopback:     cfg.LANAllowLoopback,
		CookieSecure:         cfg.CookieSecure,
		TrustedProxies:       cfg.TrustedProxies,
		ExtensionOrigins:     cfg.ExtensionOrigins,
		EmbedPolicy: &api.EmbedPolicy{
			Enabled:          cfg.EmbedEnabled,
			RequireToken:     cfg.EmbedRequireToken,
			ForceHideBalance: cfg.EmbedForceHideBalance,
			FrameAncestors:   cfg.EmbedFrameAncestors,
		},
		MetricsEnabled:       cfg.MetricsEnabled,
		MetricsPublic:        cfg.MetricsPublic,
		MCPQueryTokenEnabled: cfg.MCPQueryTokenEnabled,
	})
	if err != nil {
		return err
	}
	if err := refreshScheduler.Start(ctx); err != nil {
		return err
	}
	defer refreshScheduler.Stop(context.Background())

	analyticsService.Start(ctx)
	defer analyticsService.Stop()

	httpServer := &http.Server{
		Addr:              ":" + strconv.Itoa(cfg.Port),
		Handler:           server.Router(),
		ReadHeaderTimeout: 10 * time.Second,
		// ReadTimeout is a coarse upper bound for reading a whole request
		// (including its body). Handlers arm a tighter per-body deadline with
		// http.NewResponseController before reading and backup uploads extend
		// it explicitly. SSE only writes and never reads another body, so this
		// timeout does not cut long-lived streams.
		ReadTimeout: 60 * time.Second,
		IdleTimeout: 120 * time.Second,
		// WriteTimeout is intentionally unset: SSE connections are long-lived.
		// IdleTimeout only covers the gap between requests, so it does not cut an
		// active AI analysis; the handler's own context bounds that (240s).
	}
	serverErrors := make(chan error, 1)
	go func() {
		slog.Info("http server listening", "addr", httpServer.Addr)
		serverErrors <- httpServer.ListenAndServe()
	}()

	select {
	case err := <-serverErrors:
		if !errors.Is(err, http.ErrServerClosed) {
			return err
		}
		return nil
	case <-ctx.Done():
		slog.Info("shutdown signal received")
	}

	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := httpServer.Shutdown(shutdownCtx); err != nil {
		slog.Warn("http shutdown did not complete cleanly", "error", mtcrypto.Scrub(err.Error()))
	}
	return nil
}

// runHealthcheck implements the distroless-compatible `-healthcheck` command.
func runHealthcheck() int {
	port := 8080
	if raw := os.Getenv("PORT"); raw != "" {
		if parsed, err := strconv.Atoi(raw); err == nil && parsed > 0 && parsed <= 65535 {
			port = parsed
		}
	}
	client := &http.Client{Timeout: 3 * time.Second}
	url := fmt.Sprintf("http://127.0.0.1:%d/healthz", port)
	response, err := client.Get(url)
	if err != nil {
		return 1
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		return 1
	}
	var health struct {
		Status string `json:"status"`
	}
	if err := json.NewDecoder(response.Body).Decode(&health); err != nil {
		return 1
	}
	if health.Status != "ok" {
		return 1
	}
	return 0
}
