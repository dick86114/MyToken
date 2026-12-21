package analytics

import (
	"context"
	"sort"
	"time"

	"github.com/mytoken/server/internal/storage"
)

const (
	// MinWindowMinutes is the finest continuous trend window (30 minutes).
	MinWindowMinutes = 30
	// MaxWindowMinutes is the widest continuous trend window (30 days).
	MaxWindowMinutes = 43200
	// RawWindowMaxMinutes is the upper bound served directly from raw samples.
	RawWindowMaxMinutes = 10080
	// DefaultMaxSeriesPoints bounds downsampled chart series density.
	DefaultMaxSeriesPoints = 180
)

// SeriesPoint is one downsampled trend point. Percent fields are populated for
// quota-style metrics and balance fields for balance-style metrics; both stay
// null when the underlying samples do not carry that value.
type SeriesPoint struct {
	T          int64    `json:"t"`
	Percent    *float64 `json:"percent"`
	MinPercent *float64 `json:"minPercent"`
	MaxPercent *float64 `json:"maxPercent"`
	Balance    *float64 `json:"balance"`
	MinBalance *float64 `json:"minBalance"`
	MaxBalance *float64 `json:"maxBalance"`
	Count      int      `json:"count"`
}

// SeriesResult carries the downsampled points and the storage layer they came
// from (raw | hourly | daily | mixed).
type SeriesResult struct {
	Points []SeriesPoint
	Source string
}

// Series builds the trend series for one credential metric. Short ranges read
// the raw samples; long ranges use hourly/daily rollups for closed days and
// append today from raw so the right edge is never empty.
func (s *Service) Series(ctx context.Context, workspaceID, credentialID, metricID string, from, to, bucketSec int64) (SeriesResult, error) {
	if to < from {
		from, to = to, from
	}
	if bucketSec <= 0 {
		bucketSec = 3600
	}

	if bucketSec <= 3600 {
		samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, from, to)
		if err != nil {
			return SeriesResult{}, err
		}
		return SeriesResult{
			Points: bucketRawSamples(samples, from, to, bucketSec, s.loc),
			Source: "raw",
		}, nil
	}

	points := make([]SeriesPoint, 0)
	source := ""

	todayStart := LocalDayStart(s.now().Unix(), s.loc)
	rollupEnd := to
	if todayStart-1 < rollupEnd {
		rollupEnd = todayStart - 1
	}
	rawFrom := from
	if from <= rollupEnd {
		if bucketSec < 86400 {
			hours, err := s.store.ListHourlyRollups(ctx, workspaceID, credentialID, metricID, from, rollupEnd)
			if err != nil {
				return SeriesResult{}, err
			}
			if len(hours) > 0 {
				points = append(points, bucketHourlyRollups(hours, from, rollupEnd, bucketSec, s.loc)...)
				source = "hourly"
				nextHour := hours[len(hours)-1].BucketStart + 3600
				if nextHour > rawFrom {
					rawFrom = nextHour
				}
			}
		} else {
			days, err := s.store.ListDailyRollups(ctx, workspaceID, credentialID, metricID, from, rollupEnd)
			if err != nil {
				return SeriesResult{}, err
			}
			if len(days) > 0 {
				points = append(points, bucketDailyRollups(days, from, rollupEnd, bucketSec, s.loc)...)
				source = "daily"
				lastDay := time.Unix(days[len(days)-1].DayStart, 0).In(s.loc)
				nextDay := time.Date(lastDay.Year(), lastDay.Month(), lastDay.Day()+1, 0, 0, 0, 0, s.loc).Unix()
				if nextDay > rawFrom {
					rawFrom = nextDay
				}
			}
		}
	}

	if rawFrom <= to {
		samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, rawFrom, to)
		if err != nil {
			return SeriesResult{}, err
		}
		rawPoints := bucketRawSamples(samples, rawFrom, to, bucketSec, s.loc)
		if len(rawPoints) > 0 {
			points = append(points, rawPoints...)
			switch source {
			case "":
				source = "raw"
			default:
				source = "mixed"
			}
		}
	}

	// A fresh install may have raw data but no rollups yet; never hide the
	// retained history behind an empty rollup table.
	if len(points) == 0 {
		samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, from, to)
		if err != nil {
			return SeriesResult{}, err
		}
		points = bucketRawSamples(samples, from, to, bucketSec, s.loc)
		source = "raw"
	}

	sort.SliceStable(points, func(i, j int) bool { return points[i].T < points[j].T })
	if source == "" {
		source = "raw"
	}
	return SeriesResult{Points: points, Source: source}, nil
}

