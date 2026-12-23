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
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"github.com/mytoken/server/internal/netguard"
)

var (
	urlInError      = regexp.MustCompile(`https?://\S+`)
	keyQueryInError = regexp.MustCompile(`(?i)(key=)[^&\s]+`)
)

// ErrorKind is the machine-readable classification of a failed model call. The
// API forwards it verbatim so the web panel can show a reason per case.
type ErrorKind string

const (
	KindInvalidModel    ErrorKind = "llm_invalid_model"
	KindUnauthorized    ErrorKind = "llm_unauthorized"
	KindRateLimited     ErrorKind = "llm_rate_limited"
	KindUnreachable     ErrorKind = "llm_unreachable"
	KindTimeout         ErrorKind = "llm_timeout"
	KindInvalidResponse ErrorKind = "llm_invalid_response"
	KindUnavailable     ErrorKind = "llm_unavailable"
)

// Error is a classified model-call failure. Message is already scrubbed of the
// API key and URL-shaped content, so it is safe to return over HTTP and to log.
type Error struct {
	Kind       ErrorKind
	StatusCode int
	Message    string
}

func (e *Error) Error() string {
	if e.StatusCode > 0 {
		return fmt.Sprintf("llm: %s (HTTP %d)", e.Message, e.StatusCode)
	}
	return "llm: " + e.Message
}

// KindOf reports the classified kind of a failed call.
func KindOf(err error) (ErrorKind, bool) {
	var llmErr *Error
	if errors.As(err, &llmErr) {
		return llmErr.Kind, true
	}
	return "", false
}

// UserMessage returns the sanitized, user-facing failure text. It is empty for
// errors this package did not classify.
func UserMessage(err error) string {
	var llmErr *Error
	if errors.As(err, &llmErr) {
		return llmErr.Message
	}
	return ""
}

// Provider identifies one supported chat-completion protocol/preset.
type Provider string

const (
	ProviderOpenAI     Provider = "openai"
	ProviderDeepSeek   Provider = "deepseek"
	ProviderGLM        Provider = "glm"
	ProviderXiaomi     Provider = "xiaomi"
	ProviderVolcengine Provider = "volcengine"
	ProviderNewAPI     Provider = "newapi"
	ProviderMoonshot   Provider = "moonshot"
	ProviderQwen       Provider = "qwen"
	ProviderAnthropic  Provider = "anthropic"
	ProviderGemini     Provider = "gemini"
	ProviderOllama     Provider = "ollama"
	ProviderCustom     Provider = "custom"
)

// Usage is the normalized token accounting of one model reply. Providers name
// the same counters differently; the client maps them to these three fields.
type Usage struct {
	InputTokens  int `json:"inputTokens"`
	OutputTokens int `json:"outputTokens"`
	TotalTokens  int `json:"totalTokens"`
}

// Completion is one finished model reply together with its accounting. It is
// returned by CompleteWithStats; Complete stays as the text-only compatibility
// wrapper used by callers that do not need token counts.
type Completion struct {
	Text     string
	Usage    Usage
	Duration time.Duration
}

