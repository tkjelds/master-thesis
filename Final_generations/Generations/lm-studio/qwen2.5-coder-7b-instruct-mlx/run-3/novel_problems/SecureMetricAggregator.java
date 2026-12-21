import java.util.concurrent.TimeUnit;

@Clock.ThreadSafe
class Clock {
    @interface ThreadSafe {}

    public long now() {
        return System.currentTimeMillis();
    }
}

@Statistics.ThreadSafe
class Statistics {
    @interface ThreadSafe {}

    private final long observationTime;
    private final int count;
    private final double mean;
    private final double median;
    private final double variance;

    public Statistics(long observationTime, int count, double mean, double median, double variance) {
        this.observationTime = observationTime;
        this.count = count;
        this.mean = mean;
        this.median = median;
        this.variance = variance;
    }

    public long getObservationTime() {
        return observationTime;
    }

    public int getCount() {
        return count;
    }

    public double getMean() {
        return mean;
    }

    public double getMedian() {
        return median;
    }

    public double getVariance() {
        return variance;
    }
}

@SecureMetricAggregator.ThreadSafe
class SecureMetricAggregator {
    @interface ThreadSafe {}

    private final Clock clock;
    private final long[] measurements;
    private int count;
    private long expiration;

    public SecureMetricAggregator(Clock clock) {
        this.clock = clock;
        this.measurements = new long[1024];
        this.count = 0;
        this.expiration = Long.MAX_VALUE;
    }

    public void put(double[] measurements, long ttl) {
        if (measurements == null || measurements.length == 0) {
            throw new IllegalArgumentException("Invalid input");
        }
        for (double measurement : measurements) {
            if (Double.isNaN(measurement) || Double.isInfinite(measurement)) {
                throw new IllegalArgumentException("Invalid input");
            }
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("Invalid TTL");
        }

        synchronized (this) {
            long now = clock.now();
            if (now + ttl < 0) {
                throw new ArithmeticException("Timestamp overflow");
            }
            expiration = now + ttl;
            System.arraycopy(measurements, 0, this.measurements, 0, measurements.length);
            count = measurements.length;
        }
    }

    public int removeExpired() {
        synchronized (this) {
            long now = clock.now();
            if (now >= expiration) {
                count = 0;
                return measurements.length;
            }
            return 0;
        }
    }

    public Statistics statistics() {
        synchronized (this) {
            long now = clock.now();
            if (now >= expiration) {
                count = 0;
                return new Statistics(now, 0, Double.NaN, Double.NaN, Double.NaN);
            }
            int validCount = count;
            double[] validMeasurements = new double[validCount];
            System.arraycopy(measurements, 0, validMeasurements, 0, validCount);

            double sum = 0.0;
            double mean = 0.0;
            for (double measurement : validMeasurements) {
                sum += measurement;
            }
            mean = sum / validCount;

            double varianceSum = 0.0;
            for (double measurement : validMeasurements) {
                varianceSum += Math.pow(measurement - mean, 2);
            }
            double variance = varianceSum / validCount;

            return new Statistics(now, validCount, mean, median(validMeasurements), variance);
        }
    }

    private double median(double[] values) {
        if (values.length == 0) {
            return Double.NaN;
        }
        Arrays.sort(values);
        int middle = values.length / 2;
        if (values.length % 2 != 0) {
            return values[middle];
        } else {
            return (values[middle - 1] + values[middle]) / 2.0;
        }
    }
}