// SeriesForWindow returns a continuous-window trend series (30m..30d). Windows
// <= 7d read raw samples directly (with peak/reset-preserving downsampling when
// dense); windows > 7d stitch daily rollups, hourly rollups, and today's raw
// samples seamlessly.
func (s *Service) SeriesForWindow(
	ctx context.Context,
	workspaceID, credentialID, metricID string,
	from, to int64,
	windowMinutes, maxPoints int,
) (SeriesResult, error) {
	if to < from {
		from, to = to, from
	}
	if maxPoints <= 0 {
		maxPoints = DefaultMaxSeriesPoints
	}

	if windowMinutes <= RawWindowMaxMinutes {
		samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, from, to)
		if err != nil {
			return SeriesResult{}, err
		}
		points := rawSamplesToSeriesPoints(samples, from, to)
		if len(points) > maxPoints {
			points = DownsampleSeriesPoints(points, maxPoints)
		}
		return SeriesResult{Points: points, Source: "raw"}, nil
	}

	bucketSec := int64(2 * 3600)
	if windowMinutes > 14*1440 {
		bucketSec = 6 * 3600
	}

	points := make([]SeriesPoint, 0)
	source := ""
	todayStart := LocalDayStart(s.now().Unix(), s.loc)
	rollupEnd := to
	if todayStart-1 < rollupEnd {
		rollupEnd = todayStart - 1
	}
	rawFrom := from

	if from <= rollupEnd {
		hours, err := s.store.ListHourlyRollups(ctx, workspaceID, credentialID, metricID, from, rollupEnd)
		if err != nil {
			return SeriesResult{}, err
		}
		if len(hours) == 0 {
			days, err := s.store.ListDailyRollups(ctx, workspaceID, credentialID, metricID, from, rollupEnd)
			if err != nil {
				return SeriesResult{}, err
			}
			if len(days) > 0 {
				points = append(points, bucketDailyRollups(days, from, rollupEnd, bucketSec, s.loc)...)
				source = "daily"
				lastDay := time.Unix(days[len(days)-1].DayStart, 0).In(s.loc)
				nextDay := time.Date(lastDay.Year(), lastDay.Month(), lastDay.Day()+1, 0, 0, 0, 0, s.loc).Unix()
				if nextDay > rawFrom {
					rawFrom = nextDay
				}
			}
		} else {
			if hours[0].BucketStart > from+3600 {
				days, err := s.store.ListDailyRollups(ctx, workspaceID, credentialID, metricID, from, hours[0].BucketStart-1)
				if err != nil {
					return SeriesResult{}, err
				}
				if len(days) > 0 {
					points = append(points, bucketDailyRollups(days, from, hours[0].BucketStart-1, bucketSec, s.loc)...)
					source = "daily"
				}
			}
			hourlyPoints := bucketHourlyRollups(hours, from, rollupEnd, bucketSec, s.loc)
			if len(hourlyPoints) > 0 {
				points = append(points, hourlyPoints...)
				if source == "" {
					source = "hourly"
				} else {
					source = "mixed"
				}
			}
			nextHour := hours[len(hours)-1].BucketStart + 3600
			if nextHour > rawFrom {
				rawFrom = nextHour
			}
		}
	}

	if rawFrom <= to {
		samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, rawFrom, to)
		if err != nil {
			return SeriesResult{}, err
		}
		rawPoints := bucketRawSamples(samples, rawFrom, to, bucketSec, s.loc)
		if len(rawPoints) > 0 {
			points = append(points, rawPoints...)
			if source == "" {
				source = "raw"
			} else {
				source = "mixed"
			}
		}
	}

	if len(points) == 0 {
		samples, err := s.store.ListRawSamples(ctx, workspaceID, credentialID, metricID, from, to)
		if err != nil {
			return SeriesResult{}, err
		}
		points = bucketRawSamples(samples, from, to, bucketSec, s.loc)
		source = "raw"
	}

	points = dedupeSortedSeriesPoints(points)
	if len(points) > maxPoints {
		points = DownsampleSeriesPoints(points, maxPoints)
	}
	if source == "" {
		source = "raw"
	}
	return SeriesResult{Points: points, Source: source}, nil
}

