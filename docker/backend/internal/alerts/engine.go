package alerts

import (
	"context"
	"encoding/json"
	"fmt"
	"math"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

// pendingAlert is one metric/rule finding before policy and delivery.
type pendingAlert struct {
	rule     storage.AlertRule
	quiet    QuietHours
	ruleType string
	metricID string
	severity Severity
	cycleKey string
	line     string
}

// parsedRule pairs the stored record with its decoded policy fields.
type parsedRule struct {
	record    storage.AlertRule
	threshold Threshold
	quiet     QuietHours
}

// decision is the policy outcome for one pending alert.
type decision struct {
	deliver        bool
	suppressReason string
	silent         bool
}

// SnapshotEvaluated runs every snapshot rule after a successful refresh. The
// scheduler calls it synchronously; delivery failures never fail collection.
func (e *Engine) SnapshotEvaluated(ctx context.Context, credential model.Credential, snapshot model.Snapshot) {
	if err := e.evaluate(ctx, credential.WorkspaceID, credential, &snapshot, "", 0, 0); err != nil {
		LogError("alert evaluation failed", err)
	}
}

// RefreshFailed runs failure rules after a 401/403 circuit break, a 429
// backoff or a generic refresh error.
func (e *Engine) RefreshFailed(ctx context.Context, credential model.Credential, kind string, consecutiveRateLimits, httpStatus int) {
	if err := e.evaluate(ctx, credential.WorkspaceID, credential, nil, kind, consecutiveRateLimits, httpStatus); err != nil {
		LogError("alert failure evaluation failed", err)
	}
}

func (e *Engine) evaluate(
	ctx context.Context,
	workspaceID string,
	credential model.Credential,
	snapshot *model.Snapshot,
	failureKind string,
	consecutiveRateLimits int,
	httpStatus int,
) error {
	if workspaceID == "" {
		workspaceID = credential.WorkspaceID
	}
	channels, err := e.enabledChannels(ctx, workspaceID)
	if err != nil {
		return err
	}
	if len(channels) == 0 {
		// No delivery target: do not evaluate or write history, so enabling a
		// channel later can still alert for the current cycle.
		return nil
	}
	rules, err := e.loadRules(ctx, workspaceID, credential.ID)
	if err != nil {
		return err
	}
	if len(rules) == 0 {
		return nil
	}
	now := e.now()
	var items []pendingAlert
	if snapshot != nil {
		items = e.collectSnapshotItems(ctx, credential, *snapshot, rules, now)
	} else {
		items = e.collectFailureItems(credential, failureKind, consecutiveRateLimits, httpStatus, rules, now)
	}
	items = dedupeItems(items)
	if len(items) == 0 {
		return nil
	}

	allowed := make([]pendingAlert, 0, len(items))
	for _, item := range items {
		decision := e.decide(ctx, workspaceID, credential.ID, item, now)
		if decision.silent {
			continue
		}
		if decision.suppressReason != "" {
			recordSuppressed(ctx, e, workspaceID, credential.ID, item, decision.suppressReason, now)
			continue
		}
		if decision.deliver {
			allowed = append(allowed, item)
		}
	}
	if len(allowed) == 0 {
		return nil
	}
	return e.deliver(ctx, workspaceID, credential, allowed, channels, now)
}

func (e *Engine) loadRules(ctx context.Context, workspaceID, credentialID string) ([]parsedRule, error) {
	records, err := e.store.ListApplicableAlertRules(ctx, workspaceID, credentialID)
	if err != nil {
		return nil, err
	}
	groups := make(map[string][]parsedRule)
	for _, record := range records {
		threshold := Threshold{}
		if strings.TrimSpace(record.ThresholdJSON) != "" {
			if err := json.Unmarshal([]byte(record.ThresholdJSON), &threshold); err != nil {
				LogError("alert rule threshold is invalid; skipped", err)
				continue
			}
		}
		quiet := DefaultQuietHours()
		if record.QuietHoursJSON != nil && strings.TrimSpace(*record.QuietHoursJSON) != "" {
			if err := json.Unmarshal([]byte(*record.QuietHoursJSON), &quiet); err != nil {
				LogError("alert rule quiet hours are invalid; using defaults", err)
				quiet = DefaultQuietHours()
			} else if quiet.AllowCritical == nil {
				allow := true
				quiet.AllowCritical = &allow
			}
		}
		groups[record.RuleType] = append(groups[record.RuleType], parsedRule{
			record:    record,
			threshold: threshold,
			quiet:     quiet,
		})
	}

	// A credential-specific rule overrides every global rule of the same type.
	selected := make([]parsedRule, 0, len(records))
	for _, ruleType := range ValidRuleTypes {
		group := groups[ruleType]
		if len(group) == 0 {
			continue
		}
		specific := make([]parsedRule, 0, len(group))
		globals := make([]parsedRule, 0, len(group))
		for _, rule := range group {
			if rule.record.CredentialID != nil {
				specific = append(specific, rule)
			} else {
				globals = append(globals, rule)
			}
		}
		if len(specific) > 0 {
			selected = append(selected, specific...)
		} else {
			selected = append(selected, globals...)
		}
	}
	return selected, nil
}

func (e *Engine) collectSnapshotItems(
	ctx context.Context,
	credential model.Credential,
	snapshot model.Snapshot,
	rules []parsedRule,
	now time.Time,
) []pendingAlert {
	items := make([]pendingAlert, 0)
	for _, rule := range rules {
		switch rule.record.RuleType {
		case RuleQuotaPercent:
			items = append(items, e.quotaItems(ctx, credential, snapshot, rule, now)...)
		case RuleBalanceBelow:
			items = append(items, e.balanceItems(ctx, credential, snapshot, rule, now)...)
		case RuleResetWarning:
			items = append(items, resetWarningItems(snapshot, rule, now)...)
		case RulePlanExpiry:
			items = append(items, planExpiryItems(snapshot, rule, now)...)
		}
	}
	return items
}

func (e *Engine) quotaItems(
	ctx context.Context,
	credential model.Credential,
	snapshot model.Snapshot,
	rule parsedRule,
	now time.Time,
) []pendingAlert {
	items := make([]pendingAlert, 0)
	for _, metric := range snapshot.Metrics {
		if metric.Semantic != model.SemanticUsedQuota || metric.UsedPercent == nil {
			continue
		}
		percent := *metric.UsedPercent
		warning := DefaultWarningPercent
		if rule.threshold.Warning != nil {
			warning = *rule.threshold.Warning
		}
		critical := DefaultCriticalPercent
		if rule.threshold.Critical != nil {
			critical = *rule.threshold.Critical
		}
		if override, ok := rule.threshold.MetricOverrides[metric.ID]; ok {
			if override.Warning != nil {
				warning = *override.Warning
			}
			if override.Critical != nil {
				critical = *override.Critical
			}
		}
		severity := Severity("")
		switch {
		case percent >= critical:
			severity = SeverityCritical
		case percent >= warning:
			severity = SeverityWarning
		}
		cycleKey := quotaCycleKey(metric.ResetAt, now, e.loc)
		if severity != "" {
			label := metricLabel(metric)
			if !strings.HasSuffix(label, "量") && !strings.HasSuffix(label, "额度") {
				label += " 用量"
			}
			items = append(items, pendingAlert{
				rule:     rule.record,
				quiet:    rule.quiet,
				ruleType: rule.record.RuleType,
				metricID: metric.ID,
				severity: severity,
				cycleKey: cycleKey,
				line:     fmt.Sprintf("%s %s%%（%s）", label, percentText(percent), severityLabel(severity)),
			})
		}
		if severity == "" {
			recoveryEnqueued := false
			if percent <= RecoveryPercent && rule.threshold.NotifyRecovery {
				prev, prevErr := e.store.LatestUnrecoveredCriticalAlert(ctx, credential.WorkspaceID, credential.ID, metric.ID)
				if prevErr == nil && prev != nil {
					recoveryCycle := "recovery:" + prev.CycleKey
					already, dupErr := e.store.HasDeliveredAlert(ctx, credential.WorkspaceID, credential.ID, metric.ID, recoveryCycle, string(SeverityInfo))
					if dupErr == nil && !already {
						recoveryEnqueued = true
						items = append(items, pendingAlert{
							rule:     rule.record,
							quiet:    rule.quiet,
							ruleType: rule.record.RuleType,
							metricID: metric.ID,
							severity: SeverityInfo,
							cycleKey: recoveryCycle,
							line:     fmt.Sprintf("%s 已恢复至 %s%%", metricLabel(metric), percentText(percent)),
						})
					}
				}
			}
			if !recoveryEnqueued && (!rule.threshold.NotifyRecovery || percent <= RecoveryPercent) {
				_ = e.store.MarkAlertsRecovered(ctx, credential.WorkspaceID, credential.ID, metric.ID, now.Unix())
			}
		}
	}
	return items
}

func (e *Engine) balanceItems(
	ctx context.Context,
	credential model.Credential,
	snapshot model.Snapshot,
	rule parsedRule,
	now time.Time,
) []pendingAlert {
	items := make([]pendingAlert, 0)
	currencyFilter := strings.ToUpper(strings.TrimSpace(rule.threshold.Currency))
	for _, metric := range snapshot.Metrics {
		if metric.Semantic != model.SemanticBalance || metric.BalanceValue == nil {
			continue
		}
		currency := strings.ToUpper(metric.Currency)
		if currencyFilter != "" && currency != currencyFilter {
			continue
		}
		reasons := make([]string, 0, 2)
		balance := *metric.BalanceValue
		if rule.threshold.MinBalance != nil && balance < *rule.threshold.MinBalance {
			currencySuffix := ""
			if currency != "" {
				currencySuffix = " " + currency
			}
			reasons = append(reasons, fmt.Sprintf("%s%s 低于 %s", amountText(balance), currencySuffix, amountText(*rule.threshold.MinBalance)))
		}
		if rule.threshold.ETADays != nil && e.eta != nil {
			eta, err := e.eta.BalanceETA(ctx, credential.WorkspaceID, credential.ID, metric.ID, metric.Currency, metric.BalanceValue, now)
			if err == nil && eta != nil && eta.EstimatedRemainingDays != nil && *eta.EstimatedRemainingDays <= *rule.threshold.ETADays {
				reasons = append(reasons, fmt.Sprintf("预计 %d 天耗尽", *eta.EstimatedRemainingDays))
			}
		}
		if len(reasons) == 0 {
			continue
		}
		items = append(items, pendingAlert{
			rule:     rule.record,
			quiet:    rule.quiet,
			ruleType: rule.record.RuleType,
			metricID: metric.ID,
			severity: SeverityWarning,
			cycleKey: "balance:" + now.In(e.loc).Format("2006-01-02"),
			line:     metricLabel(metric) + "：" + strings.Join(reasons, "，"),
		})
	}
	return items
}

func resetWarningItems(snapshot model.Snapshot, rule parsedRule, now time.Time) []pendingAlert {
	if rule.threshold.MinutesBefore == nil {
		return nil
	}
	items := make([]pendingAlert, 0)
	minPercent := 0.0
	if rule.threshold.MinPercent != nil {
		minPercent = *rule.threshold.MinPercent
	}
	for _, metric := range snapshot.Metrics {
		if metric.Semantic != model.SemanticUsedQuota || metric.ResetAt == nil || metric.UsedPercent == nil {
			continue
		}
		remaining := *metric.ResetAt - now.Unix()
		if remaining <= 0 || remaining > int64(*rule.threshold.MinutesBefore)*60 {
			continue
		}
		if *metric.UsedPercent < minPercent {
			continue
		}
		items = append(items, pendingAlert{
			rule:     rule.record,
			quiet:    rule.quiet,
			ruleType: rule.record.RuleType,
			metricID: metric.ID,
			severity: SeverityWarning,
			cycleKey: "reset:" + strconv.FormatInt(*metric.ResetAt, 10),
			line: fmt.Sprintf("%s 将在 %s 后重置（已用 %s%%）", metricLabel(metric),
				remainingText(remaining), percentText(*metric.UsedPercent)),
		})
	}
	return items
}

func planExpiryItems(snapshot model.Snapshot, rule parsedRule, now time.Time) []pendingAlert {
	if snapshot.SubscriptionEndAt == nil {
		return nil
	}
	criticalHours := 24
	if rule.threshold.CriticalHours != nil {
		criticalHours = *rule.threshold.CriticalHours
	}
	warningDays := 3
	if rule.threshold.WarningDays != nil {
		warningDays = *rule.threshold.WarningDays
	}
	remaining := *snapshot.SubscriptionEndAt - now.Unix()
	severity := Severity("")
	switch {
	case remaining <= int64(criticalHours)*3600:
		severity = SeverityCritical
	case remaining <= int64(warningDays)*86400:
		severity = SeverityWarning
	default:
		return nil
	}
	detail := remainingText(remaining) + "后到期"
	if remaining <= 0 {
		detail = "套餐已到期"
	}
	return []pendingAlert{{
		rule:     rule.record,
		quiet:    rule.quiet,
		ruleType: rule.record.RuleType,
		metricID: "subscription",
		severity: severity,
		cycleKey: "expiry:" + strconv.FormatInt(*snapshot.SubscriptionEndAt, 10),
		line:     fmt.Sprintf("%s（%s）", detail, severityLabel(severity)),
	}}
}

func (e *Engine) collectFailureItems(
	credential model.Credential,
	failureKind string,
	consecutiveRateLimits int,
	httpStatus int,
	rules []parsedRule,
	now time.Time,
) []pendingAlert {
	items := make([]pendingAlert, 0)
	day := now.In(e.loc).Format("2006-01-02")
	for _, rule := range rules {
		switch rule.record.RuleType {
		case RuleAuthFailed:
			if failureKind != "unauthorized" {
				continue
			}
			items = append(items, pendingAlert{
				rule:     rule.record,
				quiet:    rule.quiet,
				ruleType: rule.record.RuleType,
				metricID: "auth",
				severity: SeverityCritical,
				cycleKey: "auth:" + day,
				line:     fmt.Sprintf("凭证认证失效（HTTP %d），已自动暂停采集", httpStatus),
			})
		case RuleRateLimitStreak:
			if failureKind != "rate_limited" {
				continue
			}
			streak := 3
			if rule.threshold.Streak != nil {
				streak = *rule.threshold.Streak
			}
			if consecutiveRateLimits < streak {
				continue
			}
			items = append(items, pendingAlert{
				rule:     rule.record,
				quiet:    rule.quiet,
				ruleType: rule.record.RuleType,
				metricID: "rate-limit",
				severity: SeverityWarning,
				cycleKey: "rate:" + day,
				line:     fmt.Sprintf("连续 %d 次请求被限流（HTTP 429）", consecutiveRateLimits),
			})
		}
	}
	return items
}

func dedupeItems(items []pendingAlert) []pendingAlert {
	seen := make(map[string]bool, len(items))
	result := make([]pendingAlert, 0, len(items))
	for _, item := range items {
		key := item.metricID + "|" + item.cycleKey + "|" + string(item.severity)
		if seen[key] {
			continue
		}
		seen[key] = true
		result = append(result, item)
	}
	return result
}

func (e *Engine) decide(ctx context.Context, workspaceID, credentialID string, item pendingAlert, now time.Time) decision {
	delivered, err := e.store.HasDeliveredAlert(ctx, workspaceID, credentialID, item.metricID, item.cycleKey, string(item.severity))
	if err != nil {
		LogError("alert dedup query failed", err)
		return decision{silent: true}
	}
	if delivered {
		return decision{silent: true}
	}
	switch item.severity {
	case SeverityWarning:
		// Never downgrade: a cycle that already delivered a critical must not
		// also emit a warning.
		anyDelivered, err := e.store.HasAnyDeliveredAlert(ctx, workspaceID, credentialID, item.metricID, item.cycleKey)
		if err != nil {
			LogError("alert cycle dedup query failed", err)
			return decision{silent: true}
		}
		if anyDelivered {
			return decision{silent: true}
		}
		if quietActive(item.quiet, now, e.loc) {
			return decision{suppressReason: "quiet_hours"}
		}
		if item.rule.CooldownSec > 0 {
			last, err := e.store.LatestAlertDeliveryAt(ctx, workspaceID, credentialID, item.rule.ID)
			if err != nil {
				LogError("alert cooldown query failed", err)
				return decision{silent: true}
			}
			if last > 0 && now.Unix()-last < int64(item.rule.CooldownSec) {
				return decision{suppressReason: "cooldown"}
			}
		}
		if e.globalCooldown > 0 {
			last, err := e.store.LatestCredentialAlertAt(ctx, workspaceID, credentialID)
			if err != nil {
				LogError("alert global cooldown query failed", err)
				return decision{silent: true}
			}
			if last > 0 && now.Sub(time.Unix(last, 0)) < e.globalCooldown {
				return decision{suppressReason: "global_cooldown"}
			}
		}
	case SeverityCritical:
		if quietActive(item.quiet, now, e.loc) && !item.quiet.AllowsCritical() {
			return decision{suppressReason: "quiet_hours"}
		}
	}
	return decision{deliver: true}
}

type channelRuntime struct {
	record   storage.AlertChannel
	config   map[string]any
	notifier Notifier
}

func (e *Engine) enabledChannels(ctx context.Context, workspaceID string) ([]channelRuntime, error) {
	records, err := e.store.ListAlertChannels(ctx, workspaceID)
	if err != nil {
		return nil, err
	}
	channels := make([]channelRuntime, 0, len(records))
	for _, record := range records {
		if !record.Enabled {
			continue
		}
		notifier, ok := e.notifiers[record.Type]
		if !ok {
			continue
		}
		config, err := e.decryptConfig(record.EncryptedConfig)
		if err != nil {
			LogError("alert channel config could not be decrypted; skipped", err)
			continue
		}
		channels = append(channels, channelRuntime{record: record, config: config, notifier: notifier})
	}
	return channels, nil
}

// allowDelivery consumes one unit from the workspace's fixed-window delivery
// budget. It returns false once the workspace has reached its per-minute cap.
func (e *Engine) allowDelivery(workspaceID string, now time.Time) bool {
	windowSeconds := e.deliveryWindow
	if windowSeconds <= 0 {
		windowSeconds = defaultDeliveryWindowSeconds
	}
	maxPerWindow := e.maxDeliveriesPerWindow
	if maxPerWindow <= 0 {
		maxPerWindow = defaultDeliveriesPerWindowWorkspace
	}
	windowStart := now.Unix() / windowSeconds * windowSeconds
	e.deliveryMu.Lock()
	defer e.deliveryMu.Unlock()
	if e.deliveryWindows == nil {
		e.deliveryWindows = make(map[string]deliveryWindow)
	}
	entry := e.deliveryWindows[workspaceID]
	if entry.windowStart != windowStart {
		entry = deliveryWindow{windowStart: windowStart}
	}
	if entry.count >= maxPerWindow {
		return false
	}
	entry.count++
	e.deliveryWindows[workspaceID] = entry
	if len(e.deliveryWindows) > 4096 {
		for key, window := range e.deliveryWindows {
			if window.windowStart < windowStart {
				delete(e.deliveryWindows, key)
			}
		}
	}
	return true
}

// acquireDeliverySlot bounds concurrent outbound notifier calls process-wide.
func (e *Engine) acquireDeliverySlot(ctx context.Context) bool {
	if e.deliverySem == nil {
		return true
	}
	select {
	case e.deliverySem <- struct{}{}:
		return true
	case <-ctx.Done():
		return false
	}
}

func (e *Engine) releaseDeliverySlot() {
	if e.deliverySem != nil {
		<-e.deliverySem
	}
}

func (e *Engine) deliver(
	ctx context.Context,
	workspaceID string,
	credential model.Credential,
	items []pendingAlert,
	channels []channelRuntime,
	now time.Time,
) error {
	message := buildMessage(credential, items, now)
	results := make([]ChannelDelivery, len(channels))
	successes := 0
	var (
		wg   sync.WaitGroup
		lock sync.Mutex
	)
	for index, channel := range channels {
		delivery := ChannelDelivery{
			ID:   channel.record.ID,
			Name: channel.record.Name,
			Type: channel.record.Type,
		}
		if !e.allowDelivery(workspaceID, now) {
			delivery.Status = StatusSuppressed
			delivery.Error = "delivery_rate_limited"
			results[index] = delivery
			continue
		}
		wg.Add(1)
		go func(index int, channel channelRuntime, delivery ChannelDelivery) {
			defer wg.Done()
			if !e.acquireDeliverySlot(ctx) {
				delivery.Status = StatusSuppressed
				delivery.Error = "delivery_canceled"
				results[index] = delivery
				return
			}
			defer e.releaseDeliverySlot()
			delivery.Status = StatusSent
			sendCtx, cancel := context.WithTimeout(ctx, 20*time.Second)
			err := channel.notifier.Send(sendCtx, channel.config, message)
			cancel()
			if err != nil {
				delivery.Status = StatusFailed
				delivery.Error = truncateError(err.Error())
			} else {
				lock.Lock()
				successes++
				lock.Unlock()
			}
			results[index] = delivery
		}(index, channel, delivery)
	}
	wg.Wait()
	status := StatusFailed
	if successes > 0 {
		status = StatusSent
	} else {
		allSuppressed := len(results) > 0
		for _, delivery := range results {
			if delivery.Status != StatusSuppressed {
				allSuppressed = false
				break
			}
		}
		if allSuppressed {
			status = StatusSuppressed
		}
	}
	encoded, err := json.Marshal(results)
	if err != nil {
		encoded = []byte("[]")
	}
	for _, item := range items {
		record := storage.AlertHistoryRecord{
			RuleID:                item.rule.ID,
			CredentialID:          credential.ID,
			MetricID:              item.metricID,
			CycleKey:              item.cycleKey,
			Severity:              string(item.severity),
			Message:               item.line,
			DeliveredChannelsJSON: string(encoded),
			Status:                status,
			FiredAt:               now.Unix(),
		}
		id, err := e.store.InsertAlertHistory(ctx, workspaceID, &record)
		if err != nil {
			LogError("alert history insert failed", err)
			continue
		}
		if status == StatusSent && item.severity == SeverityInfo {
			if recErr := e.store.MarkAlertsRecovered(ctx, workspaceID, credential.ID, item.metricID, now.Unix()); recErr != nil {
				LogError("alert recovery update failed", recErr)
			}
		}
		e.publish(workspaceID, alertEvent(id, record))
	}
	return nil
}

func recordSuppressed(ctx context.Context, e *Engine, workspaceID, credentialID string, item pendingAlert, reason string, now time.Time) {
	channelsJSON, _ := json.Marshal([]ChannelDelivery{{Type: "policy", Status: StatusSuppressed, Error: reason}})
	record := storage.AlertHistoryRecord{
		RuleID:                item.rule.ID,
		CredentialID:          credentialID,
		MetricID:              item.metricID,
		CycleKey:              item.cycleKey,
		Severity:              string(item.severity),
		Message:               item.line,
		DeliveredChannelsJSON: string(channelsJSON),
		Status:                StatusSuppressed,
		FiredAt:               now.Unix(),
	}
	id, err := e.store.InsertAlertHistory(ctx, workspaceID, &record)
	if err != nil {
		LogError("alert suppression history insert failed", err)
		return
	}
	e.publish(workspaceID, alertEvent(id, record))
}

func alertEvent(id int64, record storage.AlertHistoryRecord) map[string]any {
	return map[string]any{
		"id":           id,
		"ruleId":       record.RuleID,
		"credentialId": record.CredentialID,
		"metricId":     record.MetricID,
		"severity":     record.Severity,
		"message":      record.Message,
		"status":       record.Status,
		"firedAt":      record.FiredAt,
	}
}

func (e *Engine) publish(workspaceID string, payload any) {
	if e.publisher != nil {
		e.publisher.PublishAlertFired(workspaceID, payload)
	}
}

func buildMessage(credential model.Credential, items []pendingAlert, now time.Time) Message {
	lines := make([]string, 0, len(items))
	markdownLines := make([]string, 0, len(items))
	highest := SeverityInfo
	allInfo := true
	for _, item := range items {
		lines = append(lines, "- "+item.line)
		markdownLines = append(markdownLines, "- "+item.line)
		if item.severity != SeverityInfo {
			allInfo = false
		}
		if severityRank(item.severity) > severityRank(highest) {
			highest = item.severity
		}
	}
	title := "MyToken 告警 · " + credential.Name
	if allInfo {
		title = "MyToken 恢复通知 · " + credential.Name
	}
	text := strings.Join(lines, "\n")
	markdown := "**" + title + "**\n\n" + strings.Join(markdownLines, "\n")
	return Message{
		Title:          title,
		Text:           text,
		Markdown:       markdown,
		Severity:       highest,
		CredentialID:   credential.ID,
		CredentialName: credential.Name,
		At:             now,
		FiredAt:        now.Unix(),
	}
}

func severityRank(severity Severity) int {
	switch severity {
	case SeverityCritical:
		return 2
	case SeverityWarning:
		return 1
	default:
		return 0
	}
}

func severityLabel(severity Severity) string {
	switch severity {
	case SeverityCritical:
		return "严重"
	case SeverityWarning:
		return "警告"
	default:
		return "恢复"
	}
}

func quotaCycleKey(resetAt *int64, now time.Time, loc *time.Location) string {
	if resetAt != nil && *resetAt > 0 {
		return strconv.FormatInt(*resetAt, 10)
	}
	return "day:" + now.In(loc).Format("2006-01-02")
}

func metricLabel(metric model.NormalizedUsageMetric) string {
	if strings.TrimSpace(metric.Label) != "" {
		return metric.Label
	}
	return metric.ID
}

func percentText(value float64) string {
	if math.Trunc(value) == value {
		return strconv.Itoa(int(value))
	}
	return strconv.FormatFloat(value, 'f', 1, 64)
}

func amountText(value float64) string {
	return strconv.FormatFloat(value, 'f', -1, 64)
}

func remainingText(seconds int64) string {
	if seconds <= 0 {
		return "0m"
	}
	switch {
	case seconds >= 86400:
		days := seconds / 86400
		hours := (seconds % 86400) / 3600
		if hours > 0 {
			return fmt.Sprintf("%dd %dh", days, hours)
		}
		return fmt.Sprintf("%dd", days)
	case seconds >= 3600:
		hours := seconds / 3600
		minutes := (seconds % 3600) / 60
		if minutes > 0 {
			return fmt.Sprintf("%dh %dm", hours, minutes)
		}
		return fmt.Sprintf("%dh", hours)
	default:
		return fmt.Sprintf("%dm", seconds/60)
	}
}

func truncateError(message string) string {
	message = strings.TrimSpace(message)
	if len(message) > 300 {
		message = message[:300]
	}
	return message
}
