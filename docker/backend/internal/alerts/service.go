package alerts

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"

	"github.com/mytoken/server/internal/analytics"
	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

// Publisher receives alert_fired SSE events. scheduler.Hub satisfies it.
type Publisher interface {
	PublishAlertFired(workspaceID string, payload any)
}

// ETAService is the recharge-aware balance forecast used by balance rules with
// an etaDays threshold. analytics.Service satisfies it.
type ETAService interface {
	BalanceETA(ctx context.Context, workspaceID, credentialID, metricID, currency string, currentBalance *float64, now time.Time) (*analytics.ETAResult, error)
}

// Options assembles the alert engine. Store and Cipher are required.
type Options struct {
	Store     *storage.Store
	Cipher    *mtcrypto.Cipher
	Publisher Publisher
	ETA       ETAService
	// HTTPClient is injectable for tests; production uses a 15s timeout.
	HTTPClient     *http.Client
	AllowPrivate   bool
	Now            func() time.Time
	Location       *time.Location
	GlobalCooldown time.Duration
}

// Engine owns channel/rule CRUD, delivery and the evaluation policy.
type Engine struct {
	store          *storage.Store
	cipher         *mtcrypto.Cipher
	publisher      Publisher
	eta            ETAService
	notifiers      map[string]Notifier
	allowPrivate   bool
	now            func() time.Time
	loc            *time.Location
	globalCooldown time.Duration

	// createMu serializes the count-then-insert quota checks for channels/rules.
	createMu                sync.Mutex
	maxChannelsPerWorkspace int
	maxRulesPerWorkspace    int

	// deliverySem bounds concurrent outbound notifier calls across the process.
	deliverySem chan struct{}
	// deliveryMu guards the per-workspace fixed-window delivery counters.
	deliveryMu             sync.Mutex
	deliveryWindows        map[string]deliveryWindow
	maxDeliveriesPerWindow int
	deliveryWindow         int64
}

const (
	defaultMaxConcurrentDeliveries      = 4
	defaultDeliveriesPerWindowWorkspace = 60
	defaultDeliveryWindowSeconds        = 60
)

type deliveryWindow struct {
	windowStart int64
	count       int
}

// New validates dependencies and builds the engine.
func New(options Options) (*Engine, error) {
	switch {
	case options.Store == nil:
		return nil, errors.New("alerts: store is required")
	case options.Cipher == nil:
		return nil, errors.New("alerts: cipher is required")
	}
	now := options.Now
	if now == nil {
		now = time.Now
	}
	loc := options.Location
	if loc == nil {
		loc = time.Local
	}
	globalCooldown := options.GlobalCooldown
	if globalCooldown <= 0 {
		globalCooldown = DefaultGlobalCooldown
	}
	return &Engine{
		store:                   options.Store,
		cipher:                  options.Cipher,
		publisher:               options.Publisher,
		eta:                     options.ETA,
		notifiers:               NewNotifiersWithOptions(NotifierOptions{HTTPClient: options.HTTPClient, AllowPrivate: options.AllowPrivate}),
		allowPrivate:            options.AllowPrivate,
		now:                     now,
		loc:                     loc,
		globalCooldown:          globalCooldown,
		maxChannelsPerWorkspace: MaxChannelsPerWorkspace,
		maxRulesPerWorkspace:    MaxRulesPerWorkspace,
		deliverySem:             make(chan struct{}, defaultMaxConcurrentDeliveries),
		deliveryWindows:         make(map[string]deliveryWindow),
		maxDeliveriesPerWindow:  defaultDeliveriesPerWindowWorkspace,
		deliveryWindow:          defaultDeliveryWindowSeconds,
	}, nil
}

// ChannelInput is the create/update payload for one notification channel.
type ChannelInput struct {
	Type    string
	Name    string
	Enabled *bool
	Config  map[string]any
}