func rawSamplesToSeriesPoints(samples []storage.UsageSample, from, to int64) []SeriesPoint {
	points := make([]SeriesPoint, 0, len(samples))
	for _, sample := range samples {
		if sample.SampledAt < from || sample.SampledAt > to {
			continue
		}
		points = append(points, SeriesPoint{
			T:          sample.SampledAt,
			Percent:    clonePointer(sample.UsedPercent),
			MinPercent: clonePointer(sample.UsedPercent),
			MaxPercent: clonePointer(sample.UsedPercent),
			Balance:    clonePointer(sample.BalanceValue),
			MinBalance: clonePointer(sample.BalanceValue),
			MaxBalance: clonePointer(sample.BalanceValue),
			Count:      1,
		})
	}
	return points
}

func dedupeSortedSeriesPoints(points []SeriesPoint) []SeriesPoint {
	if len(points) <= 1 {
		return points
	}
	sort.SliceStable(points, func(i, j int) bool { return points[i].T < points[j].T })
	out := make([]SeriesPoint, 0, len(points))
	for _, pt := range points {
		if len(out) > 0 && out[len(out)-1].T == pt.T {
			out[len(out)-1] = pt
			continue
		}
		out = append(out, pt)
	}
	return out
}

// DownsampleSeriesPoints reduces dense series to at most maxPoints while
// preserving endpoints, cycle-reset peaks/troughs, balance recharge steps, and
// per-bucket extrema.
func DownsampleSeriesPoints(points []SeriesPoint, maxPoints int) []SeriesPoint {
	n := len(points)
	if n == 0 {
		return []SeriesPoint{}
	}
	if maxPoints <= 0 || n <= maxPoints {
		copied := make([]SeriesPoint, n)
		copy(copied, points)
		return copied
	}
	if maxPoints < 2 {
		maxPoints = 2
	}

	protected := make([]bool, n)
	protected[0] = true
	protected[n-1] = true

	prevPctIdx := -1
	prevBalIdx := -1
	for i, pt := range points {
		if pt.Percent != nil {
			if prevPctIdx >= 0 && *pt.Percent < *points[prevPctIdx].Percent-5.0 {
				protected[prevPctIdx] = true
				protected[i] = true
			}
			prevPctIdx = i
		}
		if pt.Balance != nil {
			if prevBalIdx >= 0 && *pt.Balance > *points[prevBalIdx].Balance+0.01 {
				protected[prevBalIdx] = true
				protected[i] = true
			}
			prevBalIdx = i
		}
	}

	selected := make([]bool, n)
	copy(selected, protected)

	interior := n - 2
	if interior > 0 {
		protectedCount := 0
		for _, p := range protected {
			if p {
				protectedCount++
			}
		}
		available := maxPoints - protectedCount
		if available > 0 {
			buckets := available / 2
			if buckets < 1 {
				buckets = 1
			}
			if buckets > interior {
				buckets = interior
			}
			for b := 0; b < buckets; b++ {
				start := 1 + (b*interior)/buckets
				end := 1 + ((b+1)*interior)/buckets
				if start >= end {
					continue
				}
				minIdx, maxIdx := bucketExtremaIndices(points, start, end)
				selected[minIdx] = true
				selected[maxIdx] = true
			}
		}
	}

	indices := make([]int, 0, maxPoints)
	for i, keep := range selected {
		if keep {
			indices = append(indices, i)
		}
	}

	if len(indices) > maxPoints {
		trimmed := make([]int, 0, maxPoints)
		trimmed = append(trimmed, 0)
		interiorProtected := make([]int, 0, len(indices))
		for _, idx := range indices {
			if idx > 0 && idx < n-1 && protected[idx] {
				interiorProtected = append(interiorProtected, idx)
			}
		}
		budget := maxPoints - 2
		if len(interiorProtected) <= budget {
			trimmed = append(trimmed, interiorProtected...)
		} else if budget > 0 {
			for k := 0; k < budget; k++ {
				pos := (k * len(interiorProtected)) / budget
				trimmed = append(trimmed, interiorProtected[pos])
			}
		}
		trimmed = append(trimmed, n-1)
		indices = trimmed
	}

	result := make([]SeriesPoint, 0, len(indices))
	for _, idx := range indices {
		result = append(result, points[idx])
	}
	return result
}

