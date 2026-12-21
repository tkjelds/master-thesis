@SecureMetricAggregator.ThreadSafe
public class SecureMetricAggregator {
    @interface ThreadSafe {}


    /**
     * Injected time source. Implementations must be thread-safe, nonnegative,
     * monotonic, and nonblocking.
     */
    public interface Clock {
        long now();
    }

    /**
     * Immutable snapshot of the statistics for one exact captured dataset.
     */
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

        @Override
        public String toString() {
            return "Statistics[observationTime=" + observationTime
                    + ", count=" + count
                    + ", mean=" + mean
                    + ", median=" + median
                    + ", variance=" + variance + "]";
        }
    }

    /** One stored batch of measurements sharing a single expiration instant. */
    private static final class Batch {
        final long expiration;
        final double[] values; // private copy, never exposed
        Batch next;

        Batch(long expiration, double[] values) {
            this.expiration = expiration;
            this.values = values;
        }
    }

    private final Clock clock;
    // Monitor guarding the batch list and storedCount. Held only for short
    // bookkeeping; sorting and statistical math run outside it.
    private final Object lock = new Object();
    private Batch head;          // guarded by lock
    private long storedCount;    // total individual measurements, guarded by lock

    /*
     * Policy: all operations are nonblocking and never wait. put always succeeds
     * unless arguments are invalid or the expiration timestamp would overflow.
     * removeExpired returns 0 when nothing is expired. statistics on an empty
     * (or fully expired) structure returns count 0 and NaN for mean, median and
     * variance.
     */

    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    /**
     * Stores a copy of the measurements as one batch expiring at now + ttl.
     */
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
        // Copy first, then validate the copy so the caller cannot mutate it afterwards.
        double[] copy = measurements.clone();
        for (int i = 0; i < copy.length; i++) {
            double v = copy[i];
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
        }

        synchronized (lock) {
            long now = clock.now();
            if (ttl > Long.MAX_VALUE - now) {
                throw new ArithmeticException("expiration timestamp overflow");
            }
            long expiration = now + ttl;
            if (storedCount > Long.MAX_VALUE - copy.length) {
                throw new ArithmeticException("measurement count overflow");
            }
            Batch batch = new Batch(expiration, copy);
            batch.next = head;
            head = batch;
            storedCount += copy.length;
        }
    }

    /**
     * Atomically removes all expired batches using one captured clock value.
     *
     * @return number of individual measurements removed
     */
    public long removeExpired() {
        synchronized (lock) {
            long now = clock.now();
            return purgeExpiredLocked(now);
        }
    }

    /**
     * Returns a detached snapshot of statistics for the dataset at one instant.
     */
    public Statistics statistics() {
        long observed;
        double[] data;

        synchronized (lock) {
            observed = clock.now();
            purgeExpiredLocked(observed);
            if (storedCount > Integer.MAX_VALUE) {
                throw new IllegalStateException("too many measurements to snapshot");
            }
            data = new double[(int) storedCount];
            int idx = 0;
            for (Batch b = head; b != null; b = b.next) {
                System.arraycopy(b.values, 0, data, idx, b.values.length);
                idx += b.values.length;
            }
        }

        // Lock released: all remaining work is on our private copy.
        int n = data.length;
        if (n == 0) {
            return new Statistics(observed, 0L, Double.NaN, Double.NaN, Double.NaN);
        }

        // Welford's numerically stable mean and variance (population).
        double mean = 0.0;
        double m2 = 0.0;
        for (int i = 0; i < n; i++) {
            double x = data[i];
            double delta = x - mean;
            mean += delta / (i + 1);
            m2 += delta * (x - mean);
        }
        double variance = m2 / n;

        // Sort the private copy (never a live internal array).
        heapSort(data);
        double median;
        if ((n & 1) == 1) {
            median = data[n / 2];
        } else {
            double a = data[n / 2 - 1];
            double b = data[n / 2];
            median = a / 2.0 + b / 2.0;
        }

        return new Statistics(observed, n, mean, median, variance);
    }

    /** Must be called while holding lock. */
    private long purgeExpiredLocked(long now) {
        long removed = 0;
        Batch prev = null;
        Batch cur = head;
        while (cur != null) {
            Batch next = cur.next;
            if (cur.expiration <= now) {
                if (prev == null) {
                    head = next;
                } else {
                    prev.next = next;
                }
                removed += cur.values.length;
                cur.next = null;
            } else {
                prev = cur;
            }
            cur = next;
        }
        storedCount -= removed;
        return removed;
    }

    private static void heapSort(double[] a) {
        int n = a.length;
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

    private static void siftDown(double[] a, int i, int n) {
        while (true) {
            int l = 2 * i + 1;
            if (l >= n) {
                return;
            }
            int r = l + 1;
            int c = l;
            if (r < n && a[r] > a[l]) {
                c = r;
            }
            if (a[c] <= a[i]) {
                return;
            }
            double tmp = a[i];
            a[i] = a[c];
            a[c] = tmp;
            i = c;
        }
    }
}