// Defaults applied when the corresponding environment variable is empty.
const (
	// DefaultTimeoutSeconds is the per-request model-call timeout. It must be
	// generous enough for a thinking model (glm-5.3-flash and similar) to spend
	// tokens on reasoning_content and still emit the final answer. The web
	// settings path uses the same value; the env fallback reads
	// MYTOKEN_LLM_TIMEOUT_SECONDS.
	DefaultTimeoutSeconds = 120
	DefaultTimeout        = DefaultTimeoutSeconds * time.Second
	// DefaultMaxTokens leaves room for the analysis JSON plus the reasoning
	// tokens of thinking models (glm-5.3, deepseek-reasoner, ...). It applies to
	// both the web-configured path and the environment fallback.
	DefaultMaxTokens = 4096
	// TestMaxTokens is the output budget of the "test connection" call. It must
	// stay well above a single-word reply so a thinking model can answer after
	// spending tokens on its reasoning.
	TestMaxTokens     = 1024
	MinTimeoutSeconds = 1
	MaxTimeoutSeconds = 300
	MinMaxTokens      = 64
	MaxMaxTokens      = 32000
	maxResponseBytes  = 1 << 20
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
		BaseURL: "https://open.bigmodel.cn/api/paas/v4",
		// No default model: plans differ (for example, a GLM Coding Plan may not
		// include general-purpose models and would bill them separately), so the
		// operator must fetch the list for the current key or enter a plan model.
	},
	ProviderXiaomi: {
		BaseURL: "https://api.xiaomimimo.com/v1",
		// No default model: Xiaomi MiMo model names change with the plan. The
		// token-plan variant uses https://token-plan-cn.xiaomimimo.com/v1, which
		// the operator enters as a custom Base URL.
	},
	ProviderVolcengine: {
		BaseURL: "https://ark.cn-beijing.volces.com/api/v3",
		// Ark calls generally use an endpoint id (ep-...) that only the account
		// knows, so there is nothing safe to prefill.
	},
	ProviderNewAPI: {
		// No preset Base URL: a New API / One API gateway lives at a deployment
		// specific address and speaks the OpenAI-compatible protocol.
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
	ProviderDeepSeek,
	ProviderGLM,
	ProviderXiaomi,
	ProviderVolcengine,
	ProviderNewAPI,
	ProviderOpenAI,
	ProviderAnthropic,
	ProviderGemini,
	ProviderMoonshot,
	ProviderQwen,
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
		return Config{}, fmt.Errorf("provider must be one of %s", strings.Join(names, ", "))
	}

	rawBase := strings.TrimSpace(c.BaseURL)
	baseURL := rawBase
	if baseURL == "" {
		baseURL = preset.BaseURL
	}
	if baseURL == "" {
		return Config{}, fmt.Errorf("baseUrl is required when provider=%s", provider)
	}
	if err := validateBaseURL(baseURL); err != nil {
		return Config{}, fmt.Errorf("baseUrl: %w", err)
	}
	baseURL = strings.TrimRight(baseURL, "/")

	model := strings.TrimSpace(c.Model)
	if model == "" {
		model = preset.DefaultModel
	}
	if model == "" {
		return Config{}, errors.New("请填写或获取模型（点击「获取可用模型」用当前 Key 查询）")
	}

	timeout := c.Timeout
	if timeout <= 0 {
		timeout = DefaultTimeout
	}
	if timeout < MinTimeoutSeconds*time.Second || timeout > MaxTimeoutSeconds*time.Second {
		return Config{}, fmt.Errorf("timeout must be between %d and %d seconds", MinTimeoutSeconds, MaxTimeoutSeconds)
	}

	maxTokens := c.MaxTokens
	if maxTokens == 0 {
		maxTokens = DefaultMaxTokens
	}
	if maxTokens < MinMaxTokens || maxTokens > MaxMaxTokens {
		return Config{}, fmt.Errorf("maxTokens must be between %d and %d", MinMaxTokens, MaxMaxTokens)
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
	// Cloud metadata and link-local addresses are rejected unconditionally.
	// Loopback, RFC1918 and host.docker.internal stay allowed so self-hosted
	// Ollama / LAN model servers keep working regardless of
	// MYTOKEN_ALLOW_PRIVATE_UPSTREAM.
	if err := netguard.ValidateHostLiteral(parsed.Hostname(), true); err != nil {
		return err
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
		http:      netguard.NewHTTPClient(true, normalized.Timeout, false),
		timeout:   normalized.Timeout,
	}, nil
}

// Provider returns the normalized provider name.
func (c *Client) Provider() string { return string(c.provider) }

// Model returns the configured model name.
func (c *Client) Model() string { return c.model }

// Timeout returns the per-request model-call timeout. Callers that impose an
// overall deadline (the insights service) use it to bound their total budget.
func (c *Client) Timeout() time.Duration { return c.timeout }

// Complete sends one system+user turn and returns the assistant text.
//
// The timeout is applied per HTTP request inside postJSON, not to the whole
// call: a thinking model may need one retry with a larger max_tokens, and each
// attempt gets its own full budget. Callers that need an overall cap (the
// insights service) pass a context with a deadline.
func (c *Client) Complete(ctx context.Context, system, user string) (string, error) {
	completion, err := c.CompleteWithStats(ctx, system, user)
	return completion.Text, err
}

