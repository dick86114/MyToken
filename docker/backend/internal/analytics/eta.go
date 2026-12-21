package analytics

import (
	"context"
	"math"
	"time"

	"github.com/mytoken/server/internal/storage"
)

// DailyBurnPoint is one local day of recharge-aware balance movement.
type DailyBurnPoint struct {
	DayStart int64   `json:"dayStart"`
	Consumed float64 `json:"consumed"`
	Recharge float64 `json:"recharge"`
}

// ETAResult is the recharge-step-aware balance forecast.
type ETAResult struct {
	DailyBurn              float64  `json:"dailyBurn"`
	EstimatedRemainingDays *int     `json:"estimatedRemainingDays"`
	CurrentBalance         *float64 `json:"currentBalance"`
	Currency               string   `json:"currency"`
	RechargeDelta7d        float64  `json:"rechargeDelta7d"`
	Consumed7d             float64  `json:"consumed7d"`
}

// IsRechargeStep reports whether a positive balance jump is a top-up rather
// than consumption noise: Δ > max(1.0, 5% of the previous balance).
func IsRechargeStep(previous, delta float64) bool {
	return delta > math.Max(1.0, 0.05*previous)
}

type dailyFlow struct {
	consumed float64
	recharge float64
	hasData  bool
}

// computeDailyFlows walks adjacent balance samples and attributes each step to
// the local day of the later sample. Positive recharge-sized jumps are recorded
// as recharge and never subtracted from consumption.
func computeDailyFlows(samples []storage.UsageSample, fromDay, toDay int64, loc *time.Location) map[int64]dailyFlow {
	flows := make(map[int64]dailyFlow)
	var previous *float64
	for _, sample := range samples {
		if sample.BalanceValue == nil {
			continue
		}
		value := *sample.BalanceValue
		day := LocalDayStart(sample.SampledAt, loc)
		if day >= fromDay && day <= toDay {
			flow := flows[day]
			flow.hasData = true
			if previous != nil {
				delta := value - *previous
				switch {
				case IsRechargeStep(*previous, delta):
					flow.recharge += delta
				case delta < 0:
					flow.consumed += -delta
				}
			}
			flows[day] = flow
		}
		previous = floatPointer(value)
	}
	return flows
}

func localDays(fromDay, toDay int64, loc *time.Location) []int64 {
	if toDay < fromDay {
		return nil
	}
	days := make([]int64, 0, int((toDay-fromDay)/86400)+1)
	cursor := time.Unix(fromDay, 0).In(loc)
	last := time.Unix(toDay, 0).In(loc)
	for !cursor.After(last) && len(days) < 400 {
		days = append(days, cursor.Unix())
		cursor = cursor.AddDate(0, 0, 1)
	}
	return days
}

// BalanceETA computes the weighted seven-day daily burn and remaining days.
// Recent three days carry 0.65 of the rate, the earlier four days 0.35.
func (s *Service) BalanceETA(ctx context.Context, workspaceID, credentialID, metricID, currency string, currentBalance *float64, now time.Time) (*ETAResult, error) {
	todayStart := LocalDayStart(now.Unix(), s.loc)
	startDay := time.Unix(todayStart, 0).In(s.loc).AddDate(0, 0, -6).Unix()
	samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, startDay, now.Unix())
	if err != nil {
		return nil, err
	}
	flows := computeDailyFlows(samples, startDay, todayStart, s.loc)
	days := localDays(startDay, todayStart, s.loc)

	burns := make([]float64, 0, len(days))
	result := &ETAResult{Currency: currency}
	for _, day := range days {
		flow := flows[day]
		burns = append(burns, flow.consumed)
		result.Consumed7d += flow.consumed
		result.RechargeDelta7d += flow.recharge
	}

	if len(burns) > 0 {
		recentCount := 3
		if len(burns) < recentCount {
			recentCount = len(burns)
		}
		priorCount := len(burns) - recentCount
		var recentSum, priorSum float64
		for index := len(burns) - recentCount; index < len(burns); index++ {
			recentSum += burns[index]
		}
		for index := 0; index < priorCount; index++ {
			priorSum += burns[index]
		}
		recentAverage := recentSum / float64(recentCount)
		priorAverage := 0.0
		if priorCount > 0 {
			priorAverage = priorSum / float64(priorCount)
		}
		if priorCount == 0 {
			result.DailyBurn = recentAverage
		} else {
			result.DailyBurn = 0.65*recentAverage + 0.35*priorAverage
		}
	}

	if currentBalance == nil {
		currentBalance = latestBalance(samples)
	}
	result.CurrentBalance = clonePointer(currentBalance)
	if result.DailyBurn > 0.01 && currentBalance != nil && *currentBalance >= 0 {
		daysLeft := int(math.Floor(*currentBalance / result.DailyBurn))
		result.EstimatedRemainingDays = &daysLeft
	}
	return result, nil
}

func latestBalance(samples []storage.UsageSample) *float64 {
	for index := len(samples) - 1; index >= 0; index-- {
		if samples[index].BalanceValue != nil {
			return clonePointer(samples[index].BalanceValue)
		}
	}
	return nil
}

// DailyConsumption returns one net-consumption bar per local day in the range.
// Completed days come from the daily rollups; the retained raw window
// overrides them with more precise values and covers today.
func (s *Service) DailyConsumption(ctx context.Context, workspaceID, credentialID, metricID string, from, to int64) ([]DailyBurnPoint, error) {
	if to < from {
		from, to = to, from
	}
	fromDay := LocalDayStart(from, s.loc)
	toDay := LocalDayStart(to, s.loc)

	flows := make(map[int64]dailyFlow)
	rollups, err := s.store.ListDailyRollups(ctx, workspaceID, credentialID, metricID, fromDay, toDay)
	if err != nil {
		return nil, err
	}
	for _, rollup := range rollups {
		flows[rollup.DayStart] = dailyFlow{
			consumed: rollup.ConsumedAmount,
			recharge: rollup.RechargeDelta,
			hasData:  true,
		}
	}

	rawWindowStart := time.Unix(LocalDayStart(s.now().Unix(), s.loc), 0).In(s.loc).AddDate(0, 0, -6).Unix()
	rawSamples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, rawWindowStart, to)
	if err != nil {
		return nil, err
	}
	rawFromDay := LocalDayStart(rawWindowStart, s.loc)
	if rawFromDay < fromDay {
		rawFromDay = fromDay
	}
	for day, flow := range computeDailyFlows(rawSamples, rawFromDay, toDay, s.loc) {
		if flow.hasData {
			flows[day] = flow
		}
	}

	points := make([]DailyBurnPoint, 0)
	for _, day := range localDays(fromDay, toDay, s.loc) {
		flow := flows[day]
		points = append(points, DailyBurnPoint{
			DayStart: day,
			Consumed: flow.consumed,
			Recharge: flow.recharge,
		})
	}
	return points, nil
}
