package storage

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"strings"
)

// AlertHistoryRetention is the number of newest delivery records kept per
// workspace. The Web UI shows the most recent 200 alerts.
const AlertHistoryRetention = 200

// AlertChannel is one encrypted notification channel row. EncryptedConfig is
// an AES-256-GCM envelope; the plaintext URL/token never reaches SQLite.
type AlertChannel struct {
	ID              string
	WorkspaceID     string
	Type            string
	Name            string
	EncryptedConfig []byte
	Enabled         bool
	CreatedAt       int64
	UpdatedAt       int64
}

// AlertRule is one persisted threshold rule. CredentialID nil means a global
// rule that applies to every credential in the same workspace.
type AlertRule struct {
	ID             string
	WorkspaceID    string
	CredentialID   *string
	RuleType       string
	ThresholdJSON  string
	CooldownSec    int
	QuietHoursJSON *string
	Enabled        bool
}

// AlertHistoryRecord is one delivery attempt (sent/suppressed/failed).
type AlertHistoryRecord struct {
	ID                    int64
	WorkspaceID           string
	RuleID                string
	CredentialID          string
	MetricID              string
	CycleKey              string
	Severity              string
	Message               string
	DeliveredChannelsJSON string
	Status                string
	FiredAt               int64
}

// AlertDedupRecord stores durable alert cycle deduplication and recovery state
// independently from the 200-row alert_history retention limit.
type AlertDedupRecord struct {
	WorkspaceID  string
	CredentialID string
	MetricID     string
	CycleKey     string
	Severity     string
	RuleID       string
	Message      string
	FiredAt      int64
	RecoveredAt  *int64
}

// AlertBadgeSummary summarizes real persisted alert history so navigation
// badges never inflate from transient dashboard snapshot statuses.
type AlertBadgeSummary struct {
	ActiveAlerts    int
	HistoryCount    int
	LatestHistoryID int64
}