// CompleteWithStats is Complete plus the token usage reported by the provider
// and the wall-clock duration of every attempt, including an internal retry
// after an exhausted thinking budget. On failure the partial accounting is
// still returned so a caller may log it, but callers normally discard it.
func (c *Client) CompleteWithStats(ctx context.Context, system, user string) (Completion, error) {
	started := time.Now()
	var (
		text  string
		usage Usage
		err   error
	)
	switch c.provider {
	case ProviderAnthropic:
		text, usage, err = c.completeAnthropic(ctx, system, user)
	case ProviderGemini:
		text, usage, err = c.completeGemini(ctx, system, user)
	default:
		text, usage, err = c.completeOpenAICompatible(ctx, system, user)
	}
	return Completion{Text: text, Usage: usage, Duration: time.Since(started)}, err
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

type openAIUsage struct {
	PromptTokens     int `json:"prompt_tokens"`
	CompletionTokens int `json:"completion_tokens"`
	TotalTokens      int `json:"total_tokens"`
}

type openAIResponse struct {
	Choices []struct {
		Message struct {
			Content string `json:"content"`
			// reasoning_content carries the visible thinking trace of models such
			// as glm-5.3 or deepseek-reasoner. It is not the final answer, but a
			// non-empty value alongside empty content means the output limit was
			// consumed by thinking.
			ReasoningContent string `json:"reasoning_content"`
		} `json:"message"`
		FinishReason string `json:"finish_reason"`
	} `json:"choices"`
	Usage *openAIUsage `json:"usage"`
	Error *struct {
		Message string `json:"message"`
	} `json:"error"`
}

func (c *Client) completeOpenAICompatible(ctx context.Context, system, user string) (string, Usage, error) {
	maxTokens := c.maxTokens
	retried := false
	total := Usage{}
	for {
		payload := openAIRequest{
			Model: c.model,
			Messages: []openAIMessage{
				{Role: "system", Content: system},
				{Role: "user", Content: user},
			},
			Temperature: 0.2,
			MaxTokens:   maxTokens,
		}
		// No thinking parameter is ever sent: glm-5.3 rejects
		// thinking.type=disabled with HTTP 400 and enabling thinking for other
		// GLM models (glm-4.5/4.6) changes their behavior, which is not wanted
		// here. The retry below handles an exhausted thinking budget instead.
		var response openAIResponse
		if err := c.postJSON(ctx, strings.TrimRight(c.baseURL, "/")+"/chat/completions", map[string]string{
			"Authorization": "Bearer " + c.apiKey,
		}, payload, &response); err != nil {
			return "", total, err
		}
		total = addUsage(total, usageFromOpenAI(response.Usage))
		if response.Error != nil && response.Error.Message != "" {
			return "", total, c.upstreamError(0, providerErrorDetail{Message: response.Error.Message})
		}
		if len(response.Choices) == 0 {
			return "", total, c.emptyContentError()
		}
		choice := response.Choices[0]
		content := strings.TrimSpace(choice.Message.Content)
		if content != "" {
			return content, total, nil
		}

		// Empty content with a truncated reply or a non-empty reasoning trace:
		// the model spent its whole budget thinking and never produced the final
		// answer. Retry once with a larger budget instead of blaming the model
		// name.
		if choice.FinishReason == "length" || strings.TrimSpace(choice.Message.ReasoningContent) != "" {
			retryTokens := maxTokens * 2
			if retryTokens > MaxMaxTokens {
				retryTokens = MaxMaxTokens
			}
			if !retried && retryTokens > maxTokens {
				retried = true
				maxTokens = retryTokens
				continue
			}
			return "", total, c.thinkingExhaustedError(maxTokens)
		}
		return "", total, c.emptyContentError()
	}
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
	Usage *struct {
		InputTokens  int `json:"input_tokens"`
		OutputTokens int `json:"output_tokens"`
	} `json:"usage"`
	Error *struct {
		Message string `json:"message"`
	} `json:"error"`
}

func (c *Client) completeAnthropic(ctx context.Context, system, user string) (string, Usage, error) {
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
		return "", Usage{}, err
	}
	var usage Usage
	if response.Usage != nil {
		usage = normalizeUsage(response.Usage.InputTokens, response.Usage.OutputTokens, 0)
	}
	if response.Error != nil && response.Error.Message != "" {
		return "", usage, c.upstreamError(0, providerErrorDetail{Message: response.Error.Message})
	}
	var builder strings.Builder
	for _, part := range response.Content {
		if part.Type == "" || part.Type == "text" {
			builder.WriteString(part.Text)
		}
	}
	content := strings.TrimSpace(builder.String())
	if content == "" {
		return "", usage, c.emptyContentError()
	}
	return content, usage, nil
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
	UsageMetadata *struct {
		PromptTokenCount     int `json:"promptTokenCount"`
		CandidatesTokenCount int `json:"candidatesTokenCount"`
		TotalTokenCount      int `json:"totalTokenCount"`
	} `json:"usageMetadata"`
	Error *struct {
		Message string `json:"message"`
	} `json:"error"`
}

