// Package llm implements the minimal chat-completion clients used by the
// read-only AI insights feature. It supports OpenAI-compatible providers,
// Anthropic Messages and Google Gemini generateContent.
//
// The API key is never logged, returned in an error, or embedded in a URL
// except for Gemini, whose protocol requires it as a query parameter. Errors
// therefore deliberately omit the request URL.
package llm

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"
)

var (
	urlInError      = regexp.MustCompile(`https?://\S+`)
	keyQueryInError = regexp.MustCompile(`(?i)(key=)[^&\s]+`)
)

// Provider identifies one supported chat-completion protocol/preset.
type Provider string

const (
	ProviderOpenAI    Provider = "openai"
	ProviderDeepSeek  Provider = "deepseek"
	ProviderGLM       Provider = "glm"
	ProviderMoonshot  Provider = "moonshot"
	ProviderQwen      Provider = "qwen"
	ProviderAnthropic Provider = "anthropic"
	ProviderGemini    Provider = "gemini"
	ProviderOllama    Provider = "ollama"
	ProviderCustom    Provider = "custom"
)

// Defaults applied when the corresponding environment variable is empty.
const (
	DefaultTimeoutSeconds = 30
	DefaultMaxTokens      = 1500
	MinTimeoutSeconds     = 1
	MaxTimeoutSeconds     = 300
	MinMaxTokens          = 64
	MaxMaxTokens          = 32000
	maxResponseBytes      = 1 << 20
)

// Preset is the built-in base URL and suggested model for a provider.
type Preset struct {
	BaseURL      string
	DefaultModel string
}

var presets = map[Provider]Preset{
	ProviderOpenAI: {
		BaseURL:      "https://api.openai.com/v1",
		DefaultModel: "gpt-4o-mini",
	},
	ProviderDeepSeek: {
		BaseURL:      "https://api.deepseek.com/v1",
		DefaultModel: "deepseek-chat",
	},
	ProviderGLM: {
		BaseURL:      "https://open.bigmodel.cn/api/paas/v4",
		DefaultModel: "glm-4-flash",
	},
	ProviderMoonshot: {
		BaseURL:      "https://api.moonshot.cn/v1",
		DefaultModel: "moonshot-v1-8k",
	},
	ProviderQwen: {
		BaseURL:      "https://dashscope.aliyuncs.com/compatible-mode/v1",
		DefaultModel: "qwen-plus",
	},
	ProviderAnthropic: {
		BaseURL:      "https://api.anthropic.com",
		DefaultModel: "claude-haiku-5-5",
	},
	ProviderGemini: {
		BaseURL:      "https://generativelanguage.googleapis.com",
		DefaultModel: "gemini-2.0-flash",
	},
	ProviderOllama: {
		BaseURL:      "http://host.docker.internal:11434/v1",
		DefaultModel: "llama3.1",
	},
	// Custom has no preset: the operator must set MYTOKEN_LLM_BASE_URL and
	// MYTOKEN_LLM_MODEL explicitly. It speaks the OpenAI-compatible protocol,
	// which covers New API / One API gateways and most self-hosted servers.
	ProviderCustom: {},
}

// SupportedProviders lists the accepted MYTOKEN_LLM_PROVIDER values in a
// stable order for error messages and documentation.
var SupportedProviders = []Provider{
	ProviderOpenAI,
	ProviderDeepSeek,
	ProviderGLM,
	ProviderMoonshot,
	ProviderQwen,
	ProviderAnthropic,
	ProviderGemini,
	ProviderOllama,
	ProviderCustom,
}

// Config is the operator-supplied LLM configuration.
type Config struct {
	Provider  string
	APIKey    string
	Model     string
	BaseURL   string
	Timeout   time.Duration
	MaxTokens int
}

// Enabled reports whether the feature should be active. Ollama is the only
// provider that works without an API key. An empty provider disables the
// feature; a provider with a missing key is treated as unconfigured rather than
// failing server startup.
func (c Config) Enabled() bool {
	if strings.TrimSpace(c.Provider) == "" {
		return false
	}
	return strings.TrimSpace(c.APIKey) != "" || strings.EqualFold(strings.TrimSpace(c.Provider), string(ProviderOllama))
}

