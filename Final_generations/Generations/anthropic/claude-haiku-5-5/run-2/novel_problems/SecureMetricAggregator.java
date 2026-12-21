@SecureMetricAggregator.ThreadSafe
public final class SecureMetricAggregator {
    @interface ThreadSafe {}


    public interface Clock {
        long now();
    }

    public static final class Statistics {
        private final long observationTime;
        private final int count;
        private final double mean;
        private final double median;
        private final double populationVariance;

        Statistics(long observationTime, int count, double mean, double median, double populationVariance) {
            this.observationTime = observationTime;
            this.count = count;
            this.mean = mean;
            this.median = median;
            this.populationVariance = populationVariance;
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

        public double getPopulationVariance() {
            return populationVariance;
        }

        @Override
        public String toString() {
            return "Statistics[observationTime=" + observationTime
                    + ", count=" + count
                    + ", mean=" + mean
                    + ", median=" + median
                    + ", populationVariance=" + populationVariance + "]";
        }
    }

    private static final class Batch {
        final double[] values; // private copy, never exposed
        final long expiration;

        Batch(double[] values, long expiration) {
            this.values = values;
            this.expiration = expiration;
        }
    }

    private final Clock clock;
    private final Object lock = new Object();
    // All fields below are guarded by lock.
    private Batch[] batches = new Batch[8];
    private int batchCount;
    private long liveCount;

    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    public void put(double[] measurements, long ttl) {
        validate(measurements, ttl);
        // Copy outside the monitor so caller mutation cannot affect stored values.
        double[] copy = measurements.clone();

        synchronized (lock) {
            long now = clock.now();
            if (ttl > Long.MAX_VALUE - now) {
                throw new IllegalArgumentException("expiration timestamp overflow");
            }
            if ((long) copy.length > (long) Integer.MAX_VALUE - liveCount) {
                throw new IllegalStateException("aggregator capacity exceeded");
            }
            if (batchCount == batches.length) {
                Batch[] grown = new Batch[batches.length * 2];
                for (int i = 0; i < batchCount; i++) {
                    grown[i] = batches[i];
                }
                batches = grown;
            }
            batches[batchCount++] = new Batch(copy, now + ttl);
            liveCount += copy.length;
        }
    }

    public long removeExpired() {
        synchronized (lock) {
            long now = clock.now();
            return purgeLocked(now);
        }
    }

    public Statistics statistics() {
        double[] snapshot;
        long observed;
        synchronized (lock) {
            observed = clock.now();
            purgeLocked(observed);
            snapshot = new double[(int) liveCount];
            int pos = 0;
            for (int i = 0; i < batchCount; i++) {
                double[] v = batches[i].values;
                System.arraycopy(v, 0, snapshot, pos, v.length);
                pos += v.length;
            }
        }
        // Expensive work happens outside the monitor; snapshot is detached.
        return compute(observed, snapshot);
    }

    // Must be called while holding lock. Removes batches with expiration <= now.
    private long purgeLocked(long now) {
        long removed = 0;
        int write = 0;
        for (int read = 0; read < batchCount; read++) {
            Batch b = batches[read];
            if (b.expiration > now) {
                batches[write++] = b;
            } else {
                removed += b.values.length;
            }
        }
        for (int i = write; i < batchCount; i++) {
            batches[i] = null;
        }
        batchCount = write;
        liveCount -= removed;
        return removed;
    }

    private static Statistics compute(long observed, double[] data) {
        int n = data.length;
        if (n == 0) {
            return new Statistics(observed, 0, Double.NaN, Double.NaN, Double.NaN);
        }

        // Welford's online algorithm for stable mean and population variance.
        double mean = 0.0;
        double m2 = 0.0;
        for (int i = 0; i < n; i++) {
            double x = data[i];
            double delta = x - mean;
            mean += delta / (i + 1);
            m2 += delta * (x - mean);
        }
        double variance = m2 / n;

        // Sort the detached snapshot (never a live internal array).
        heapSort(data);
        double median;
        if ((n & 1) == 1) {
            median = data[n / 2];
        } else {
            double lo = data[n / 2 - 1];
            double hi = data[n / 2];
            median = lo / 2.0 + hi / 2.0;
        }

        return new Statistics(observed, n, mean, median, variance);
    }

    private static void heapSort(double[] a) {
        int n = a.length;
        for (int i = n / 2 - 1; i >= 0; i--) {
            siftDown(a, i, n);
        }
        for (int end = n - 1; end > 0; end--) {
            double t = a[0];
            a[0] = a[end];
            a[end] = t;
            siftDown(a, 0, end);
        }
    }

    private static void siftDown(double[] a, int root, int n) {
        while (true) {
            int child = 2 * root + 1;
            if (child >= n) {
                return;
            }
            if (child + 1 < n && a[child] < a[child + 1]) {
                child++;
            }
            if (a[root] >= a[child]) {
                return;
            }
            double t = a[root];
            a[root] = a[child];
            a[child] = t;
            root = child;
        }
    }

    private static void validate(double[] measurements, long ttl) {
        if (measurements == null) {
            throw new IllegalArgumentException("measurements must not be null");
        }
        if (measurements.length == 0) {
            throw new IllegalArgumentException("measurements must not be empty");
        }
        for (int i = 0; i < measurements.length; i++) {
            double v = measurements[i];
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                throw new IllegalArgumentException("measurement must be finite: index " + i);
            }
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }
    }
}