func bucketExtremaIndices(points []SeriesPoint, start, end int) (int, int) {
	minIdx := start
	maxIdx := start
	hasMin := false
	hasMax := false
	minVal := 0.0
	maxVal := 0.0
	for i := start; i < end; i++ {
		val, ok := pointScalar(points[i])
		if !ok {
			continue
		}
		if !hasMin || val < minVal {
			minVal = val
			minIdx = i
			hasMin = true
		}
		if !hasMax || val > maxVal {
			maxVal = val
			maxIdx = i
			hasMax = true
		}
	}
	return minIdx, maxIdx
}

func pointScalar(pt SeriesPoint) (float64, bool) {
	if pt.Percent != nil {
		return *pt.Percent, true
	}
	if pt.Balance != nil {
		return *pt.Balance, true
	}
	return 0, false
}

type bucketAccumulator struct {
	t            int64
	percentSum   float64
	percentCount int
	percentMin   *float64
	percentMax   *float64
	balanceLast  *float64
	balanceMin   *float64
	balanceMax   *float64
	count        int
}

func (a *bucketAccumulator) addPercent(value float64, weight int) {
	if weight <= 0 {
		weight = 1
	}
	a.percentSum += value * float64(weight)
	a.percentCount += weight
	a.percentMin = lowerBound(a.percentMin, value)
	a.percentMax = upperBound(a.percentMax, value)
}

func (a *bucketAccumulator) addBalance(value float64) {
	a.balanceLast = floatPointer(value)
	a.balanceMin = lowerBound(a.balanceMin, value)
	a.balanceMax = upperBound(a.balanceMax, value)
}

func (a *bucketAccumulator) point() SeriesPoint {
	point := SeriesPoint{
		T:          a.t,
		MinPercent: clonePointer(a.percentMin),
		MaxPercent: clonePointer(a.percentMax),
		Balance:    clonePointer(a.balanceLast),
		MinBalance: clonePointer(a.balanceMin),
		MaxBalance: clonePointer(a.balanceMax),
		Count:      a.count,
	}
	if a.percentCount > 0 {
		average := a.percentSum / float64(a.percentCount)
		point.Percent = &average
	}
	return point
}

func bucketRawSamples(samples []storage.UsageSample, from, to, bucketSec int64, loc *time.Location) []SeriesPoint {
	accumulators := make(map[int64]*bucketAccumulator)
	for _, sample := range samples {
		if sample.SampledAt < from || sample.SampledAt > to {
			continue
		}
		bucket := TruncateToBucket(sample.SampledAt, bucketSec, loc)
		accumulator := accumulators[bucket]
		if accumulator == nil {
			accumulator = &bucketAccumulator{t: bucket}
			accumulators[bucket] = accumulator
		}
		if sample.UsedPercent != nil {
			accumulator.addPercent(*sample.UsedPercent, 1)
		}
		if sample.BalanceValue != nil {
			accumulator.addBalance(*sample.BalanceValue)
		}
		accumulator.count++
	}
	return orderedPoints(accumulators)
}

