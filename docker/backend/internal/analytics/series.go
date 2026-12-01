package analytics

import (
	"context"
	"sort"
	"time"

	"github.com/mytoken/server/internal/storage"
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
func (s *Service) Series(ctx context.Context, credentialID, metricID string, from, to, bucketSec int64) (SeriesResult, error) {
	if to < from {
		from, to = to, from
	}
	if bucketSec <= 0 {
		bucketSec = 3600
	}

	if bucketSec <= 3600 {
		samples, err := s.store.ListRawSamples(ctx, credentialID, metricID, from, to)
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
			hours, err := s.store.ListHourlyRollups(ctx, credentialID, metricID, from, rollupEnd)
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
			days, err := s.store.ListDailyRollups(ctx, credentialID, metricID, from, rollupEnd)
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
		samples, err := s.store.ListRawSamples(ctx, credentialID, metricID, rawFrom, to)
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
		samples, err := s.store.ListRawSamples(ctx, credentialID, metricID, from, to)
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
