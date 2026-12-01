package storage

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
)

// AlertHistoryRetention is the number of newest delivery records kept. The
// Phase 3 spec asks the Web UI to show the most recent 200 alerts.
const AlertHistoryRetention = 200

// AlertChannel is one encrypted notification channel row. EncryptedConfig is
// an AES-256-GCM envelope; the plaintext URL/token never reaches SQLite.
type AlertChannel struct {
	ID              string
	Type            string
	Name            string
	EncryptedConfig []byte
	Enabled         bool
	CreatedAt       int64
	UpdatedAt       int64
}

// AlertRule is one persisted threshold rule. CredentialID nil means a global
// rule that applies to every credential.
type AlertRule struct {
	ID             string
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

// CreateAlertChannel inserts an encrypted channel.
func (s *Store) CreateAlertChannel(ctx context.Context, channel *AlertChannel) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO alert_channels (
		id, type, name, encrypted_config, is_enabled, created_at, updated_at
	) VALUES (?, ?, ?, ?, ?, ?, ?)`,
		channel.ID,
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

// UpdateAlertChannel rewrites a channel. It returns sql.ErrNoRows when the ID
// is unknown.
func (s *Store) UpdateAlertChannel(ctx context.Context, channel *AlertChannel) error {
	result, err := s.db.ExecContext(ctx, `UPDATE alert_channels SET
		type = ?, name = ?, encrypted_config = ?, is_enabled = ?, updated_at = ?
		WHERE id = ?`,
		channel.Type,
		channel.Name,
		channel.EncryptedConfig,
		boolInt(channel.Enabled),
		channel.UpdatedAt,
		channel.ID,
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
	return nil
}

// DeleteAlertChannel removes one channel. It returns sql.ErrNoRows when the ID
// is unknown.
func (s *Store) DeleteAlertChannel(ctx context.Context, id string) error {
	result, err := s.db.ExecContext(ctx, `DELETE FROM alert_channels WHERE id = ?`, id)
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

const alertChannelSelect = `SELECT id, type, name, encrypted_config, is_enabled, created_at, updated_at
	FROM alert_channels`

func scanAlertChannel(row rowScanner) (*AlertChannel, error) {
	var channel AlertChannel
	var enabled int
	if err := row.Scan(
		&channel.ID,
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

// GetAlertChannel loads one channel.
func (s *Store) GetAlertChannel(ctx context.Context, id string) (*AlertChannel, error) {
	row := s.db.QueryRowContext(ctx, alertChannelSelect+` WHERE id = ?`, id)
	channel, err := scanAlertChannel(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load alert channel: %w", err)
	}
	return channel, nil
}

// ListAlertChannels loads every channel ordered by creation time.
func (s *Store) ListAlertChannels(ctx context.Context) ([]AlertChannel, error) {
	rows, err := s.db.QueryContext(ctx, alertChannelSelect+` ORDER BY created_at ASC, id ASC`)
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

// CreateAlertRule inserts a threshold rule.
func (s *Store) CreateAlertRule(ctx context.Context, rule *AlertRule) error {
	_, err := s.db.ExecContext(ctx, `INSERT INTO alert_rules (
		id, credential_id, rule_type, threshold_json, cooldown_sec, quiet_hours_json, is_enabled
	) VALUES (?, ?, ?, ?, ?, ?, ?)`,
		rule.ID,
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

// UpdateAlertRule rewrites a rule. It returns sql.ErrNoRows when the ID is
// unknown.
func (s *Store) UpdateAlertRule(ctx context.Context, rule *AlertRule) error {
	result, err := s.db.ExecContext(ctx, `UPDATE alert_rules SET
		credential_id = ?, rule_type = ?, threshold_json = ?, cooldown_sec = ?,
		quiet_hours_json = ?, is_enabled = ?
		WHERE id = ?`,
		optionalString(rule.CredentialID),
		rule.RuleType,
		rule.ThresholdJSON,
		rule.CooldownSec,
		optionalString(rule.QuietHoursJSON),
		boolInt(rule.Enabled),
		rule.ID,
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
	return nil
}

// DeleteAlertRule removes one rule.
func (s *Store) DeleteAlertRule(ctx context.Context, id string) error {
	result, err := s.db.ExecContext(ctx, `DELETE FROM alert_rules WHERE id = ?`, id)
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

const alertRuleSelect = `SELECT id, credential_id, rule_type, threshold_json, cooldown_sec,
	quiet_hours_json, is_enabled FROM alert_rules`

func scanAlertRule(row rowScanner) (*AlertRule, error) {
	var rule AlertRule
	var credentialID, quietHours sql.NullString
	var enabled int
	if err := row.Scan(
		&rule.ID,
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

// GetAlertRule loads one rule.
func (s *Store) GetAlertRule(ctx context.Context, id string) (*AlertRule, error) {
	row := s.db.QueryRowContext(ctx, alertRuleSelect+` WHERE id = ?`, id)
	rule, err := scanAlertRule(row)
	if errors.Is(err, sql.ErrNoRows) {
		return nil, nil
	}
	if err != nil {
		return nil, fmt.Errorf("load alert rule: %w", err)
	}
	return rule, nil
}

// ListAlertRules loads every rule ordered by type and creation order.
func (s *Store) ListAlertRules(ctx context.Context) ([]AlertRule, error) {
	rows, err := s.db.QueryContext(ctx, alertRuleSelect+` ORDER BY rule_type ASC, rowid ASC`)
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
// own enabled rules.
func (s *Store) ListApplicableAlertRules(ctx context.Context, credentialID string) ([]AlertRule, error) {
	rows, err := s.db.QueryContext(ctx, alertRuleSelect+` WHERE is_enabled = 1
		AND (credential_id IS NULL OR credential_id = ?)`, credentialID)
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

// InsertAlertHistory appends one delivery record and trims the table to the
// newest AlertHistoryRetention rows. It returns the new row ID.
func (s *Store) InsertAlertHistory(ctx context.Context, record *AlertHistoryRecord) (int64, error) {
	result, err := s.db.ExecContext(ctx, `INSERT INTO alert_history (
		rule_id, credential_id, metric_id, cycle_key, severity, message,
		delivered_channels_json, status, fired_at
	) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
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
	if err != nil {
		return 0, fmt.Errorf("insert alert history: %w", err)
	}
	id, err := result.LastInsertId()
	if err != nil {
		return 0, fmt.Errorf("read alert history id: %w", err)
	}
	record.ID = id
	if _, err := s.db.ExecContext(ctx, `DELETE FROM alert_history WHERE id NOT IN (
		SELECT id FROM alert_history ORDER BY id DESC LIMIT ?)`, AlertHistoryRetention); err != nil {
		return id, fmt.Errorf("trim alert history: %w", err)
	}
	return id, nil
}

