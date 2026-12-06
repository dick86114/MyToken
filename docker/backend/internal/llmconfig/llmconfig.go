// Package llmconfig persists and resolves the AI insights model configuration
// edited from the web settings page. The API key is sealed with a purpose-bound
// AES-256-GCM cipher before it reaches SQLite; only a mask is ever returned.
//
// Resolution order is: a configuration saved from the web (database) wins over
// the process environment. A saved row is authoritative even when its master
// switch is off, so turning AI analysis off in the UI always takes effect.
package llmconfig

import (
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"strings"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/llm"
	"github.com/mytoken/server/internal/storage"
)

const (
	// SettingConfigKey stores the non-secret configuration as JSON.
	SettingConfigKey = "llm.config"
	// SettingAPIKeyKey stores the base64 AES-GCM envelope of the API key.
	SettingAPIKeyKey = "llm.api_key"

	// DefaultTestTimeout bounds the "test connection" model call.
	DefaultTestTimeout = 20 * time.Second
)

// ValidationError marks a request the caller should reject with 400.
type ValidationError struct {
	Message string
}

func (e ValidationError) Error() string { return e.Message }

func invalid(message string) error { return ValidationError{Message: message} }

// Options assembles the resolver. Store and Cipher are required.
type Options struct {
	Store  *storage.Store
	Cipher *mtcrypto.Cipher
	// Env is the optional environment fallback, already normalized by config.
	Env llm.Config
	Now func() time.Time
}

// Service reads, validates and persists the web-configured LLM settings.
type Service struct {
	store  *storage.Store
	cipher *mtcrypto.Cipher
	env    llm.Config
	now    func() time.Time
}

// New validates dependencies.
func New(options Options) (*Service, error) {
	switch {
	case options.Store == nil:
		return nil, errors.New("llmconfig: store is required")
	case options.Cipher == nil:
		return nil, errors.New("llmconfig: cipher is required")
	}
	now := options.Now
	if now == nil {
		now = time.Now
	}
	return &Service{
		store:  options.Store,
		cipher: options.Cipher,
		env:    options.Env,
		now:    now,
	}, nil
}

// Input is the save/test payload. An empty APIKey keeps the stored key.
type Input struct {
	Enabled  bool
	Provider string
	BaseURL  string
	Model    string
	APIKey   string
}

// View is the browser-facing shape. APIKeyMasked is empty when no key is stored.
type View struct {
	Enabled      bool   `json:"enabled"`
	Provider     string `json:"provider"`
	BaseURL      string `json:"baseUrl"`
	Model        string `json:"model"`
	APIKeyMasked string `json:"apiKeyMasked"`
	Source       string `json:"source"` // db | env | none
}

// TestResult reports the outcome of a minimal model call. Code is a
// machine-readable failure class (llm_invalid_model, llm_unauthorized, ...)
// and is empty on success.
type TestResult struct {
	OK      bool   `json:"ok"`
	Code    string `json:"code,omitempty"`
	Message string `json:"message"`
}

type storedConfig struct {
	Enabled      bool   `json:"enabled"`
	Provider     string `json:"provider"`
	BaseURL      string `json:"baseUrl"`
	Model        string `json:"model"`
	APIKeyMasked string `json:"apiKeyMasked,omitempty"`
	UpdatedAt    int64  `json:"updatedAt"`
}

func (s *Service) loadStored(ctx context.Context) (storedConfig, bool, error) {
	var stored storedConfig
	exists, err := s.store.GetJSON(ctx, SettingConfigKey, &stored)
	if err != nil {
		return storedConfig{}, false, err
	}
	return stored, exists, nil
}

func (s *Service) loadKeyEnvelope(ctx context.Context) (string, bool, error) {
	raw, exists, err := s.store.GetSetting(ctx, SettingAPIKeyKey)
	if err != nil || !exists {
		return "", false, err
	}
	return strings.TrimSpace(raw), true, nil
}

