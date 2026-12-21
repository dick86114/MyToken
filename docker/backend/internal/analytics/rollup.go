package analytics

import (
	"context"
	"log/slog"
	"sort"
	"time"

	mtcrypto "github.com/mytoken/server/internal/crypto"
	"github.com/mytoken/server/internal/storage"
)

const (
	rawRetention        = 7 * 24 * time.Hour
	hourlyRetention     = 90 * 24 * time.Hour
	dailyRetention      = 365 * 24 * time.Hour
	auditRetention      = 14 * 24 * time.Hour
	maintenanceAtHour   = 0
	maintenanceAtMinute = 15
)

// MaintenanceResult reports one rollup + retention pass.
type MaintenanceResult struct {
	HourlyRollups int
	DailyRollups  int
	Retention     storage.RetentionResult
}

type hourlyAccumulator struct {
	bucketStart  int64
	percentSum   float64
	percentCount int
	percentMin   *float64
	percentMax   *float64
	balanceMin   *float64
	balanceMax   *float64
	closeBalance *float64
	sampleCount  int
}

type dailyAccumulator struct {
	dayStart     int64
	percentSum   float64
	percentCount int
	percentMin   *float64
	percentMax   *float64
	openBalance  *float64
	closeBalance *float64
	recharge     float64
	consumed     float64
	hitCount     int
}

// RunMaintenance backfills every missing complete day, applies the layered
// retention cutoffs and truncates the WAL. It is idempotent: day buckets are
// upserted and days already rolled up are skipped via their watermark.
func (s *Service) RunMaintenance(ctx context.Context, now time.Time) (MaintenanceResult, error) {
	var result MaintenanceResult
	workspaces, err := s.store.ListCredentialWorkspaceIDs(ctx)
	if err != nil {
		return result, err
	}
	for _, workspaceID := range workspaces {
		workspaceResult, err := s.runMaintenanceForWorkspace(ctx, workspaceID, now)
		if err != nil {
			return result, err
		}
		result.HourlyRollups += workspaceResult.HourlyRollups
		result.DailyRollups += workspaceResult.DailyRollups
	}

	retention, err := s.store.ApplyRetention(ctx,
		now.Add(-rawRetention).Unix(),
		now.Add(-hourlyRetention).Unix(),
		now.Add(-dailyRetention).Unix(),
		now.Add(-auditRetention).Unix(),
	)
	if err != nil {
		return result, err
	}
	result.Retention = retention
	if err := s.store.CheckpointWAL(ctx); err != nil {
		return result, err
	}
	return result, nil
}

func (s *Service) runMaintenanceForWorkspace(ctx context.Context, workspaceID string, now time.Time) (MaintenanceResult, error) {
	var result MaintenanceResult
	todayStart := LocalDayStart(now.Unix(), s.loc)

	samples, err := s.store.ListAllRawSamples(ctx, workspaceID, todayStart)
	if err != nil {
		return result, err
	}
	watermarks, err := s.store.DailyRollupWatermarks(ctx, workspaceID)
	if err != nil {
		return result, err
	}

	hourlyRollups := make([]storage.HourlyRollup, 0)
	dailyRollups := make([]storage.DailyRollup, 0)
	for _, group := range groupSamples(samples) {
		startDay := LocalDayStart(group[0].SampledAt, s.loc)
		if watermark, ok := watermarks[rollupKey(group[0].CredentialID, group[0].MetricID)]; ok {
			next := time.Unix(watermark, 0).In(s.loc).AddDate(0, 0, 1).Unix()
			if next > startDay {
				startDay = next
			}
		}
		if startDay >= todayStart {
			continue
		}
		hours, days := aggregateGroup(group, startDay, todayStart, s.loc)
		hourlyRollups = append(hourlyRollups, hours...)
		dailyRollups = append(dailyRollups, days...)
	}

	if err := s.store.UpsertHourlyRollups(ctx, workspaceID, hourlyRollups); err != nil {
		return result, err
	}
	if err := s.store.UpsertDailyRollups(ctx, workspaceID, dailyRollups); err != nil {
		return result, err
	}
	result.HourlyRollups = len(hourlyRollups)
	result.DailyRollups = len(dailyRollups)
	return result, nil
}