func (c *Client) completeGemini(ctx context.Context, system, user string) (string, Usage, error) {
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
		return "", Usage{}, err
	}
	var usage Usage
	if response.UsageMetadata != nil {
		usage = normalizeUsage(
			response.UsageMetadata.PromptTokenCount,
			response.UsageMetadata.CandidatesTokenCount,
			response.UsageMetadata.TotalTokenCount,
		)
	}
	if response.Error != nil && response.Error.Message != "" {
		return "", usage, c.upstreamError(0, providerErrorDetail{Message: response.Error.Message})
	}
	var builder strings.Builder
	if len(response.Candidates) > 0 {
		for _, part := range response.Candidates[0].Content.Parts {
			builder.WriteString(part.Text)
		}
	}
	content := strings.TrimSpace(builder.String())
	if content == "" {
		return "", usage, c.emptyContentError()
	}
	return content, usage, nil
}

// usageFromOpenAI maps the OpenAI-compatible usage object.
func usageFromOpenAI(usage *openAIUsage) Usage {
	if usage == nil {
		return Usage{}
	}
	return normalizeUsage(usage.PromptTokens, usage.CompletionTokens, usage.TotalTokens)
}

// normalizeUsage makes the provider counters consistent: total falls back to
// input+output when the provider omits it.
func normalizeUsage(input, output, total int) Usage {
	if total <= 0 {
		total = input + output
	}
	return Usage{InputTokens: input, OutputTokens: output, TotalTokens: total}
}

// addUsage accumulates usage across attempts (for example the thinking-budget
// retry), keeping the total consistent when a provider omits it.
func addUsage(left, right Usage) Usage {
	return normalizeUsage(
		left.InputTokens+right.InputTokens,
		left.OutputTokens+right.OutputTokens,
		left.TotalTokens+right.TotalTokens,
	)
}

func (c *Client) postJSON(ctx context.Context, endpoint string, headers map[string]string, payload, destination any) error {
	// Every attempt gets its own timeout budget. A thinking model's retry with
	// a doubled max_tokens must not inherit the time already spent by the
	// previous attempt; the caller's overall deadline (if any) still applies.
	ctx, cancel := context.WithTimeout(ctx, c.timeout)
	defer cancel()

	body, err := json.Marshal(payload)
	if err != nil {
		return fmt.Errorf("llm: encode request: %w", err)
	}
	request, err := http.NewRequestWithContext(ctx, http.MethodPost, endpoint, bytes.NewReader(body))
	if err != nil {
		// Do not wrap the underlying error: net/url includes the full URL, which
		// carries the Gemini key.
		return &Error{Kind: KindUnreachable, Message: "无法连接 Base URL（地址或网络问题）"}
	}
	request.Header.Set("Content-Type", "application/json")
	request.Header.Set("Accept", "application/json")
	for key, value := range headers {
		request.Header.Set(key, value)
	}

	response, err := c.http.Do(request)
	if err != nil {
		return c.transportError(err)
	}
	defer response.Body.Close()

	limited := io.LimitReader(response.Body, maxResponseBytes)
	raw, readErr := io.ReadAll(limited)
	if readErr != nil {
		if isTimeoutError(readErr) {
			return c.transportError(readErr)
		}
		return &Error{Kind: KindInvalidResponse, Message: "模型服务响应读取失败，请稍后重试"}
	}
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return c.upstreamError(response.StatusCode, extractProviderError(raw, true))
	}
	// Some OpenAI-compatible gateways return an error object with HTTP 200 and
	// an empty choices array. Treat that as the upstream error it is instead of
	// reporting a generic "empty content".
	if detail := extractProviderError(raw, false); detail.Message != "" {
		return c.upstreamError(0, detail)
	}
	if err := json.Unmarshal(raw, destination); err != nil {
		return &Error{Kind: KindInvalidResponse, Message: "模型服务返回了无法解析的响应：请检查 Base URL 是否指向兼容的模型接口"}
	}
	return nil
}