// Normalize validates the config and fills preset base URLs, model and timeout
// defaults. An empty provider returns a zero Config without error so the
// feature stays disabled.
func Normalize(c Config) (Config, error) {
	provider := Provider(strings.ToLower(strings.TrimSpace(c.Provider)))
	if provider == "" {
		return Config{}, nil
	}
	preset, ok := presets[provider]
	if !ok {
		names := make([]string, 0, len(SupportedProviders))
		for _, item := range SupportedProviders {
			names = append(names, string(item))
		}
		return Config{}, fmt.Errorf("MYTOKEN_LLM_PROVIDER must be one of %s", strings.Join(names, ", "))
	}

	rawBase := strings.TrimSpace(c.BaseURL)
	baseURL := rawBase
	if baseURL == "" {
		baseURL = preset.BaseURL
	}
	if baseURL == "" {
		return Config{}, errors.New("MYTOKEN_LLM_BASE_URL is required when MYTOKEN_LLM_PROVIDER=custom")
	}
	if err := validateBaseURL(baseURL); err != nil {
		return Config{}, fmt.Errorf("MYTOKEN_LLM_BASE_URL: %w", err)
	}
	baseURL = strings.TrimRight(baseURL, "/")

	model := strings.TrimSpace(c.Model)
	if model == "" {
		model = preset.DefaultModel
	}
	if model == "" {
		return Config{}, errors.New("MYTOKEN_LLM_MODEL is required when MYTOKEN_LLM_PROVIDER=custom")
	}

	timeout := c.Timeout
	if timeout <= 0 {
		timeout = DefaultTimeoutSeconds * time.Second
	}
	if timeout < MinTimeoutSeconds*time.Second || timeout > MaxTimeoutSeconds*time.Second {
		return Config{}, fmt.Errorf("MYTOKEN_LLM_TIMEOUT_SECONDS must be between %d and %d", MinTimeoutSeconds, MaxTimeoutSeconds)
	}

	maxTokens := c.MaxTokens
	if maxTokens == 0 {
		maxTokens = DefaultMaxTokens
	}
	if maxTokens < MinMaxTokens || maxTokens > MaxMaxTokens {
		return Config{}, fmt.Errorf("MYTOKEN_LLM_MAX_TOKENS must be between %d and %d", MinMaxTokens, MaxMaxTokens)
	}

	return Config{
		Provider:  string(provider),
		APIKey:    strings.TrimSpace(c.APIKey),
		Model:     model,
		BaseURL:   baseURL,
		Timeout:   timeout,
		MaxTokens: maxTokens,
	}, nil
}

func validateBaseURL(raw string) error {
	parsed, err := url.Parse(raw)
	if err != nil {
		return errors.New("must be a valid URL")
	}
	if parsed.Scheme != "http" && parsed.Scheme != "https" {
		return errors.New("scheme must be http or https")
	}
	if parsed.Host == "" {
		return errors.New("host is required")
	}
	if parsed.User != nil {
		return errors.New("must not contain userinfo")
	}
	if parsed.RawQuery != "" || parsed.Fragment != "" {
		return errors.New("must not contain a query string or fragment")
	}
	return nil
}

// Client calls one configured provider.
type Client struct {
	provider  Provider
	apiKey    string
	model     string
	baseURL   string
	maxTokens int
	http      *http.Client
	timeout   time.Duration
}

// NewClient builds a client from a normalized config.
func NewClient(config Config) (*Client, error) {
	normalized, err := Normalize(config)
	if err != nil {
		return nil, err
	}
	if normalized.Provider == "" {
		return nil, errors.New("llm: provider is required")
	}
	if !normalized.Enabled() {
		return nil, errors.New("llm: api key is required for this provider")
	}
	return &Client{
		provider:  Provider(normalized.Provider),
		apiKey:    normalized.APIKey,
		model:     normalized.Model,
		baseURL:   normalized.BaseURL,
		maxTokens: normalized.MaxTokens,
		http:      &http.Client{Timeout: normalized.Timeout},
		timeout:   normalized.Timeout,
	}, nil
}