// CreateChannel validates, encrypts and stores a channel.
func (e *Engine) CreateChannel(ctx context.Context, workspaceID string, input ChannelInput) (*Channel, error) {
	channelType := strings.ToLower(strings.TrimSpace(input.Type))
	name := strings.TrimSpace(input.Name)
	if name == "" {
		return nil, invalid("name is required")
	}
	config, err := normalizeChannelConfigWithPolicy(channelType, input.Config, e.allowPrivate)
	if err != nil {
		return nil, err
	}
	e.createMu.Lock()
	defer e.createMu.Unlock()
	existing, err := e.store.ListAlertChannels(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	if len(existing) >= e.maxChannelsPerWorkspace {
		return nil, &LimitError{Resource: "channels", Limit: e.maxChannelsPerWorkspace}
	}
	encoded, err := json.Marshal(config)
	if err != nil {
		return nil, fmt.Errorf("encode channel config: %w", err)
	}
	encrypted, err := e.cipher.Encrypt(encoded)
	if err != nil {
		return nil, fmt.Errorf("encrypt channel config: %w", err)
	}
	enabled := true
	if input.Enabled != nil {
		enabled = *input.Enabled
	}
	now := e.now().Unix()
	record := storage.AlertChannel{
		ID:              uuid.NewString(),
		WorkspaceID:     workspaceID,
		Type:            channelType,
		Name:            name,
		EncryptedConfig: encrypted,
		Enabled:         enabled,
		CreatedAt:       now,
		UpdatedAt:       now,
	}
	if err := e.store.CreateAlertChannel(ctx, workspaceID, &record); err != nil {
		return nil, err
	}
	return e.channelView(record)
}

// UpdateChannel merges non-empty config values (so secrets never have to be
// resent) and updates the channel.
func (e *Engine) UpdateChannel(ctx context.Context, workspaceID, id string, input ChannelInput) (*Channel, error) {
	existing, err := e.store.GetAlertChannel(ctx, workspaceID, id)
	if err != nil {
		return nil, err
	}
	if existing == nil {
		return nil, ErrNotFound
	}
	channelType := existing.Type
	if trimmed := strings.ToLower(strings.TrimSpace(input.Type)); trimmed != "" && trimmed != channelType {
		if !IsValidChannelType(trimmed) {
			return nil, invalid("unknown channel type %q", trimmed)
		}
		// Changing the type replaces the configuration; the old keys are not
		// meaningful for the new gateway.
		channelType = trimmed
		existing.EncryptedConfig = nil
	}
	oldConfig := map[string]any{}
	if len(existing.EncryptedConfig) > 0 {
		decoded, err := e.decryptConfig(existing.EncryptedConfig)
		if err != nil {
			return nil, err
		}
		oldConfig = decoded
	}
	merged := mergeChannelConfigValues(oldConfig, input.Config)
	config, err := normalizeChannelConfigWithPolicy(channelType, merged, e.allowPrivate)
	if err != nil {
		return nil, err
	}
	encoded, err := json.Marshal(config)
	if err != nil {
		return nil, fmt.Errorf("encode channel config: %w", err)
	}
	encrypted, err := e.cipher.Encrypt(encoded)
	if err != nil {
		return nil, fmt.Errorf("encrypt channel config: %w", err)
	}
	if name := strings.TrimSpace(input.Name); name != "" {
		existing.Name = name
	}
	if input.Enabled != nil {
		existing.Enabled = *input.Enabled
	}
	existing.Type = channelType
	existing.EncryptedConfig = encrypted
	existing.UpdatedAt = e.now().Unix()
	if err := e.store.UpdateAlertChannel(ctx, workspaceID, existing); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}
	return e.channelView(*existing)
}

// DeleteChannel removes a channel.
func (e *Engine) DeleteChannel(ctx context.Context, workspaceID, id string) error {
	if err := e.store.DeleteAlertChannel(ctx, workspaceID, id); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}
	return nil
}

// GetChannel returns one redacted channel.
func (e *Engine) GetChannel(ctx context.Context, workspaceID, id string) (*Channel, error) {
	record, err := e.store.GetAlertChannel(ctx, workspaceID, id)
	if err != nil {
		return nil, err
	}
	if record == nil {
		return nil, ErrNotFound
	}
	return e.channelView(*record)
}