// groupSamples preserves the ascending time order inside each credential+metric
// group, which the crossing detection relies on.
func groupSamples(samples []storage.UsageSample) [][]storage.UsageSample {
	groups := make([][]storage.UsageSample, 0)
	index := make(map[string]int)
	for _, sample := range samples {
		key := rollupKey(sample.CredentialID, sample.MetricID)
		position, ok := index[key]
		if !ok {
			position = len(groups)
			index[key] = position
			groups = append(groups, nil)
		}
		groups[position] = append(groups[position], sample)
	}
	for position := range groups {
		group := groups[position]
		if !sort.SliceIsSorted(group, func(i, j int) bool {
			return group[i].SampledAt <= group[j].SampledAt
		}) {
			sort.SliceStable(group, func(i, j int) bool {
				return group[i].SampledAt < group[j].SampledAt
			})
		}
		groups[position] = group
	}
	return groups
}

func aggregateGroup(samples []storage.UsageSample, startDay, todayStart int64, loc *time.Location) ([]storage.HourlyRollup, []storage.DailyRollup) {
	credentialID := samples[0].CredentialID
	metricID := samples[0].MetricID

	hourly := make(map[int64]*hourlyAccumulator)
	hourlyHits := make(map[int64]int)
	dailyHits := make(map[int64]int)
	for _, hitAt := range hitTimestamps(samples) {
		hourlyHits[TruncateToBucket(hitAt, 3600, loc)]++
		dailyHits[LocalDayStart(hitAt, loc)]++
	}

	var baseline *float64
	for _, sample := range samples {
		if sample.SampledAt >= startDay {
			break
		}
		if sample.BalanceValue != nil {
			baseline = floatPointer(*sample.BalanceValue)
		}
	}

	for _, sample := range samples {
		if sample.SampledAt < startDay {
			continue
		}
		bucket := TruncateToBucket(sample.SampledAt, 3600, loc)
		accumulator := hourly[bucket]
		if accumulator == nil {
			accumulator = &hourlyAccumulator{bucketStart: bucket}
			hourly[bucket] = accumulator
		}
		if sample.UsedPercent != nil {
			accumulator.percentSum += *sample.UsedPercent
			accumulator.percentCount++
			accumulator.percentMin = lowerBound(accumulator.percentMin, *sample.UsedPercent)
			accumulator.percentMax = upperBound(accumulator.percentMax, *sample.UsedPercent)
		}
		if sample.BalanceValue != nil {
			value := *sample.BalanceValue
			accumulator.balanceMin = lowerBound(accumulator.balanceMin, value)
			accumulator.balanceMax = upperBound(accumulator.balanceMax, value)
			accumulator.closeBalance = floatPointer(value)
		}
		accumulator.sampleCount++
	}

	daily := make(map[int64]*dailyAccumulator)
	var previousBalance = baseline
	for _, sample := range samples {
		if sample.SampledAt < startDay {
			continue
		}
		day := LocalDayStart(sample.SampledAt, loc)
		accumulator := daily[day]
		if accumulator == nil {
			accumulator = &dailyAccumulator{dayStart: day, hitCount: dailyHits[day]}
			daily[day] = accumulator
		}
		if sample.UsedPercent != nil {
			accumulator.percentSum += *sample.UsedPercent
			accumulator.percentCount++
			accumulator.percentMin = lowerBound(accumulator.percentMin, *sample.UsedPercent)
			accumulator.percentMax = upperBound(accumulator.percentMax, *sample.UsedPercent)
		}
		if sample.BalanceValue != nil {
			value := *sample.BalanceValue
			if accumulator.openBalance == nil {
				accumulator.openBalance = floatPointer(value)
			}
			accumulator.closeBalance = floatPointer(value)
			if previousBalance != nil {
				delta := value - *previousBalance
				switch {
				case IsRechargeStep(*previousBalance, delta):
					accumulator.recharge += delta
				case delta < 0:
					accumulator.consumed += -delta
				}
			}
			previousBalance = floatPointer(value)
		}
	}

	hours := make([]storage.HourlyRollup, 0, len(hourly))
	for bucket, accumulator := range hourly {
		rollup := storage.HourlyRollup{
			CredentialID: credentialID,
			MetricID:     metricID,
			BucketStart:  accumulator.bucketStart,
			MinPercent:   clonePointer(accumulator.percentMin),
			MaxPercent:   clonePointer(accumulator.percentMax),
			MinBalance:   clonePointer(accumulator.balanceMin),
			MaxBalance:   clonePointer(accumulator.balanceMax),
			CloseBalance: clonePointer(accumulator.closeBalance),
			HitCount:     hourlyHits[bucket],
			SampleCount:  accumulator.sampleCount,
		}
		if accumulator.percentCount > 0 {
			average := accumulator.percentSum / float64(accumulator.percentCount)
			rollup.AvgPercent = &average
		}
		hours = append(hours, rollup)
	}

	days := make([]storage.DailyRollup, 0, len(daily))
	for _, accumulator := range daily {
		if accumulator.dayStart >= todayStart {
			continue
		}
		rollup := storage.DailyRollup{
			CredentialID:   credentialID,
			MetricID:       metricID,
			DayStart:       accumulator.dayStart,
			MinPercent:     clonePointer(accumulator.percentMin),
			MaxPercent:     clonePointer(accumulator.percentMax),
			OpenBalance:    clonePointer(accumulator.openBalance),
			CloseBalance:   clonePointer(accumulator.closeBalance),
			RechargeDelta:  accumulator.recharge,
			ConsumedAmount: accumulator.consumed,
			HitCount:       accumulator.hitCount,
		}
		if accumulator.percentCount > 0 {
			average := accumulator.percentSum / float64(accumulator.percentCount)
			rollup.AvgPercent = &average
		}
		days = append(days, rollup)
	}
	sort.Slice(hours, func(i, j int) bool { return hours[i].BucketStart < hours[j].BucketStart })
	sort.Slice(days, func(i, j int) bool { return days[i].DayStart < days[j].DayStart })
	return hours, days
}