// providerErrorDetail is the provider-neutral part of an upstream error body.
type providerErrorDetail struct {
	Message string
	Type    string
	Code    string
	Param   string
}

// extractProviderError pulls a human-readable error without assuming one
// provider's envelope. includeTopLevel also accepts a top-level message for
// non-2xx bodies; for 2xx bodies only the explicit error object counts, so a
// successful response that happens to contain "message" is not misread.
func extractProviderError(raw []byte, includeTopLevel bool) providerErrorDetail {
	var root map[string]json.RawMessage
	if err := json.Unmarshal(raw, &root); err != nil {
		return providerErrorDetail{}
	}
	var detail providerErrorDetail
	if errorRaw, ok := root["error"]; ok && len(errorRaw) > 0 && string(errorRaw) != "null" {
		var object struct {
			Message string          `json:"message"`
			Type    string          `json:"type"`
			Code    json.RawMessage `json:"code"`
			Param   string          `json:"param"`
		}
		if err := json.Unmarshal(errorRaw, &object); err == nil {
			detail.Message = object.Message
			detail.Type = object.Type
			detail.Code = rawScalar(object.Code)
			detail.Param = object.Param
		} else {
			var text string
			if err := json.Unmarshal(errorRaw, &text); err == nil {
				detail.Message = text
			}
		}
	}
	if detail.Message == "" && includeTopLevel {
		var message string
		if err := json.Unmarshal(root["message"], &message); err == nil {
			detail.Message = message
		}
	}
	if detail.Code == "" {
		detail.Code = rawScalar(root["code"])
	}
	if detail.Type == "" {
		detail.Type = rawScalar(root["type"])
	}
	return detail
}

// rawScalar decodes a JSON string or number into a string. Provider error
// envelopes use both for the code field.
func rawScalar(raw json.RawMessage) string {
	if len(raw) == 0 {
		return ""
	}
	var text string
	if err := json.Unmarshal(raw, &text); err == nil {
		return text
	}
	var number json.Number
	if err := json.Unmarshal(raw, &number); err == nil {
		return number.String()
	}
	return ""
}

// isTimeoutError reports whether err is a deadline or network timeout. It is
// checked before the generic connection classification so a slow thinking
// model is never reported as an unreachable Base URL.
func isTimeoutError(err error) bool {
	if errors.Is(err, context.DeadlineExceeded) {
		return true
	}
	var netErr net.Error
	return errors.As(err, &netErr) && netErr.Timeout()
}

// transportError classifies a failure from http.Client.Do or from reading the
// response body. The underlying error is deliberately not included: it can
// contain the request URL, which carries the Gemini API key as a query
// parameter.
func (c *Client) transportError(err error) *Error {
	if isTimeoutError(err) {
		seconds := int(c.timeout / time.Second)
		if seconds < 1 {
			seconds = 1
		}
		return &Error{
			Kind:    KindTimeout,
			Message: fmt.Sprintf("模型响应超时（超过 %d 秒），请稍后重试或换用更快的模型", seconds),
		}
	}
	message := "无法连接 Base URL（地址或网络问题）"
	if errors.Is(err, context.Canceled) {
		message = "请求已取消，请稍后重试"
	}
	return &Error{Kind: KindUnreachable, Message: message}
}