func (s *Service) decryptKey(ctx context.Context) (string, bool, error) {
	encoded, exists, err := s.loadKeyEnvelope(ctx)
	if err != nil || !exists || encoded == "" {
		return "", false, err
	}
	envelope, err := base64.StdEncoding.DecodeString(encoded)
	if err != nil {
		return "", false, errors.New("stored API key is corrupted")
	}
	plain, err := s.cipher.DecryptString(envelope)
	if err != nil {
		return "", false, errors.New("stored API key could not be decrypted")
	}
	return plain, true, nil
}

func (s *Service) configFromStored(ctx context.Context, stored storedConfig) (llm.Config, error) {
	key, _, err := s.decryptKey(ctx)
	if err != nil {
		return llm.Config{}, err
	}
	return llm.Normalize(llm.Config{
		Provider: stored.Provider,
		BaseURL:  stored.BaseURL,
		Model:    stored.Model,
		APIKey:   key,
	})
}

// View returns the saved configuration, or the environment fallback shape when
// nothing has been saved yet.
func (s *Service) View(ctx context.Context) (View, error) {
	stored, exists, err := s.loadStored(ctx)
	if err != nil {
		return View{}, err
	}
	if exists {
		return View{
			Enabled:      stored.Enabled,
			Provider:     stored.Provider,
			BaseURL:      stored.BaseURL,
			Model:        stored.Model,
			APIKeyMasked: stored.APIKeyMasked,
			Source:       "db",
		}, nil
	}
	if s.env.Enabled() {
		return View{
			Enabled:      true,
			Provider:     s.env.Provider,
			BaseURL:      s.env.BaseURL,
			Model:        s.env.Model,
			APIKeyMasked: mtcrypto.MaskSecret(s.env.APIKey),
			Source:       "env",
		}, nil
	}
	return View{Source: "none"}, nil
}

// Resolve returns the effective configuration and its source. A zero Config
// with source "db"/"env"/"none" means AI analysis is not configured (disabled,
// incomplete or missing a key).
func (s *Service) Resolve(ctx context.Context) (llm.Config, string, error) {
	stored, exists, err := s.loadStored(ctx)
	if err != nil {
		return llm.Config{}, "none", err
	}
	if exists {
		if !stored.Enabled {
			return llm.Config{}, "db", nil
		}
		config, configErr := s.configFromStored(ctx, stored)
		if configErr != nil || !config.Enabled() {
			// A stored row is authoritative; an incomplete or undecryptable one
			// leaves the feature off rather than silently using the env fallback.
			return llm.Config{}, "db", nil
		}
		return config, "db", nil
	}
	if s.env.Enabled() {
		return s.env, "env", nil
	}
	return llm.Config{}, "none", nil
}