// ListChannels returns every redacted channel.
func (e *Engine) ListChannels(ctx context.Context, workspaceID string) ([]Channel, error) {
	records, err := e.store.ListAlertChannels(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	channels := make([]Channel, 0, len(records))
	for _, record := range records {
		view, err := e.channelView(record)
		if err != nil {
			return nil, err
		}
		channels = append(channels, *view)
	}
	return channels, nil
}

// TestChannel delivers a test notification to one channel.
func (e *Engine) TestChannel(ctx context.Context, workspaceID, id string) error {
	record, err := e.store.GetAlertChannel(ctx, workspaceID, id)
	if err != nil {
		return err
	}
	if record == nil {
		return ErrNotFound
	}
	config, err := e.decryptConfig(record.EncryptedConfig)
	if err != nil {
		return err
	}
	notifier, ok := e.notifiers[record.Type]
	if !ok {
		return invalid("unknown channel type %q", record.Type)
	}
	message := Message{
		Title:    "MyToken 测试通知",
		Text:     "这是一条来自 MyToken 的测试通知。",
		Markdown: "**MyToken 测试通知**\n\n这是一条来自 MyToken 的测试通知。",
		Severity: SeverityInfo,
		At:       e.now(),
		FiredAt:  e.now().Unix(),
	}
	if !e.allowDelivery(workspaceID, e.now()) {
		return ErrDeliveryRateLimited
	}
	if !e.acquireDeliverySlot(ctx) {
		return ErrDeliveryRateLimited
	}
	defer e.releaseDeliverySlot()
	timeoutCtx, cancel := context.WithTimeout(ctx, 20*time.Second)
	defer cancel()
	if err := notifier.Send(timeoutCtx, config, message); err != nil {
		return errors.New(mtcrypto.Scrub(err.Error()))
	}
	return nil
}

func (e *Engine) channelView(record storage.AlertChannel) (*Channel, error) {
	config, err := e.decryptConfig(record.EncryptedConfig)
	if err != nil {
		return nil, err
	}
	return &Channel{
		ID:        record.ID,
		Type:      record.Type,
		Name:      record.Name,
		Enabled:   record.Enabled,
		Target:    channelTarget(record.Type, config),
		Config:    redactChannelConfig(record.Type, config),
		CreatedAt: record.CreatedAt,
		UpdatedAt: record.UpdatedAt,
	}, nil
}

func (e *Engine) decryptConfig(envelope []byte) (map[string]any, error) {
	plaintext, err := e.cipher.Decrypt(envelope)
	if err != nil {
		return nil, fmt.Errorf("decrypt channel config: %w", err)
	}
	config := map[string]any{}
	if len(plaintext) > 0 {
		if err := json.Unmarshal(plaintext, &config); err != nil {
			return nil, fmt.Errorf("decode channel config: %w", err)
		}
	}
	return config, nil
}

func mergeChannelConfigValues(existing, incoming map[string]any) map[string]any {
	merged := make(map[string]any, len(existing)+len(incoming))
	for key, value := range existing {
		merged[key] = value
	}
	for key, value := range incoming {
		if value == nil {
			continue
		}
		if incomingMap, ok := toAnyMap(value); ok {
			existingMap, _ := toAnyMap(merged[key])
			merged[key] = mergeNestedConfigMap(existingMap, incomingMap)
			continue
		}
		if isEmptyConfigValue(value) {
			// An empty or redacted value means "keep the stored value" so the
			// Web UI can submit a form without ever receiving the secret back.
			continue
		}
		merged[key] = value
	}
	return merged
}

func mergeNestedConfigMap(existing, incoming map[string]any) map[string]any {
	result := make(map[string]any, len(incoming))
	for key, value := range incoming {
		if nestedIncoming, ok := toAnyMap(value); ok {
			nestedExisting, _ := toAnyMap(existing[key])
			result[key] = mergeNestedConfigMap(nestedExisting, nestedIncoming)
			continue
		}
		if isEmptyConfigValue(value) {
			if existingVal, exists := existing[key]; exists {
				result[key] = existingVal
			}
			continue
		}
		result[key] = value
	}
	return result
}

func toAnyMap(value any) (map[string]any, bool) {
	switch typed := value.(type) {
	case map[string]any:
		return typed, true
	case map[string]string:
		converted := make(map[string]any, len(typed))
		for k, v := range typed {
			converted[k] = v
		}
		return converted, true
	default:
		return nil, false
	}
}

func isEmptyConfigValue(value any) bool {
	switch typed := value.(type) {
	case nil:
		return true
	case string:
		trimmed := strings.TrimSpace(typed)
		// Redacted values returned by the API must never overwrite the stored
		// secret when the edit form is submitted unchanged.
		return trimmed == "" || strings.Contains(trimmed, "••") || strings.HasSuffix(trimmed, "…") || strings.HasPrefix(trimmed, "****")
	default:
		return false
	}
}

// RuleInput is the create/replace payload for one threshold rule.
type RuleInput struct {
	CredentialID *string
	Type         string
	Threshold    *Threshold
	CooldownSec  *int
	QuietHours   *QuietHours
	Enabled      *bool
}

// CreateRule validates and stores a rule.
func (e *Engine) CreateRule(ctx context.Context, workspaceID string, input RuleInput) (*Rule, error) {
	credentialID, err := e.validateRuleScope(ctx, workspaceID, input.CredentialID)
	if err != nil {
		return nil, err
	}
	ruleType := strings.TrimSpace(input.Type)
	if !IsValidRuleType(ruleType) {
		return nil, invalid("unknown rule type %q", ruleType)
	}
	threshold := Threshold{}
	if input.Threshold != nil {
		threshold = *input.Threshold
	}
	threshold, err = normalizeThreshold(ruleType, threshold)
	if err != nil {
		return nil, err
	}
	quiet, err := normalizeQuietHours(input.QuietHours)
	if err != nil {
		return nil, err
	}
	cooldown := DefaultCooldownSec
	if input.CooldownSec != nil {
		if *input.CooldownSec < 0 || *input.CooldownSec > 86400*7 {
			return nil, invalid("cooldownSec must be between 0 and 604800")
		}
		cooldown = *input.CooldownSec
	}
	enabled := true
	if input.Enabled != nil {
		enabled = *input.Enabled
	}
	thresholdJSON, err := json.Marshal(threshold)
	if err != nil {
		return nil, fmt.Errorf("encode rule threshold: %w", err)
	}
	quietJSON, err := json.Marshal(quiet)
	if err != nil {
		return nil, fmt.Errorf("encode quiet hours: %w", err)
	}
	quietText := string(quietJSON)
	e.createMu.Lock()
	defer e.createMu.Unlock()
	existingRules, err := e.store.ListAlertRules(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	if len(existingRules) >= e.maxRulesPerWorkspace {
		return nil, &LimitError{Resource: "rules", Limit: e.maxRulesPerWorkspace}
	}
	record := storage.AlertRule{
		ID:             uuid.NewString(),
		WorkspaceID:    workspaceID,
		CredentialID:   credentialID,
		RuleType:       ruleType,
		ThresholdJSON:  string(thresholdJSON),
		CooldownSec:    cooldown,
		QuietHoursJSON: &quietText,
		Enabled:        enabled,
	}
	if err := e.store.CreateAlertRule(ctx, workspaceID, &record); err != nil {
		return nil, err
	}
	return e.ruleView(ctx, workspaceID, record)
}

// UpdateRule replaces every mutable field of a rule.
func (e *Engine) UpdateRule(ctx context.Context, workspaceID, id string, input RuleInput) (*Rule, error) {
	existing, err := e.store.GetAlertRule(ctx, workspaceID, id)
	if err != nil {
		return nil, err
	}
	if existing == nil {
		return nil, ErrNotFound
	}
	credentialID, err := e.validateRuleScope(ctx, workspaceID, input.CredentialID)
	if err != nil {
		return nil, err
	}
	ruleType := strings.TrimSpace(input.Type)
	if !IsValidRuleType(ruleType) {
		return nil, invalid("unknown rule type %q", ruleType)
	}
	threshold := Threshold{}
	if input.Threshold != nil {
		threshold = *input.Threshold
	}
	threshold, err = normalizeThreshold(ruleType, threshold)
	if err != nil {
		return nil, err
	}
	quiet, err := normalizeQuietHours(input.QuietHours)
	if err != nil {
		return nil, err
	}
	cooldown := existing.CooldownSec
	if input.CooldownSec != nil {
		if *input.CooldownSec < 0 || *input.CooldownSec > 86400*7 {
			return nil, invalid("cooldownSec must be between 0 and 604800")
		}
		cooldown = *input.CooldownSec
	}
	enabled := existing.Enabled
	if input.Enabled != nil {
		enabled = *input.Enabled
	}
	thresholdJSON, err := json.Marshal(threshold)
	if err != nil {
		return nil, fmt.Errorf("encode rule threshold: %w", err)
	}
	quietJSON, err := json.Marshal(quiet)
	if err != nil {
		return nil, fmt.Errorf("encode quiet hours: %w", err)
	}
	quietText := string(quietJSON)
	existing.CredentialID = credentialID
	existing.RuleType = ruleType
	existing.ThresholdJSON = string(thresholdJSON)
	existing.CooldownSec = cooldown
	existing.QuietHoursJSON = &quietText
	existing.Enabled = enabled
	if err := e.store.UpdateAlertRule(ctx, workspaceID, existing); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, err
	}
	return e.ruleView(ctx, workspaceID, *existing)
}

// DeleteRule removes a rule.
func (e *Engine) DeleteRule(ctx context.Context, workspaceID, id string) error {
	if err := e.store.DeleteAlertRule(ctx, workspaceID, id); err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return ErrNotFound
		}
		return err
	}
	return nil
}

