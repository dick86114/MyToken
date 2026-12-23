package llm

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"sort"
	"strings"
	"time"

	"github.com/mytoken/server/internal/netguard"
)

// DefaultModelsTimeout bounds the "list available models" request. It is
// deliberately shorter than the analysis timeout: listing is an interactive
// settings action, not a long-running generation.
const DefaultModelsTimeout = 15 * time.Second

// ModelsTarget is the provider endpoint used to list models. Unlike Config it
// carries no model name, because the model list is fetched before the user
// picks one.
type ModelsTarget struct {
	Provider Provider
	BaseURL  string
	APIKey   string
	Timeout  time.Duration
}

// NormalizeModelsTarget validates a provider/base-URL pair for listing models.
// It mirrors Normalize's preset and URL rules but does not require a model.
func NormalizeModelsTarget(provider, baseURL, apiKey string, timeout time.Duration) (ModelsTarget, error) {
	normalizedProvider := Provider(strings.ToLower(strings.TrimSpace(provider)))
	if normalizedProvider == "" {
		return ModelsTarget{}, errors.New("provider is required")
	}
	preset, ok := presets[normalizedProvider]
	if !ok {
		names := make([]string, 0, len(SupportedProviders))
		for _, item := range SupportedProviders {
			names = append(names, string(item))
		}
		return ModelsTarget{}, fmt.Errorf("provider must be one of %s", strings.Join(names, ", "))
	}

	base := strings.TrimSpace(baseURL)
	if base == "" {
		base = preset.BaseURL
	}
	if base == "" {
		return ModelsTarget{}, fmt.Errorf("baseUrl is required when provider=%s", normalizedProvider)
	}
	if err := validateBaseURL(base); err != nil {
		return ModelsTarget{}, fmt.Errorf("baseUrl: %w", err)
	}

	if timeout <= 0 {
		timeout = DefaultModelsTimeout
	}
	return ModelsTarget{
		Provider: normalizedProvider,
		BaseURL:  strings.TrimRight(base, "/"),
		APIKey:   strings.TrimSpace(apiKey),
		Timeout:  timeout,
	}, nil
}

// ListModels fetches the model identifiers the configured key can see. Every
// provider error is returned as a classified *Error carrying an already
// scrubbed message; the API key is never part of a message or URL-shaped text.
func ListModels(ctx context.Context, target ModelsTarget) ([]string, error) {
	if target.Provider != ProviderOllama && target.APIKey == "" {
		return nil, &Error{Kind: KindUnauthorized, Message: "请填写 API Key"}
	}
	ctx, cancel := context.WithTimeout(ctx, target.Timeout)
	defer cancel()

	client := &Client{
		provider: target.Provider,
		apiKey:   target.APIKey,
		baseURL:  target.BaseURL,
		http:     netguard.NewHTTPClient(true, target.Timeout, false),
		timeout:  target.Timeout,
	}

	var (
		models []string
		err    error
	)
	switch target.Provider {
	case ProviderAnthropic:
		models, err = listAnthropicModels(ctx, client, target)
	case ProviderGemini:
		models, err = listGeminiModels(ctx, client, target)
	default:
		models, err = listOpenAICompatibleModels(ctx, client, target)
		// Ollama serves the OpenAI-compatible /v1/models route only in recent
		// versions. Older daemons expose /api/tags instead, so retry there.
		if err != nil && target.Provider == ProviderOllama {
			if fallback, fallbackErr := listOllamaTags(ctx, client, target); fallbackErr == nil {
				models, err = fallback, nil
			}
		}
	}
	if err != nil {
		return nil, err
	}
	return normalizeModelNames(models), nil
}