const alertHistorySelect = `SELECT id, rule_id, credential_id, metric_id, cycle_key,
	severity, message, delivered_channels_json, status, fired_at FROM alert_history`

func scanAlertHistory(row rowScanner) (*AlertHistoryRecord, error) {
	var record AlertHistoryRecord
	if err := row.Scan(
		&record.ID,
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

// ListAlertHistory returns newest-first delivery records. limit<=0 uses the
// full retention window (200); larger values are clamped to it.
func (s *Store) ListAlertHistory(ctx context.Context, limit int) ([]AlertHistoryRecord, error) {
	if limit <= 0 || limit > AlertHistoryRetention {
		limit = AlertHistoryRetention
	}
	rows, err := s.db.QueryContext(ctx, alertHistorySelect+` ORDER BY id DESC LIMIT ?`, limit)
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

// HasDeliveredAlert reports whether an alert with the exact severity was
// delivered (status sent) for the credential/metric/cycle dedup key.
func (s *Store) HasDeliveredAlert(ctx context.Context, credentialID, metricID, cycleKey, severity string) (bool, error) {
	var exists int
	err := s.db.QueryRowContext(ctx, `SELECT EXISTS(
		SELECT 1 FROM alert_history
		WHERE credential_id = ? AND metric_id = ? AND cycle_key = ? AND severity = ? AND status = 'sent')`,
		credentialID, metricID, cycleKey, severity).Scan(&exists)
	if err != nil {
		return false, fmt.Errorf("check alert dedup: %w", err)
	}
	return exists != 0, nil
}

// HasAnyDeliveredAlert reports whether any severity was delivered for the
// credential/metric/cycle. Warning upgrades use it to stay quiet after a
// critical was delivered.
func (s *Store) HasAnyDeliveredAlert(ctx context.Context, credentialID, metricID, cycleKey string) (bool, error) {
	var exists int
	err := s.db.QueryRowContext(ctx, `SELECT EXISTS(
		SELECT 1 FROM alert_history
		WHERE credential_id = ? AND metric_id = ? AND cycle_key = ? AND status = 'sent')`,
		credentialID, metricID, cycleKey).Scan(&exists)
	if err != nil {
		return false, fmt.Errorf("check alert cycle dedup: %w", err)
	}
	return exists != 0, nil
}

// LatestAlertDeliveryAt returns the newest sent/failed timestamp for one rule
// and credential (0 when there is none).
func (s *Store) LatestAlertDeliveryAt(ctx context.Context, credentialID, ruleID string) (int64, error) {
	var firedAt sql.NullInt64
	err := s.db.QueryRowContext(ctx, `SELECT MAX(fired_at) FROM alert_history
		WHERE credential_id = ? AND rule_id = ?
		AND status IN ('sent', 'failed')`, credentialID, ruleID).Scan(&firedAt)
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
func (s *Store) LatestCredentialAlertAt(ctx context.Context, credentialID string) (int64, error) {
	var firedAt sql.NullInt64
	err := s.db.QueryRowContext(ctx, `SELECT MAX(fired_at) FROM alert_history
		WHERE credential_id = ? AND status IN ('sent', 'failed')`, credentialID).Scan(&firedAt)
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
