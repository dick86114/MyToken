package providers

import (
	"context"
	"encoding/json"
	"errors"
	"net/http"
	"net/url"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/mytoken/server/internal/model"
)

const (
	grsaiDefaultBaseURL       = "https://api.grsai.com"
	grsaiCreditsPath          = "/client/common/getCredits"
	grsaiKeyCreditsPath       = "/client/openapi/getAPIKeyCredits"
	grsaiUnauthorizedMessage  = "Grsai：API Key 无效或已失效"
	grsaiInvalidResponseError = "grsai: invalid response"
	grsaiMaxMessageRunes      = 200
)

// GrsaiProvider reads the account credits from getCredits and, for limited
// keys, the remaining credits of the API key from getAPIKeyCredits. Credits
// are shown as the raw integral unit; no exchange rate is guessed.
type GrsaiProvider struct {
	dependencies Dependencies
	baseURL      string
}

func NewGrsai(dependencies Dependencies) *GrsaiProvider {
	baseURL, err := resolveBaseURL("", firstNonEmpty(dependencies.BaseURL, grsaiDefaultBaseURL), dependencies.AllowPrivateUpstream)
	if err != nil {
		baseURL = grsaiDefaultBaseURL
	}
	return &GrsaiProvider{dependencies: dependencies, baseURL: baseURL}
}

func (p *GrsaiProvider) ID() string { return "grsai" }

func (p *GrsaiProvider) Fetch(
	ctx context.Context,
	credential model.Credential,
	secret string,
) (model.Snapshot, error) {
	now := time.Now()
	if err := requireCredentialKind(credential, "grsai", "apiKey"); err != nil {
		return model.Snapshot{}, err
	}
	metadata, err := providerMetadata(credential, p.dependencies.AllowPrivateUpstream)
	if err != nil {
		return model.Snapshot{}, err
	}
	key := strings.TrimSpace(secret)
	if key == "" {
		return model.Snapshot{}, model.InvalidCredential("grsai: API Key is required")
	}

	credits, err := p.fetchAccountCredits(ctx, key)
	if err != nil {
		return model.Snapshot{}, err
	}
	balanceHealth := healthForBalance(credits, metadata.BalanceWarningThreshold, true)
	metrics := []model.NormalizedUsageMetric{
		balanceMetric("balance", "剩余积分", credits, "积分"),
	}
	health := balanceHealth

	keyCredits, keyErr := p.fetchKeyRemainingCredits(ctx, key)
	if keyErr != nil {
		kind, typed := model.KindOf(keyErr)
		if typed && kind == model.ErrorUnauthorized {
			return model.Snapshot{}, keyErr
		}
		if ctx.Err() != nil {
			return model.Snapshot{}, ctx.Err()
		}
		// The auxiliary endpoint is optional: any non-auth failure degrades to
		// the account balance alone instead of hiding the primary reading.
		keyCredits = nil
	}
	if keyCredits != nil {
		keyHealth := healthForBalance(*keyCredits, metadata.BalanceWarningThreshold, true)
		health = worseHealth(health, keyHealth)
		metrics = append(metrics, valueMetric("key-remaining", "本 Key 剩余积分", *keyCredits, "积分"))
	}

	snapshot := model.Snapshot{
		Kind:          model.KindBalance,
		PlanName:      "Grsai",
		StatusText:    "",
		AllowedModels: []string{},
		Metrics:       metrics,
		HealthStatus:  health,
	}
	finalizeSnapshot(&snapshot, now)
	return snapshot, nil
}

func (p *GrsaiProvider) fetchAccountCredits(ctx context.Context, key string) (float64, error) {
	target := withQuery(
		joinURL(p.baseURL, grsaiCreditsPath),
		url.Values{"apikey": {key}},
	)
	headers := map[string]string{"Accept": "application/json"}
	payload, err := doRequest(ctx, p.dependencies, http.MethodGet, target, headers, nil, DefaultRequestTimeout)
	if err != nil {
		return 0, normalizeGrsaiUnauthorizedError(err)
	}
	data, err := parseGrsaiEnvelope(payload, key)
	if err != nil {
		return 0, err
	}
	credits, ok := numberField(data, "credits")
	if !ok {
		return 0, errors.New(grsaiInvalidResponseError)
	}
	return credits, nil
}

func (p *GrsaiProvider) fetchKeyRemainingCredits(ctx context.Context, key string) (*float64, error) {
	body, err := json.Marshal(map[string]string{"apiKey": key})
	if err != nil {
		return nil, errors.New(grsaiInvalidResponseError)
	}
	headers := map[string]string{
		"Accept":       "application/json",
		"Content-Type": "application/json",
	}
	payload, err := doRequest(
		ctx,
		p.dependencies,
		http.MethodPost,
		joinURL(p.baseURL, grsaiKeyCreditsPath),
		headers,
		body,
		DefaultRequestTimeout,
	)
	if err != nil {
		return nil, normalizeGrsaiUnauthorizedError(err)
	}
	data, err := parseGrsaiEnvelope(payload, key)
	if err != nil {
		return nil, err
	}
	keyType, ok := numberField(data, "type")
	if !ok {
		keyType = 0
	}
	if keyType != 1 {
		return nil, nil
	}
	credits, ok := numberField(data, "credits")
	if !ok {
		return nil, errors.New(grsaiInvalidResponseError)
	}
	return &credits, nil
}

func normalizeGrsaiUnauthorizedError(err error) error {
	var providerErr *model.ProviderError
	if errors.As(err, &providerErr) && providerErr.Kind == model.ErrorUnauthorized {
		return &model.ProviderError{
			Kind:       model.ErrorUnauthorized,
			StatusCode: providerErr.StatusCode,
			Message:    grsaiUnauthorizedMessage,
		}
	}
	return err
}

func parseGrsaiEnvelope(payload []byte, secret string) (map[string]any, error) {
	value, err := decodeAny(payload)
	if err != nil {
		return nil, errors.New(grsaiInvalidResponseError)
	}
	root := asObject(value)
	if root == nil {
		return nil, errors.New(grsaiInvalidResponseError)
	}
	rawCode, ok := anyNumber(root["code"])
	if !ok || rawCode != float64(int64(rawCode)) {
		return nil, errors.New(grsaiInvalidResponseError)
	}
	code := int64(rawCode)
	if code != 0 {
		message, _ := stringField(root, "msg")
		if code == -1 && strings.Contains(strings.ToLower(message), "apikey") {
			return nil, model.Unauthorized(grsaiUnauthorizedMessage)
		}
		return nil, errors.New(grsaiProviderMessage(message, secret))
	}
	data := objectField(root, "data")
	if data == nil {
		return nil, errors.New(grsaiInvalidResponseError)
	}
	return data, nil
}

func grsaiProviderMessage(message, secret string) string {
	text := strings.TrimSpace(message)
	if secret != "" {
		text = strings.ReplaceAll(text, secret, "***")
	}
	if utf8.RuneCountInString(text) > grsaiMaxMessageRunes {
		runes := []rune(text)
		text = string(runes[:grsaiMaxMessageRunes]) + "…"
	}
	if text == "" {
		text = "请求失败"
	}
	return "Grsai：" + text
}