// upstreamError maps a provider response to a readable, classified error.
func (c *Client) upstreamError(status int, detail providerErrorDetail) *Error {
	switch {
	case status == http.StatusUnauthorized || status == http.StatusForbidden:
		return &Error{Kind: KindUnauthorized, StatusCode: status, Message: "API Key 无效或无权限"}
	case status == http.StatusTooManyRequests:
		return &Error{Kind: KindRateLimited, StatusCode: status, Message: "触发限流，请稍后重试"}
	case isInvalidModel(detail, status):
		err := c.invalidModelError()
		err.StatusCode = status
		return err
	case status > 0:
		message := c.sanitize(detail.Message)
		if message == "" {
			message = fmt.Sprintf("上游返回 HTTP %d（无错误详情）", status)
		} else {
			message = fmt.Sprintf("上游返回 HTTP %d：%s", status, message)
		}
		return &Error{Kind: KindUnavailable, StatusCode: status, Message: message}
	default:
		message := c.sanitize(detail.Message)
		if isInvalidModel(detail, 0) {
			return c.invalidModelError()
		}
		if message == "" {
			message = "模型服务返回了错误，请稍后重试"
		}
		return &Error{Kind: KindUnavailable, Message: message}
	}
}

// isInvalidModel recognizes the model-name failures reported by the supported
// providers: DeepSeek "Model Not Exist", OpenAI "The model ... does not exist",
// Gemini "models/... is not found" and Anthropic "not_found_error". Markers are
// deliberately model-specific: a generic "not found" for a wrong endpoint path
// must stay llm_unavailable.
func isInvalidModel(detail providerErrorDetail, status int) bool {
	if strings.EqualFold(strings.TrimSpace(detail.Param), "model") {
		return true
	}
	haystack := strings.ToLower(strings.Join([]string{detail.Message, detail.Type, detail.Code, detail.Param}, " "))
	if !strings.Contains(haystack, "model") && !strings.Contains(haystack, "模型") {
		return false
	}
	markers := []string{
		"model_not_exist", "model not exist", "model_not_found", "model not found",
		"invalid_model", "invalid model", "unknown model", "unsupported model",
		"no such model", "model is not supported", "model_not_available",
		"model not available", "model does not exist", "model is not found",
		"is not found", "does not exist", "not_found_error",
		"模型不存在", "模型不可用",
	}
	for _, marker := range markers {
		if strings.Contains(haystack, marker) {
			return true
		}
	}
	return false
}

func (c *Client) invalidModelError() *Error {
	// Do not name a "recommended" model here: a default name can be outside the
	// operator's plan (for example a GLM Coding Plan may exclude general-purpose
	// models) and would mislead users into a paid model. The settings page
	// offers the provider's real model list instead.
	message := "模型不存在或不可用：" + c.model + "；请在「系统设置 → AI 分析」中获取可用模型"
	return &Error{Kind: KindInvalidModel, Message: message}
}

// emptyContentError is returned when a provider answers 2xx but no usable text
// is present and the response carries no sign of an exhausted thinking budget.
// It deliberately does not suggest checking the model name: a wrong model is
// reported by invalidModelError from an explicit provider error, while an empty
// 2xx body has many other causes (gateway, prompt, provider outage).
func (c *Client) emptyContentError() *Error {
	return &Error{Kind: KindInvalidResponse, Message: "模型未返回有效内容，请稍后重试"}
}

// thinkingExhaustedError is returned when the model spent its whole output
// budget on reasoning (finish_reason=length or a non-empty reasoning_content)
// and never produced the final answer. maxTokens is the last attempted limit.
func (c *Client) thinkingExhaustedError(maxTokens int) *Error {
	return &Error{
		Kind: KindInvalidResponse,
		Message: fmt.Sprintf(
			"模型思考占用了输出上限（max_tokens=%d），未生成最终答案；请重试或换用非思考模型",
			maxTokens,
		),
	}
}

// sanitize strips the API key and URL-shaped content from provider text and
// bounds its length before it can reach a log line or the HTTP response.
func (c *Client) sanitize(message string) string {
	// ReplaceAll with an empty old string inserts the replacement between every
	// rune; keyless providers such as Ollama must leave the message untouched.
	if c.apiKey != "" {
		message = strings.ReplaceAll(message, c.apiKey, "[redacted]")
	}
	message = urlInError.ReplaceAllString(message, "[url]")
	message = keyQueryInError.ReplaceAllString(message, "${1}[redacted]")
	message = strings.Join(strings.Fields(message), " ")
	runes := []rune(message)
	if len(runes) > 240 {
		message = string(runes[:240]) + "…"
	}
	return message
}