// Provider returns the normalized provider name.
func (c *Client) Provider() string { return string(c.provider) }

// Model returns the configured model name.
func (c *Client) Model() string { return c.model }

// Complete sends one system+user turn and returns the assistant text.
func (c *Client) Complete(ctx context.Context, system, user string) (string, error) {
	ctx, cancel := context.WithTimeout(ctx, c.timeout)
	defer cancel()

	switch c.provider {
	case ProviderAnthropic:
		return c.completeAnthropic(ctx, system, user)
	case ProviderGemini:
		return c.completeGemini(ctx, system, user)
	default:
		return c.completeOpenAICompatible(ctx, system, user)
	}
}

type openAIMessage struct {
	Role    string `json:"role"`
	Content string `json:"content"`
}

type openAIRequest struct {
	Model       string          `json:"model"`
	Messages    []openAIMessage `json:"messages"`
	Temperature float64         `json:"temperature"`
	MaxTokens   int             `json:"max_tokens,omitempty"`
	Stream      bool            `json:"stream"`
}

type openAIResponse struct {
	Choices []struct {
		Message struct {
			Content string `json:"content"`
		} `json:"message"`
	} `json:"choices"`
	Error *struct {
		Message string `json:"message"`
	} `json:"error"`
}

func (c *Client) completeOpenAICompatible(ctx context.Context, system, user string) (string, error) {
	payload := openAIRequest{
		Model: c.model,
		Messages: []openAIMessage{
			{Role: "system", Content: system},
			{Role: "user", Content: user},
		},
		Temperature: 0.2,
		MaxTokens:   c.maxTokens,
	}
	var response openAIResponse
	if err := c.postJSON(ctx, strings.TrimRight(c.baseURL, "/")+"/chat/completions", map[string]string{
		"Authorization": "Bearer " + c.apiKey,
	}, payload, &response); err != nil {
		return "", err
	}
	if response.Error != nil && response.Error.Message != "" {
		return "", c.sanitizedError(0, response.Error.Message)
	}
	if len(response.Choices) == 0 {
		return "", errors.New("llm: provider returned no choices")
	}
	content := strings.TrimSpace(response.Choices[0].Message.Content)
	if content == "" {
		return "", errors.New("llm: provider returned empty content")
	}
	return content, nil
}

type anthropicRequest struct {
	Model       string          `json:"model"`
	MaxTokens   int             `json:"max_tokens"`
	System      string          `json:"system"`
	Messages    []openAIMessage `json:"messages"`
	Temperature float64         `json:"temperature"`
}

type anthropicResponse struct {
	Content []struct {
		Type string `json:"type"`
		Text string `json:"text"`
	} `json:"content"`
	Error *struct {
		Message string `json:"message"`
	} `json:"error"`
}

func (c *Client) completeAnthropic(ctx context.Context, system, user string) (string, error) {
	payload := anthropicRequest{
		Model:       c.model,
		MaxTokens:   c.maxTokens,
		System:      system,
		Messages:    []openAIMessage{{Role: "user", Content: user}},
		Temperature: 0.2,
	}
	var response anthropicResponse
	if err := c.postJSON(ctx, strings.TrimRight(c.baseURL, "/")+"/v1/messages", map[string]string{
		"x-api-key":         c.apiKey,
		"anthropic-version": "2023-06-01",
	}, payload, &response); err != nil {
		return "", err
	}
	if response.Error != nil && response.Error.Message != "" {
		return "", c.sanitizedError(0, response.Error.Message)
	}
	var builder strings.Builder
	for _, part := range response.Content {
		if part.Type == "" || part.Type == "text" {
			builder.WriteString(part.Text)
		}
	}
	content := strings.TrimSpace(builder.String())
	if content == "" {
		return "", errors.New("llm: provider returned empty content")
	}
	return content, nil
}

type geminiPart struct {
	Text string `json:"text"`
}

type geminiContent struct {
	Role  string       `json:"role,omitempty"`
	Parts []geminiPart `json:"parts"`
}