func bucketHourlyRollups(rollups []storage.HourlyRollup, from, to, bucketSec int64, loc *time.Location) []SeriesPoint {
	accumulators := make(map[int64]*bucketAccumulator)
	for _, rollup := range rollups {
		if rollup.BucketStart < from || rollup.BucketStart > to {
			continue
		}
		bucket := TruncateToBucket(rollup.BucketStart, bucketSec, loc)
		accumulator := accumulators[bucket]
		if accumulator == nil {
			accumulator = &bucketAccumulator{t: bucket}
			accumulators[bucket] = accumulator
		}
		if rollup.AvgPercent != nil {
			accumulator.addPercent(*rollup.AvgPercent, rollup.SampleCount)
		}
		if rollup.MinPercent != nil {
			accumulator.percentMin = lowerBound(accumulator.percentMin, *rollup.MinPercent)
		}
		if rollup.MaxPercent != nil {
			accumulator.percentMax = upperBound(accumulator.percentMax, *rollup.MaxPercent)
		}
		if rollup.CloseBalance != nil {
			accumulator.addBalance(*rollup.CloseBalance)
		}
		if rollup.MinBalance != nil {
			accumulator.balanceMin = lowerBound(accumulator.balanceMin, *rollup.MinBalance)
		}
		if rollup.MaxBalance != nil {
			accumulator.balanceMax = upperBound(accumulator.balanceMax, *rollup.MaxBalance)
		}
		accumulator.count += rollup.SampleCount
	}
	return orderedPoints(accumulators)
}

func bucketDailyRollups(rollups []storage.DailyRollup, from, to, bucketSec int64, loc *time.Location) []SeriesPoint {
	accumulators := make(map[int64]*bucketAccumulator)
	for _, rollup := range rollups {
		if rollup.DayStart < from || rollup.DayStart > to {
			continue
		}
		bucket := TruncateToBucket(rollup.DayStart, bucketSec, loc)
		accumulator := accumulators[bucket]
		if accumulator == nil {
			accumulator = &bucketAccumulator{t: bucket}
			accumulators[bucket] = accumulator
		}
		if rollup.AvgPercent != nil {
			accumulator.addPercent(*rollup.AvgPercent, 1)
		}
		if rollup.MinPercent != nil {
			accumulator.percentMin = lowerBound(accumulator.percentMin, *rollup.MinPercent)
		}
		if rollup.MaxPercent != nil {
			accumulator.percentMax = upperBound(accumulator.percentMax, *rollup.MaxPercent)
		}
		if rollup.CloseBalance != nil {
			accumulator.addBalance(*rollup.CloseBalance)
		}
		accumulator.count++
	}
	return orderedPoints(accumulators)
}

func orderedPoints(accumulators map[int64]*bucketAccumulator) []SeriesPoint {
	buckets := make([]int64, 0, len(accumulators))
	for bucket := range accumulators {
		buckets = append(buckets, bucket)
	}
	sort.Slice(buckets, func(i, j int) bool { return buckets[i] < buckets[j] })
	points := make([]SeriesPoint, 0, len(buckets))
	for _, bucket := range buckets {
		points = append(points, accumulators[bucket].point())
	}
	return points
}

func floatPointer(value float64) *float64 { return &value }

func clonePointer(value *float64) *float64 {
	if value == nil {
		return nil
	}
	copied := *value
	return &copied
}

func lowerBound(current *float64, value float64) *float64 {
	if current == nil || value < *current {
		return floatPointer(value)
	}
	return current
}

func upperBound(current *float64, value float64) *float64 {
	if current == nil || value > *current {
		return floatPointer(value)
	}
	return current
}