// CreateAlertChannel inserts an encrypted channel in workspaceID.
func (s *Store) CreateAlertChannel(ctx context.Context, workspaceID string, channel *AlertChannel) error {
	channel.WorkspaceID = workspaceID
	_, err := s.db.ExecContext(ctx, `INSERT INTO alert_channels (
		id, workspace_id, type, name, encrypted_config, is_enabled, created_at, updated_at
	) VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
		channel.ID,
		workspaceID,
		channel.Type,
		channel.Name,
		channel.EncryptedConfig,
		boolInt(channel.Enabled),
		channel.CreatedAt,
		channel.UpdatedAt,
	)
	if err != nil {
		return fmt.Errorf("create alert channel: %w", err)
	}
	return nil
}

// UpdateAlertChannel rewrites a channel owned by workspaceID. It returns
// sql.ErrNoRows when the ID is unknown in that workspace.
func (s *Store) UpdateAlertChannel(ctx context.Context, workspaceID string, channel *AlertChannel) error {
	result, err := s.db.ExecContext(ctx, `UPDATE alert_channels SET
		type = ?, name = ?, encrypted_config = ?, is_enabled = ?, updated_at = ?
		WHERE id = ? AND workspace_id = ?`,
		channel.Type,
		channel.Name,
		channel.EncryptedConfig,
		boolInt(channel.Enabled),
		channel.UpdatedAt,
		channel.ID,
		workspaceID,
	)
	if err != nil {
		return fmt.Errorf("update alert channel: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("update alert channel rows: %w", err)
	}
	if affected == 0 {
		return sql.ErrNoRows
	}
	channel.WorkspaceID = workspaceID
	return nil
}

// DeleteAlertChannel removes one channel owned by workspaceID.
func (s *Store) DeleteAlertChannel(ctx context.Context, workspaceID, id string) error {
	result, err := s.db.ExecContext(ctx, `DELETE FROM alert_channels WHERE id = ? AND workspace_id = ?`, id, workspaceID)
	if err != nil {
		return fmt.Errorf("delete alert channel: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("delete alert channel rows: %w", err)
	}
	if affected == 0 {
		return sql.ErrNoRows
	}
	return nil
}

const alertChannelSelect = `SELECT id, workspace_id, type, name, encrypted_config, is_enabled, created_at, updated_at
	FROM alert_channels`

func scanAlertChannel(row rowScanner) (*AlertChannel, error) {
	var channel AlertChannel
	var enabled int
	if err := row.Scan(
		&channel.ID,
		&channel.WorkspaceID,
		&channel.Type,
		&channel.Name,
		&channel.EncryptedConfig,
		&enabled,
		&channel.CreatedAt,
		&channel.UpdatedAt,
	); err != nil {
		return nil, err
	}
	channel.Enabled = enabled != 0
	return &channel, nil
}

// GetAlertChannel loads one channel scoped to workspaceID.
func (s *Store) GetAlertChannel(ctx context.Context, workspaceID, id string) (*AlertChannel, error) {
	row := s.db.QueryRowContext(ctx, alertChannelSelect+` WHERE id = ? AND workspace_id = ?`, id, workspaceID)
	channel, err := scanAlertChannel(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load alert channel: %w", err)
	}
	return channel, nil
}

// ListAlertChannels loads every channel in workspaceID ordered by creation time.
func (s *Store) ListAlertChannels(ctx context.Context, workspaceID string) ([]AlertChannel, error) {
	rows, err := s.db.QueryContext(ctx, alertChannelSelect+` WHERE workspace_id = ? ORDER BY created_at ASC, id ASC`, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("list alert channels: %w", err)
	}
	defer rows.Close()

	channels := make([]AlertChannel, 0)
	for rows.Next() {
		channel, err := scanAlertChannel(rows)
		if err != nil {
			return nil, fmt.Errorf("scan alert channel: %w", err)
		}
		channels = append(channels, *channel)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate alert channels: %w", err)
	}
	return channels, nil
}

// CreateAlertRule inserts a threshold rule in workspaceID.
func (s *Store) CreateAlertRule(ctx context.Context, workspaceID string, rule *AlertRule) error {
	rule.WorkspaceID = workspaceID
	_, err := s.db.ExecContext(ctx, `INSERT INTO alert_rules (
		id, workspace_id, credential_id, rule_type, threshold_json, cooldown_sec, quiet_hours_json, is_enabled
	) VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
		rule.ID,
		workspaceID,
		optionalString(rule.CredentialID),
		rule.RuleType,
		rule.ThresholdJSON,
		rule.CooldownSec,
		optionalString(rule.QuietHoursJSON),
		boolInt(rule.Enabled),
	)
	if err != nil {
		return fmt.Errorf("create alert rule: %w", err)
	}
	return nil
}