type geminiRequest struct {
	SystemInstruction *geminiContent  `json:"systemInstruction,omitempty"`
	Contents          []geminiContent `json:"contents"`
	GenerationConfig  struct {
		Temperature     float64 `json:"temperature"`
		MaxOutputTokens int     `json:"maxOutputTokens"`
	} `json:"generationConfig"`
}

type geminiResponse struct {
	Candidates []struct {
		Content struct {
			Parts []geminiPart `json:"parts"`
		} `json:"content"`
	} `json:"candidates"`
	Error *struct {
		Message string `json:"message"`
	} `json:"error"`
}

func (c *Client) completeGemini(ctx context.Context, system, user string) (string, error) {
	payload := geminiRequest{
		SystemInstruction: &geminiContent{Parts: []geminiPart{{Text: system}}},
		Contents:          []geminiContent{{Role: "user", Parts: []geminiPart{{Text: user}}}},
	}
	payload.GenerationConfig.Temperature = 0.2
	payload.GenerationConfig.MaxOutputTokens = c.maxTokens

	endpoint := fmt.Sprintf("%s/v1beta/models/%s:generateContent?key=%s",
		strings.TrimRight(c.baseURL, "/"),
		url.PathEscape(c.model),
		url.QueryEscape(c.apiKey),
	)
	var response geminiResponse
	if err := c.postJSON(ctx, endpoint, nil, payload, &response); err != nil {
		return "", err
	}
	if response.Error != nil && response.Error.Message != "" {
		return "", c.sanitizedError(0, response.Error.Message)
	}
	var builder strings.Builder
	if len(response.Candidates) > 0 {
		for _, part := range response.Candidates[0].Content.Parts {
			builder.WriteString(part.Text)
		}
	}
	content := strings.TrimSpace(builder.String())
	if content == "" {
		return "", errors.New("llm: provider returned empty content")
	}
	return content, nil
}

func (c *Client) postJSON(ctx context.Context, endpoint string, headers map[string]string, payload, destination any) error {
	body, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("llm: encode request: %w", err)
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		// Do not wrap the underlying error: net/url includes the full URL, which
		// carries the Gemini key.
		return errors.New("llm: could not build request")
	}
	request.Header.Set("Content-Type", "application/json")
	request.Header.Set("Accept", "application/json")
	for key, value := range headers {
		request.Header.Set(key, value)
	}

	response, err := c.http.Do(request)
	if err != nil {
		return c.sanitizedError(0, err.Error())
	}
	defer response.Body.Close()

	limited := io.LimitReader(response.Body, maxResponseBytes)
	raw, readErr := io.ReadAll(limited)
	if readErr != nil {
		return errors.New("llm: could not read provider response")
	}
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return c.sanitizedError(response.StatusCode, extractProviderMessage(raw))
	}
	if err := json.Unmarshal(raw, destination); err != nil {
		return errors.New("llm: provider returned invalid JSON")
	}
	return nil
}

// extractProviderMessage pulls a human-readable error message without assuming
// one provider's error envelope.
func extractProviderMessage(raw []byte) string {
	var envelope struct {
		Error struct {
			Message string `json:"message"`
		} `json:"error"`
		Message string `json:"message"`
	}
	if err := json.Unmarshal(raw, &envelope); err == nil {
		if envelope.Error.Message != "" {
			return envelope.Error.Message
		}
		if envelope.Message != "" {
			return envelope.Message
		}
	}
	return ""
}

// sanitizedError strips the API key and URL-shaped content from provider text
// and bounds its length before it can reach a log line or the HTTP response.
func (c *Client) sanitizedError(status int, message string) error {
	message = strings.ReplaceAll(message, c.apiKey, "[redacted]")
	message = urlInError.ReplaceAllString(message, "[url]")
	message = keyQueryInError.ReplaceAllString(message, "${1}[redacted]")
	message = strings.Join(strings.Fields(message), " ")
	if len(message) > 240 {
		message = message[:240] + "…"
	}
	switch {
	case status > 0 && message != "":
		return fmt.Errorf("llm: provider returned HTTP %d: %s", status, message)
	case status > 0:
		return fmt.Errorf("llm: provider returned HTTP %d", status)
	case message != "":
		return fmt.Errorf("llm: %s", message)
	default:
		return errors.New("llm: request failed")
	}
}
