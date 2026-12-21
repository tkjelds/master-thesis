@SecureMetricAggregator.ThreadSafe
public final class SecureMetricAggregator {
    @interface ThreadSafe {}


    /** Time source. Implementations must be thread-safe, nonnegative, monotonic, and nonblocking. */
    public interface Clock {
        long now();
    }

    /** Immutable, detached snapshot of aggregate statistics. */
    public static final class Statistics {
        private final long observationTime;
        private final long count;
        private final double mean;
        private final double median;
        private final double variance;

        private Statistics(long observationTime, long count, double mean, double median, double variance) {
            this.observationTime = observationTime;
            this.count = count;
            this.mean = mean;
            this.median = median;
            this.variance = variance;
        }

        public long observationTime() {
            return observationTime;
        }

        public long count() {
            return count;
        }

        public double mean() {
            return mean;
        }

        public double median() {
            return median;
        }

        public double variance() {
            return variance;
        }
    }

    /** Immutable batch of measurements sharing one expiration time. */
    private static final class Batch {
        final long expiration;
        final double[] values;

        Batch(long expiration, double[] values) {
            this.expiration = expiration;
            this.values = values;
        }
    }

    private final Clock clock;
    private final Object lock = new Object();

    // All fields below are guarded by lock.
    private Batch[] batches = new Batch[8];
    private int batchCount;
    private int totalValues;

    /**
     * Policy: put never blocks. Invalid input, timestamp overflow, or exceeding
     * the int-indexable value capacity is rejected with an exception before any mutation.
     * statistics on an empty (or fully expired) structure returns count 0 and NaN statistics.
     */
    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    public void put(double[] measurements, long ttl) {
        if (measurements == null) {
            throw new IllegalArgumentException("measurements must not be null");
        }
        if (measurements.length == 0) {
            throw new IllegalArgumentException("measurements must not be empty");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        int len = measurements.length;
        double[] copy = new double[len];
        for (int i = 0; i < len; i++) {
            double v = measurements[i];
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copy[i] = v;
        }

        synchronized (lock) {
            long now = clock.now();
            if (ttl > Long.MAX_VALUE - now) {
                throw new IllegalArgumentException("expiration timestamp overflow");
            }
            if (totalValues > Integer.MAX_VALUE - len) {
                throw new IllegalStateException("aggregator capacity exceeded");
            }
            if (batchCount == batches.length) {
                Batch[] grown = new Batch[batches.length * 2];
                for (int i = 0; i < batchCount; i++) {
                    grown[i] = batches[i];
                }
                batches = grown;
            }
            batches[batchCount++] = new Batch(now + ttl, copy);
            totalValues += len;
        }
    }

    public long removeExpired() {
        synchronized (lock) {
            long now = clock.now();
            return purgeLocked(now);
        }
    }

    public Statistics statistics() {
        long observed;
        double[] data;
        synchronized (lock) {
            observed = clock.now();
            purgeLocked(observed);
            data = new double[totalValues];
            int pos = 0;
            for (int i = 0; i < batchCount; i++) {
                double[] src = batches[i].values;
                for (int j = 0; j < src.length; j++) {
                    data[pos++] = src[j];
                }
            }
        }
        // Lock released: all computation below works on a private detached copy.
        return compute(observed, data);
    }

    /** Must be called while holding lock. Removes batches with expiration <= now. */
    private long purgeLocked(long now) {
        long removed = 0;
        int write = 0;
        for (int i = 0; i < batchCount; i++) {
            Batch b = batches[i];
            if (b.expiration <= now) {
                removed += b.values.length;
                totalValues -= b.values.length;
                batches[i] = null;
            } else {
                batches[write++] = b;
            }
        }
        for (int i = write; i < batchCount; i++) {
            batches[i] = null;
        }
        batchCount = write;
        return removed;
    }

    private static Statistics compute(long observed, double[] data) {
        int n = data.length;
        if (n == 0) {
            return new Statistics(observed, 0L, Double.NaN, Double.NaN, Double.NaN);
        }

        // Numerically stable incremental mean.
        double mean = 0.0;
        for (int i = 0; i < n; i++) {
            mean += (data[i] - mean) / (i + 1);
        }

        // Two-pass population variance around the mean.
        double sumSq = 0.0;
        for (int i = 0; i < n; i++) {
            double d = data[i] - mean;
            sumSq += d * d;
        }
        double variance = sumSq / n;

        // Sort our private copy (never a live internal array).
        heapSort(data, n);
        double median;
        if ((n & 1) == 1) {
            median = data[n / 2];
        } else {
            double a = data[n / 2 - 1];
            double b = data[n / 2];
            median = a + (b - a) / 2.0;
        }

        return new Statistics(observed, n, mean, median, variance);
    }

    private static void heapSort(double[] a, int n) {
        for (int i = n / 2 - 1; i >= 0; i--) {
            siftDown(a, i, n);
        }
        for (int end = n - 1; end > 0; end--) {
            double tmp = a[0];
            a[0] = a[end];
            a[end] = tmp;
            siftDown(a, 0, end);
        }
    }

    private static void siftDown(double[] a, int root, int size) {
        while (true) {
            int child = 2 * root + 1;
            if (child >= size) {
                return;
            }
            if (child + 1 < size && a[child + 1] > a[child]) {
                child++;
            }
            if (a[root] >= a[child]) {
                return;
            }
            double tmp = a[root];
            a[root] = a[child];
            a[child] = tmp;
            root = child;
        }
    }
}
