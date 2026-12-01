// Package analytics turns the layered SQLite history into trend series,
// recharge-aware balance forecasts and cycle-limit statistics. It never
// contacts an upstream provider: every read is local.
package analytics

import (
	"context"
	"errors"
	"sync"
	"time"

	"github.com/mytoken/server/internal/model"
	"github.com/mytoken/server/internal/storage"
)

// Options assembles the analytics service. Store is required; Location and Now
// have production defaults and exist for deterministic tests.
type Options struct {
	Store    *storage.Store
	Location *time.Location
	Now      func() time.Time
}

// Service owns the trend queries and the daily rollup maintenance job.
type Service struct {
	store *storage.Store
	loc   *time.Location
	now   func() time.Time

	mu         sync.Mutex
	cancel     context.CancelFunc
	wg         sync.WaitGroup
	lastRunDay int64
}

// New validates the dependency set.
func New(options Options) (*Service, error) {
	if options.Store == nil {
		return nil, errors.New("analytics: store is required")
	}
	loc := options.Location
	if loc == nil {
		loc = time.Local
	}
	now := options.Now
	if now == nil {
		now = time.Now
	}
	return &Service{store: options.Store, loc: loc, now: now}, nil
}

// Location returns the timezone used for hourly and daily bucket boundaries.
func (s *Service) Location() *time.Location { return s.loc }

// LocalDayStart returns the local midnight containing unix seconds.
func LocalDayStart(unix int64, loc *time.Location) int64 {
	at := time.Unix(unix, 0).In(loc)
	return time.Date(at.Year(), at.Month(), at.Day(), 0, 0, 0, 0, loc).Unix()
}

// TruncateToBucket snaps unix seconds down to the local bucket boundary.
// Buckets shorter than a day align to local midnight, so a +05:30 timezone
// still gets local hour starts rather than UTC ones.
func TruncateToBucket(unix, bucketSec int64, loc *time.Location) int64 {
	if bucketSec <= 1 {
		return unix
	}
	dayStart := LocalDayStart(unix, loc)
	if bucketSec >= 86400 {
		return dayStart
	}
	offset := unix - dayStart
	return dayStart + (offset/bucketSec)*bucketSec
}

// PrimaryMetric picks the metric a compact trend/compare view should render:
// the first used-quota gauge, then a balance, then any numeric value.
func PrimaryMetric(metrics []model.NormalizedUsageMetric) *model.NormalizedUsageMetric {
	for index := range metrics {
		if metrics[index].Semantic == model.SemanticUsedQuota && metrics[index].UsedPercent != nil {
			metric := metrics[index]
			return &metric
		}
	}
	for index := range metrics {
		if metrics[index].Semantic == model.SemanticBalance && metrics[index].BalanceValue != nil {
			metric := metrics[index]
			return &metric
		}
	}
	for index := range metrics {
		if metrics[index].Value != nil {
			metric := metrics[index]
			return &metric
		}
	}
	if len(metrics) > 0 {
		metric := metrics[0]
		return &metric
	}
	return nil
}