func rollupKey(credentialID, metricID string) string {
	return credentialID + "\x00" + metricID
}

// Start launches the maintenance loop: one catch-up pass shortly after startup,
// then a daily pass at 00:15 local time.
func (s *Service) Start(ctx context.Context) {
	s.mu.Lock()
	if s.cancel != nil {
		s.mu.Unlock()
		return
	}
	runCtx, cancel := context.WithCancel(ctx)
	s.cancel = cancel
	s.mu.Unlock()

	s.wg.Add(1)
	go s.maintenanceLoop(runCtx)
}

// Stop cancels the maintenance loop and waits for it.
func (s *Service) Stop() {
	s.mu.Lock()
	cancel := s.cancel
	s.cancel = nil
	s.mu.Unlock()
	if cancel != nil {
		cancel()
	}
	s.wg.Wait()
}

func (s *Service) maintenanceLoop(ctx context.Context) {
	defer s.wg.Done()

	catchUp := time.NewTimer(3 * time.Second)
	defer catchUp.Stop()
	select {
	case <-ctx.Done():
		return
	case <-catchUp.C:
		s.runMaintenance(ctx, s.now().In(s.loc))
	}

	ticker := time.NewTicker(time.Minute)
	defer ticker.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			s.mu.Lock()
			day, ok := shouldRunMaintenance(s.now(), s.loc, s.lastRunDay)
			s.mu.Unlock()
			if !ok {
				continue
			}
			s.runMaintenance(ctx, s.now().In(s.loc))
			s.mu.Lock()
			s.lastRunDay = day
			s.mu.Unlock()
		}
	}
}

func shouldRunMaintenance(now time.Time, loc *time.Location, lastRunDay int64) (int64, bool) {
	if loc == nil {
		loc = time.Local
	}
	localNow := now.In(loc)
	if localNow.Hour() != maintenanceAtHour || localNow.Minute() < maintenanceAtMinute {
		return 0, false
	}
	day := LocalDayStart(localNow.Unix(), loc)
	if lastRunDay == day {
		return 0, false
	}
	return day, true
}

func (s *Service) runMaintenance(ctx context.Context, now time.Time) {
	result, err := s.RunMaintenance(ctx, now)
	if err != nil {
		slog.Warn("analytics maintenance failed", "error", mtcrypto.Scrub(err.Error()))
		return
	}
	slog.Info("analytics maintenance complete",
		"hourlyRollups", result.HourlyRollups,
		"dailyRollups", result.DailyRollups,
		"rawDeleted", result.Retention.RawSamples,
		"hourlyDeleted", result.Retention.HourlyRollups,
		"dailyDeleted", result.Retention.DailyRollups,
		"auditDeleted", result.Retention.SyncAuditLogs,
	)
}