func listOpenAICompatibleModels(ctx context.Context, client *Client, target ModelsTarget) ([]string, error) {
	var response struct {
		Data []struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	headers := map[string]string{}
	if target.APIKey != "" {
		headers["Authorization"] = "Bearer " + target.APIKey
	}
	if err := client.getJSON(ctx, target.BaseURL+"/models", headers, &response); err != nil {
		return nil, err
	}
	models := make([]string, 0, len(response.Data))
	for _, item := range response.Data {
		models = append(models, item.ID)
	}
	return models, nil
}

func listAnthropicModels(ctx context.Context, client *Client, target ModelsTarget) ([]string, error) {
	var response struct {
		Data []struct {
			ID string `json:"id"`
		} `json:"data"`
	}
	headers := map[string]string{
		"x-api-key":         target.APIKey,
		"anthropic-version": "2023-06-01",
	}
	if err := client.getJSON(ctx, target.BaseURL+"/v1/models", headers, &response); err != nil {
		return nil, err
	}
	models := make([]string, 0, len(response.Data))
	for _, item := range response.Data {
		models = append(models, item.ID)
	}
	return models, nil
}

func listGeminiModels(ctx context.Context, client *Client, target ModelsTarget) ([]string, error) {
	var response struct {
		Models []struct {
			Name                       string   `json:"name"`
			SupportedGenerationMethods []string `json:"supportedGenerationMethods"`
		} `json:"models"`
	}
	endpoint := target.BaseURL + "/v1beta/models?key=" + url.QueryEscape(target.APIKey)
	if err := client.getJSON(ctx, endpoint, nil, &response); err != nil {
		return nil, err
	}
	models := make([]string, 0, len(response.Models))
	for _, item := range response.Models {
		if !supportsGenerateContent(item.SupportedGenerationMethods) {
			continue
		}
		name := strings.TrimPrefix(strings.TrimSpace(item.Name), "models/")
		models = append(models, name)
	}
	return models, nil
}

func listOllamaTags(ctx context.Context, client *Client, target ModelsTarget) ([]string, error) {
	base := strings.TrimSuffix(target.BaseURL, "/v1")
	var response struct {
		Models []struct {
			Name string `json:"name"`
		} `json:"models"`
	}
	if err := client.getJSON(ctx, base+"/api/tags", nil, &response); err != nil {
		return nil, err
	}
	models := make([]string, 0, len(response.Models))
	for _, item := range response.Models {
		models = append(models, item.Name)
	}
	return models, nil
}

func supportsGenerateContent(methods []string) bool {
	for _, method := range methods {
		if method == "generateContent" {
			return true
		}
	}
	return false
}

// normalizeModelNames trims, deduplicates and sorts model identifiers so the
// picker is stable between requests.
func normalizeModelNames(models []string) []string {
	seen := make(map[string]struct{}, len(models))
	result := make([]string, 0, len(models))
	for _, raw := range models {
		name := strings.TrimSpace(raw)
		if name == "" {
			continue
		}
		if _, exists := seen[name]; exists {
			continue
		}
		seen[name] = struct{}{}
		result = append(result, name)
	}
	sort.Strings(result)
	return result
}

// getJSON is the read-only counterpart of postJSON. It classifies transport and
// upstream failures and never includes the request URL (which carries the
// Gemini key) in an error.
func (c *Client) getJSON(ctx context.Context, endpoint string, headers map[string]string, destination any) error {
	ctx, cancel := context.WithTimeout(ctx, c.timeout)
	defer cancel()

	request, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return &Error{Kind: KindUnreachable, Message: "无法连接 Base URL（地址或网络问题）"}
	}
	request.Header.Set("Accept", "application/json")
	for key, value := range headers {
		request.Header.Set(key, value)
	}

	response, err := c.http.Do(request)
	if err != nil {
		return c.transportError(err)
	}
	defer response.Body.Close()

	raw, readErr := io.ReadAll(io.LimitReader(response.Body, maxResponseBytes))
	if readErr != nil {
		if isTimeoutError(readErr) {
			return c.transportError(readErr)
		}
		return &Error{Kind: KindInvalidResponse, Message: "模型服务响应读取失败，请稍后重试"}
	}
	if response.StatusCode < 200 || response.StatusCode >= 300 {
		return c.upstreamError(response.StatusCode, extractProviderError(raw, true))
	}
	if detail := extractProviderError(raw, false); detail.Message != "" {
		return c.upstreamError(0, detail)
	}
	if err := json.Unmarshal(raw, destination); err != nil {
		return &Error{Kind: KindInvalidResponse, Message: "模型服务返回了无法解析的响应：请检查 Base URL 是否指向兼容的模型接口"}
	}
	return nil
}