// Save validates and persists the configuration. A blank input.APIKey keeps the
// stored key; the key is never written in plaintext or logged.
func (s *Service) Save(ctx context.Context, input Input) (View, error) {
	normalized, err := normalizeInput(input)
	if err != nil {
		return View{}, err
	}

	existing, exists, err := s.loadStored(ctx)
	if err != nil {
		return View{}, err
	}
	envelope, hasEnvelope, err := s.loadKeyEnvelope(ctx)
	if err != nil {
		return View{}, err
	}

	masked := existing.APIKeyMasked
	newEnvelope := ""
	switch {
	case strings.TrimSpace(input.APIKey) != "":
		key := strings.TrimSpace(input.APIKey)
		encrypted, encryptErr := s.cipher.EncryptString(key)
		if encryptErr != nil {
			return View{}, fmt.Errorf("encrypt API key: %w", encryptErr)
		}
		newEnvelope = base64.StdEncoding.EncodeToString(encrypted)
		masked = mtcrypto.MaskSecret(key)
	case exists && hasEnvelope:
		// Keep the sealed value untouched; only the non-secret fields change.
		newEnvelope = envelope
	case s.env.Enabled() && strings.TrimSpace(s.env.APIKey) != "":
		// First save after running on the env fallback: adopt that key so a blank
		// field really does mean "keep the current key".
		key := strings.TrimSpace(s.env.APIKey)
		encrypted, encryptErr := s.cipher.EncryptString(key)
		if encryptErr != nil {
			return View{}, fmt.Errorf("encrypt API key: %w", encryptErr)
		}
		newEnvelope = base64.StdEncoding.EncodeToString(encrypted)
		masked = mtcrypto.MaskSecret(key)
	}

	stored := storedConfig{
		Enabled:      input.Enabled,
		Provider:     normalized.Provider,
		BaseURL:      normalized.BaseURL,
		Model:        normalized.Model,
		APIKeyMasked: masked,
		UpdatedAt:    s.now().Unix(),
	}

	err = s.store.WithTx(ctx, func(tx *storage.Tx) error {
		if err := tx.SetJSON(ctx, SettingConfigKey, stored); err != nil {
			return err
		}
		if newEnvelope != "" {
			return tx.SetSetting(ctx, SettingAPIKeyKey, newEnvelope)
		}
		return nil
	})
	if err != nil {
		return View{}, fmt.Errorf("save LLM settings: %w", err)
	}

	return View{
		Enabled:      stored.Enabled,
		Provider:     stored.Provider,
		BaseURL:      stored.BaseURL,
		Model:        stored.Model,
		APIKeyMasked: stored.APIKeyMasked,
		Source:       "db",
	}, nil
}

// Test performs one minimal model call with the supplied values. A blank
// input.APIKey falls back to the stored key so editing the model alone can be
// tested without re-entering the secret. Validation errors are returned as
// ValidationError; provider failures come back as OK=false with a scrubbed
// message.
func (s *Service) Test(ctx context.Context, input Input) (TestResult, error) {
	normalized, err := normalizeInput(input)
	if err != nil {
		return TestResult{}, err
	}
	key := strings.TrimSpace(input.APIKey)
	if key == "" {
		storedKey, _, keyErr := s.decryptKey(ctx)
		if keyErr != nil {
			return TestResult{OK: false, Message: "已保存的 API Key 无法读取，请重新填写"}, nil
		}
		key = storedKey
	}
	if key == "" && s.env.Enabled() {
		// No web-saved key yet: test with the env fallback the page is showing.
		key = strings.TrimSpace(s.env.APIKey)
	}
	config, err := llm.Normalize(llm.Config{
		Provider:  normalized.Provider,
		BaseURL:   normalized.BaseURL,
		Model:     normalized.Model,
		APIKey:    key,
		Timeout:   DefaultTestTimeout,
		MaxTokens: llm.TestMaxTokens,
	})
	if err != nil {
		return TestResult{}, ValidationError{Message: err.Error()}
	}
	client, err := llm.NewClient(config)
	if err != nil {
		return TestResult{OK: false, Message: mtcrypto.Scrub(err.Error())}, nil
	}
	if _, err := client.Complete(ctx,
		"You are a connectivity test. Reply with the single word OK.",
		"OK",
	); err != nil {
		kind, classified := llm.KindOf(err)
		if !classified {
			return TestResult{OK: false, Message: mtcrypto.Scrub(err.Error())}, nil
		}
		message := llm.UserMessage(err)
		if message == "" {
			message = mtcrypto.Scrub(err.Error())
		}
		return TestResult{OK: false, Code: string(kind), Message: message}, nil
	}
	return TestResult{OK: true, Message: "连接成功，模型已响应"}, nil
}

func normalizeInput(input Input) (llm.Config, error) {
	provider := strings.ToLower(strings.TrimSpace(input.Provider))
	if provider == "" {
		return llm.Config{}, invalid("请选择供应商")
	}
	config, err := llm.Normalize(llm.Config{
		Provider: provider,
		BaseURL:  input.BaseURL,
		Model:    input.Model,
	})
	if err != nil {
		return llm.Config{}, ValidationError{Message: err.Error()}
	}
	return config, nil
}