// UpdateAlertRule rewrites a rule owned by workspaceID.
func (s *Store) UpdateAlertRule(ctx context.Context, workspaceID string, rule *AlertRule) error {
	result, err := s.db.ExecContext(ctx, `UPDATE alert_rules SET
		credential_id = ?, rule_type = ?, threshold_json = ?, cooldown_sec = ?,
		quiet_hours_json = ?, is_enabled = ?
		WHERE id = ? AND workspace_id = ?`,
		optionalString(rule.CredentialID),
		rule.RuleType,
		rule.ThresholdJSON,
		rule.CooldownSec,
		optionalString(rule.QuietHoursJSON),
		boolInt(rule.Enabled),
		rule.ID,
		workspaceID,
	)
	if err != nil {
		return fmt.Errorf("update alert rule: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("update alert rule rows: %w", err)
	}
	if affected == 0 {
		return sql.ErrNoRows
	}
	rule.WorkspaceID = workspaceID
	return nil
}

// DeleteAlertRule removes one rule owned by workspaceID.
func (s *Store) DeleteAlertRule(ctx context.Context, workspaceID, id string) error {
	result, err := s.db.ExecContext(ctx, `DELETE FROM alert_rules WHERE id = ? AND workspace_id = ?`, id, workspaceID)
	if err != nil {
		return fmt.Errorf("delete alert rule: %w", err)
	}
	affected, err := result.RowsAffected()
	if err != nil {
		return fmt.Errorf("delete alert rule rows: %w", err)
	}
	if affected == 0 {
		return sql.ErrNoRows
	}
	return nil
}

const alertRuleSelect = `SELECT id, workspace_id, credential_id, rule_type, threshold_json, cooldown_sec,
	quiet_hours_json, is_enabled FROM alert_rules`

func scanAlertRule(row rowScanner) (*AlertRule, error) {
	var rule AlertRule
	var credentialID, quietHours sql.NullString
	var enabled int
	if err := row.Scan(
		&rule.ID,
		&rule.WorkspaceID,
		&credentialID,
		&rule.RuleType,
		&rule.ThresholdJSON,
		&rule.CooldownSec,
		&quietHours,
		&enabled,
	); err != nil {
		return nil, err
	}
	if credentialID.Valid && credentialID.String != "" {
		value := credentialID.String
		rule.CredentialID = &value
	}
	if quietHours.Valid {
		value := quietHours.String
		rule.QuietHoursJSON = &value
	}
	rule.Enabled = enabled != 0
	return &rule, nil
}

// GetAlertRule loads one rule scoped to workspaceID.
func (s *Store) GetAlertRule(ctx context.Context, workspaceID, id string) (*AlertRule, error) {
	row := s.db.QueryRowContext(ctx, alertRuleSelect+` WHERE id = ? AND workspace_id = ?`, id, workspaceID)
	rule, err := scanAlertRule(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load alert rule: %w", err)
	}
	return rule, nil
}

// ListAlertRules loads every rule in workspaceID ordered by type and creation order.
func (s *Store) ListAlertRules(ctx context.Context, workspaceID string) ([]AlertRule, error) {
	rows, err := s.db.QueryContext(ctx, alertRuleSelect+` WHERE workspace_id = ? ORDER BY rule_type ASC, rowid ASC`, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("list alert rules: %w", err)
	}
	defer rows.Close()

	rules := make([]AlertRule, 0)
	for rows.Next() {
		rule, err := scanAlertRule(rows)
		if err != nil {
			return nil, fmt.Errorf("scan alert rule: %w", err)
		}
		rules = append(rules, *rule)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate alert rules: %w", err)
	}
	return rules, nil
}

// ListApplicableAlertRules returns enabled global rules plus the credential's
// own enabled rules from the same workspace.
func (s *Store) ListApplicableAlertRules(ctx context.Context, workspaceID, credentialID string) ([]AlertRule, error) {
	rows, err := s.db.QueryContext(ctx, alertRuleSelect+` WHERE workspace_id = ? AND is_enabled = 1
		AND (credential_id IS NULL OR credential_id = ?)`, workspaceID, credentialID)
	if err != nil {
		return nil, fmt.Errorf("list applicable alert rules: %w", err)
	}
	defer rows.Close()

	rules := make([]AlertRule, 0)
	for rows.Next() {
		rule, err := scanAlertRule(rows)
		if err != nil {
			return nil, fmt.Errorf("scan applicable alert rule: %w", err)
		}
		rules = append(rules, *rule)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate applicable alert rules: %w", err)
	}
	return rules, nil
}

// InsertAlertHistory appends one delivery record (merging repeated suppressed
// records for the same cycle in place), synchronizes alert_dedup when sent, and
// trims workspaceID's table to AlertHistoryRetention rows while preserving sent
// entries over suppressed/failed entries.
func (s *Store) InsertAlertHistory(ctx context.Context, workspaceID string, record *AlertHistoryRecord) (int64, error) {
	record.WorkspaceID = workspaceID
	var id int64
	err := s.WithTx(ctx, func(tx *Tx) error {
		if record.Status == "suppressed" {
			var existingID int64
			findErr := tx.QueryRowContext(ctx, `SELECT id FROM alert_history
				WHERE workspace_id = ? AND rule_id = ? AND credential_id = ? AND metric_id = ? AND cycle_key = ? AND severity = ? AND status = 'suppressed'
				ORDER BY id DESC LIMIT 1`,
				workspaceID, record.RuleID, record.CredentialID, record.MetricID, record.CycleKey, record.Severity,
			).Scan(&existingID)
			if findErr == nil {
				if _, updErr := tx.ExecContext(ctx, `UPDATE alert_history
					SET message = ?, delivered_channels_json = ?, fired_at = ?
					WHERE id = ? AND workspace_id = ?`,
					record.Message, record.DeliveredChannelsJSON, record.FiredAt, existingID, workspaceID,
				); updErr != nil {
					return fmt.Errorf("update suppressed alert history: %w", updErr)
				}
				record.ID = existingID
				id = existingID
				return nil
			}
			if !errors.Is(findErr, sql.ErrNoRows) {
				return fmt.Errorf("lookup suppressed alert history: %w", findErr)
			}
		}

		result, execErr := tx.ExecContext(ctx, `INSERT INTO alert_history (
			workspace_id, rule_id, credential_id, metric_id, cycle_key, severity, message,
			delivered_channels_json, status, fired_at
		) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
			workspaceID,
			record.RuleID,
			record.CredentialID,
			record.MetricID,
			record.CycleKey,
			record.Severity,
			record.Message,
			record.DeliveredChannelsJSON,
			record.Status,
			record.FiredAt,
		)
		if execErr != nil {
			return fmt.Errorf("insert alert history: %w", execErr)
		}
		insertedID, idErr := result.LastInsertId()
		if idErr != nil {
			return fmt.Errorf("read alert history id: %w", idErr)
		}
		id = insertedID
		record.ID = insertedID

		if record.Status == "sent" {
			var recoveredAt any
			if record.Severity != "warning" && record.Severity != "critical" {
				recoveredAt = record.FiredAt
			}
			if _, dedupErr := tx.ExecContext(ctx, `INSERT INTO alert_dedup (
					workspace_id, credential_id, metric_id, cycle_key, severity, rule_id, message, fired_at, recovered_at
				) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT(credential_id, metric_id, cycle_key, severity) DO UPDATE SET
					workspace_id = excluded.workspace_id,
					rule_id = excluded.rule_id,
					message = excluded.message,
					fired_at = excluded.fired_at,
					recovered_at = excluded.recovered_at`,
				workspaceID,
				record.CredentialID,
				record.MetricID,
				record.CycleKey,
				record.Severity,
				record.RuleID,
				record.Message,
				record.FiredAt,
				recoveredAt,
			); dedupErr != nil {
				return fmt.Errorf("upsert alert dedup: %w", dedupErr)
			}
		}

		if _, trimErr := tx.ExecContext(ctx, `DELETE FROM alert_history WHERE workspace_id = ? AND id NOT IN (
			SELECT id FROM alert_history WHERE workspace_id = ?
			ORDER BY CASE WHEN status = 'sent' THEN 0 ELSE 1 END ASC, id DESC
			LIMIT ?)`, workspaceID, workspaceID, AlertHistoryRetention); trimErr != nil {
			return fmt.Errorf("trim alert history: %w", trimErr)
		}
		return nil
	})
	if err != nil {
		return 0, err
	}
	return id, nil
}

const alertHistorySelect = `SELECT id, workspace_id, rule_id, credential_id, metric_id, cycle_key,
	severity, message, delivered_channels_json, status, fired_at FROM alert_history`

func scanAlertHistory(row rowScanner) (*AlertHistoryRecord, error) {
	var record AlertHistoryRecord
	if err := row.Scan(
		&record.ID,
		&record.WorkspaceID,
		&record.RuleID,
		&record.CredentialID,
		&record.MetricID,
		&record.CycleKey,
		&record.Severity,
		&record.Message,
		&record.DeliveredChannelsJSON,
		&record.Status,
		&record.FiredAt,
	); err != nil {
		return nil, err
	}
	return &record, nil
}

// ListAlertHistory returns newest-first delivery records for workspaceID.
func (s *Store) ListAlertHistory(ctx context.Context, workspaceID string, limit int) ([]AlertHistoryRecord, error) {
	if limit <= 0 || limit > AlertHistoryRetention {
		limit = AlertHistoryRetention
	}
	rows, err := s.db.QueryContext(ctx, alertHistorySelect+` WHERE workspace_id = ? ORDER BY id DESC LIMIT ?`, workspaceID, limit)
	if err != nil {
		return nil, fmt.Errorf("list alert history: %w", err)
	}
	defer rows.Close()

	records := make([]AlertHistoryRecord, 0)
	for rows.Next() {
		record, err := scanAlertHistory(rows)
		if err != nil {
			return nil, fmt.Errorf("scan alert history: %w", err)
		}
		records = append(records, *record)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate alert history: %w", err)
	}
	return records, nil
}

// ListAlertHistoryForCredential returns newest-first delivery records for one
// credential inside workspaceID.
func (s *Store) ListAlertHistoryForCredential(ctx context.Context, workspaceID, credentialID string, limit int) ([]AlertHistoryRecord, error) {
	if limit <= 0 || limit > AlertHistoryRetention {
		limit = 20
	}
	rows, err := s.db.QueryContext(ctx, alertHistorySelect+` WHERE workspace_id = ? AND credential_id = ? ORDER BY id DESC LIMIT ?`, workspaceID, credentialID, limit)
	if err != nil {
		return nil, fmt.Errorf("list credential alert history: %w", err)
	}
	defer rows.Close()

	records := make([]AlertHistoryRecord, 0)
	for rows.Next() {
		record, err := scanAlertHistory(rows)
		if err != nil {
			return nil, fmt.Errorf("scan credential alert history: %w", err)
		}
		records = append(records, *record)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate credential alert history: %w", err)
	}
	return records, nil
}

// HasDeliveredAlert reports whether an alert with the exact severity was
// delivered (status sent) for the credential/metric/cycle dedup key.
func (s *Store) HasDeliveredAlert(ctx context.Context, workspaceID, credentialID, metricID, cycleKey, severity string) (bool, error) {
	var exists int
	err := s.db.QueryRowContext(ctx, `SELECT EXISTS(
		SELECT 1 FROM alert_dedup
		WHERE workspace_id = ? AND credential_id = ? AND metric_id = ? AND cycle_key = ? AND severity = ?)`,
		workspaceID, credentialID, metricID, cycleKey, severity).Scan(&exists)
	if err != nil {
		return false, fmt.Errorf("check alert dedup: %w", err)
	}
	return exists != 0, nil
}

// HasAnyDeliveredAlert reports whether any severity was delivered for the
// credential/metric/cycle.
func (s *Store) HasAnyDeliveredAlert(ctx context.Context, workspaceID, credentialID, metricID, cycleKey string) (bool, error) {
	var exists int
	err := s.db.QueryRowContext(ctx, `SELECT EXISTS(
		SELECT 1 FROM alert_dedup
		WHERE workspace_id = ? AND credential_id = ? AND metric_id = ? AND cycle_key = ?)`,
		workspaceID, credentialID, metricID, cycleKey).Scan(&exists)
	if err != nil {
		return false, fmt.Errorf("check alert cycle dedup: %w", err)
	}
	return exists != 0, nil
}

// LatestUnrecoveredCriticalAlert returns the most recent unrecovered critical
// alert for one credential and metric regardless of cycle key, enabling
// recovery notifications across billing/window resets.
func (s *Store) LatestUnrecoveredCriticalAlert(ctx context.Context, workspaceID, credentialID, metricID string) (*AlertDedupRecord, error) {
	row := s.db.QueryRowContext(ctx, `SELECT workspace_id, credential_id, metric_id, cycle_key, severity, rule_id, message, fired_at, recovered_at
		FROM alert_dedup
		WHERE workspace_id = ? AND credential_id = ? AND metric_id = ? AND severity = 'critical' AND recovered_at IS NULL
		ORDER BY fired_at DESC LIMIT 1`, workspaceID, credentialID, metricID)
	record, err := scanAlertDedup(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("query unrecovered critical alert: %w", err)
	}
	return record, nil
}

// MarkAlertsRecovered marks all unrecovered warning/critical dedup rows for
// (credentialID, metricID) in workspaceID as recovered.
func (s *Store) MarkAlertsRecovered(ctx context.Context, workspaceID, credentialID, metricID string, recoveredAt int64) error {
	if _, err := s.db.ExecContext(ctx, `UPDATE alert_dedup
		SET recovered_at = ?
		WHERE workspace_id = ? AND credential_id = ? AND metric_id = ? AND severity IN ('warning', 'critical') AND recovered_at IS NULL`,
		recoveredAt, workspaceID, credentialID, metricID); err != nil {
		return fmt.Errorf("mark alerts recovered: %w", err)
	}
	return nil
}

// ListActiveUnrecoveredAlerts returns every unrecovered warning/critical alert
// record in workspaceID ordered newest first.
func (s *Store) ListActiveUnrecoveredAlerts(ctx context.Context, workspaceID string) ([]AlertDedupRecord, error) {
	rows, err := s.db.QueryContext(ctx, `SELECT workspace_id, credential_id, metric_id, cycle_key, severity, rule_id, message, fired_at, recovered_at
		FROM alert_dedup
		WHERE workspace_id = ? AND recovered_at IS NULL AND severity IN ('warning', 'critical')
		ORDER BY fired_at DESC`, workspaceID)
	if err != nil {
		return nil, fmt.Errorf("list active unrecovered alerts: %w", err)
	}
	defer rows.Close()

	records := make([]AlertDedupRecord, 0)
	for rows.Next() {
		record, err := scanAlertDedup(rows)
		if err != nil {
			return nil, fmt.Errorf("scan active unrecovered alert: %w", err)
		}
		records = append(records, *record)
	}
	if err := rows.Err(); err != nil {
		return nil, fmt.Errorf("iterate active unrecovered alerts: %w", err)
	}
	return records, nil
}

func scanAlertDedup(row rowScanner) (*AlertDedupRecord, error) {
	var record AlertDedupRecord
	var recoveredAt sql.NullInt64
	if err := row.Scan(
		&record.WorkspaceID,
		&record.CredentialID,
		&record.MetricID,
		&record.CycleKey,
		&record.Severity,
		&record.RuleID,
		&record.Message,
		&record.FiredAt,
		&recoveredAt,
	); err != nil {
		return nil, err
	}
	if recoveredAt.Valid {
		value := recoveredAt.Int64
		record.RecoveredAt = &value
	}
	return &record, nil
}

// LatestAlertDeliveryAt returns the newest sent/failed timestamp for one rule
// and credential (0 when there is none).
func (s *Store) LatestAlertDeliveryAt(ctx context.Context, workspaceID, credentialID, ruleID string) (int64, error) {
	var firedAt sql.NullInt64
	err := s.db.QueryRowContext(ctx, `SELECT MAX(fired_at) FROM alert_history
		WHERE workspace_id = ? AND credential_id = ? AND rule_id = ?
		AND status IN ('sent', 'failed')`, workspaceID, credentialID, ruleID).Scan(&firedAt)
	if err != nil {
		return 0, fmt.Errorf("read latest rule delivery: %w", err)
	}
	if !firedAt.Valid {
		return 0, nil
	}
	return firedAt.Int64, nil
}

// LatestCredentialAlertAt returns the newest sent/failed timestamp across all
// rules for a credential (0 when there is none). The engine uses it for the
// global cooldown.
func (s *Store) LatestCredentialAlertAt(ctx context.Context, workspaceID, credentialID string) (int64, error) {
	var firedAt sql.NullInt64
	err := s.db.QueryRowContext(ctx, `SELECT MAX(fired_at) FROM alert_history
		WHERE workspace_id = ? AND credential_id = ? AND status IN ('sent', 'failed')`, workspaceID, credentialID).Scan(&firedAt)
	if err != nil {
		return 0, fmt.Errorf("read latest credential delivery: %w", err)
	}
	if !firedAt.Valid {
		return 0, nil
	}
	return firedAt.Int64, nil
}

func optionalString(value *string) any {
	if value == nil {
		return nil
	}
	return *value
}

// AlertBadgeSummary counts real persisted unrecovered alerts backed by
// alert_history (plus recent failed deliveries without a dedup record) inside
// workspaceID. When alert_history is empty, ActiveAlerts is strictly 0.
func (s *Store) AlertBadgeSummary(
	ctx context.Context,
	workspaceID string,
	restricted bool,
	allowedCredentialIDs []string,
	failedWindowSince int64,
) (AlertBadgeSummary, error) {
	if restricted && len(allowedCredentialIDs) == 0 {
		return AlertBadgeSummary{}, nil
	}

	var inClause string
	var idArgs []any
	if restricted {
		inClause = strings.Repeat("?,", len(allowedCredentialIDs)-1) + "?"
		idArgs = make([]any, 0, len(allowedCredentialIDs))
		for _, id := range allowedCredentialIDs {
			idArgs = append(idArgs, id)
		}
	}

	var summary AlertBadgeSummary
	countArgs := make([]any, 0, 1+len(idArgs))
	countArgs = append(countArgs, workspaceID)
	countQuery := `SELECT COUNT(*), COALESCE(MAX(id), 0) FROM alert_history WHERE workspace_id = ?`
	if restricted {
		countQuery += ` AND credential_id IN (` + inClause + `)`
		countArgs = append(countArgs, idArgs...)
	}
	if err := s.db.QueryRowContext(ctx, countQuery, countArgs...).Scan(&summary.HistoryCount, &summary.LatestHistoryID); err != nil {
		return AlertBadgeSummary{}, fmt.Errorf("count alert history: %w", err)
	}
	if summary.HistoryCount == 0 {
		return summary, nil
	}

	unrecoveredQuery := `SELECT COUNT(*)
		FROM alert_dedup d
		WHERE d.workspace_id = ?
		  AND d.recovered_at IS NULL
		  AND d.severity IN ('warning', 'critical')
		  AND EXISTS (
			SELECT 1 FROM alert_history h
			WHERE h.workspace_id = d.workspace_id
			  AND h.credential_id = d.credential_id
			  AND h.metric_id = d.metric_id
			  AND h.cycle_key = d.cycle_key
			  AND h.severity = d.severity
		  )`
	unrecoveredArgs := make([]any, 0, 1+len(idArgs))
	unrecoveredArgs = append(unrecoveredArgs, workspaceID)
	if restricted {
		unrecoveredQuery += ` AND d.credential_id IN (` + inClause + `)`
		unrecoveredArgs = append(unrecoveredArgs, idArgs...)
	}
	var unrecovered int
	if err := s.db.QueryRowContext(ctx, unrecoveredQuery, unrecoveredArgs...).Scan(&unrecovered); err != nil {
		return AlertBadgeSummary{}, fmt.Errorf("count active unrecovered alerts: %w", err)
	}

	failedQuery := `SELECT COUNT(*) FROM (
		SELECT DISTINCT h.credential_id, h.rule_id, h.cycle_key
		FROM alert_history h
		WHERE h.workspace_id = ?
		  AND h.status = 'failed'
		  AND h.severity IN ('warning', 'critical')
		  AND h.fired_at >= ?
		  AND NOT EXISTS (
			SELECT 1 FROM alert_dedup d
			WHERE d.workspace_id = h.workspace_id
			  AND d.credential_id = h.credential_id
			  AND d.metric_id = h.metric_id
			  AND d.cycle_key = h.cycle_key
			  AND d.severity = h.severity
		  )`
	failedArgs := make([]any, 0, 2+len(idArgs))
	failedArgs = append(failedArgs, workspaceID, failedWindowSince)
	if restricted {
		failedQuery += ` AND h.credential_id IN (` + inClause + `)`
		failedArgs = append(failedArgs, idArgs...)
	}
	failedQuery += `)`
	var recentFailed int
	if err := s.db.QueryRowContext(ctx, failedQuery, failedArgs...).Scan(&recentFailed); err != nil {
		return AlertBadgeSummary{}, fmt.Errorf("count recent failed alerts: %w", err)
	}

	summary.ActiveAlerts = unrecovered + recentFailed
	return summary, nil
}