// ListRules returns every rule with its credential name.
func (e *Engine) ListRules(ctx context.Context, workspaceID string) ([]Rule, error) {
	records, err := e.store.ListAlertRules(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	names, err := e.credentialNames(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	rules := make([]Rule, 0, len(records))
	for _, record := range records {
		view, err := ruleView(record)
		if err != nil {
			return nil, err
		}
		if view.CredentialID != nil {
			view.CredentialName = names[*view.CredentialID]
		}
		rules = append(rules, *view)
	}
	return rules, nil
}

func (e *Engine) ruleView(ctx context.Context, workspaceID string, record storage.AlertRule) (*Rule, error) {
	view, err := ruleView(record)
	if err != nil {
		return nil, err
	}
	if view.CredentialID != nil {
		if credential, err := e.store.GetCredential(ctx, workspaceID, *view.CredentialID); err == nil {
			view.CredentialName = credential.Name
		} else if !errors.Is(err, model.ErrCredentialNotFound) {
			return nil, err
		}
	}
	return view, nil
}

func ruleView(record storage.AlertRule) (*Rule, error) {
	threshold := Threshold{}
	if strings.TrimSpace(record.ThresholdJSON) != "" {
		if err := json.Unmarshal([]byte(record.ThresholdJSON), &threshold); err != nil {
			return nil, fmt.Errorf("decode rule threshold: %w", err)
		}
	}
	quiet := DefaultQuietHours()
	if record.QuietHoursJSON != nil && strings.TrimSpace(*record.QuietHoursJSON) != "" {
		if err := json.Unmarshal([]byte(*record.QuietHoursJSON), &quiet); err != nil {
			return nil, fmt.Errorf("decode quiet hours: %w", err)
		}
		if quiet.AllowCritical == nil {
			allow := true
			quiet.AllowCritical = &allow
		}
	}
	return &Rule{
		ID:           record.ID,
		CredentialID: record.CredentialID,
		Type:         record.RuleType,
		Threshold:    threshold,
		CooldownSec:  record.CooldownSec,
		QuietHours:   quiet,
		Enabled:      record.Enabled,
	}, nil
}

func (e *Engine) validateRuleScope(ctx context.Context, workspaceID string, raw *string) (*string, error) {
	if raw == nil {
		return nil, nil
	}
	trimmed := strings.TrimSpace(*raw)
	if trimmed == "" {
		return nil, nil
	}
	credential, err := e.store.GetCredential(ctx, workspaceID, trimmed)
	if errors.Is(err, model.ErrCredentialNotFound) {
		return nil, invalid("credentialId does not exist")
	}
	if err != nil {
		return nil, err
	}
	value := credential.ID
	return &value, nil
}

func (e *Engine) credentialNames(ctx context.Context, workspaceID string) (map[string]string, error) {
	credentials, err := e.store.ListCredentials(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	names := make(map[string]string, len(credentials))
	for _, credential := range credentials {
		names[credential.ID] = credential.Name
	}
	return names, nil
}

// History returns newest-first delivery records with parsed channel results.
func (e *Engine) History(ctx context.Context, workspaceID string, limit int) ([]HistoryEntry, error) {
	records, err := e.store.ListAlertHistory(ctx, workspaceID, limit)
	if err != nil {
		return nil, err
	}
	rules, err := e.store.ListAlertRules(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	ruleTypes := make(map[string]string, len(rules))
	for _, rule := range rules {
		ruleTypes[rule.ID] = rule.RuleType
	}
	names, err := e.credentialNames(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	entries := make([]HistoryEntry, 0, len(records))
	for _, record := range records {
		entry := HistoryEntry{
			ID:             record.ID,
			RuleID:         record.RuleID,
			CredentialID:   record.CredentialID,
			CredentialName: names[record.CredentialID],
			RuleType:       ruleTypes[record.RuleID],
			MetricID:       record.MetricID,
			CycleKey:       record.CycleKey,
			Severity:       Severity(record.Severity),
			Message:        record.Message,
			Status:         record.Status,
			FiredAt:        record.FiredAt,
			Channels:       []ChannelDelivery{},
		}
		if strings.TrimSpace(record.DeliveredChannelsJSON) != "" {
			_ = json.Unmarshal([]byte(record.DeliveredChannelsJSON), &entry.Channels)
		}
		if entry.Channels == nil {
			entry.Channels = []ChannelDelivery{}
		}
		entries = append(entries, entry)
	}
	return entries, nil
}

// LogError writes one scrubbed engine error. The scheduler hooks are
// best-effort: a failed notification must never fail a collection.
func LogError(operation string, err error) {
	if err == nil {
		return
	}
	slog.Warn(operation, "error", mtcrypto.Scrub(err.Error()))
}
