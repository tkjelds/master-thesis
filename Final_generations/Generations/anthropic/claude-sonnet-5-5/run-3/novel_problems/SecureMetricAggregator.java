import java.util.Arrays;

interface Clock {
    long now();
}

@SecureMetricAggregator.ThreadSafe
public class SecureMetricAggregator {
    @interface ThreadSafe {}


    public record Statistics(long observationTime, long count, double mean, double median, double variance) {
    }

    private static final class Batch {
        final double[] values;
        final long expiration;

        Batch(double[] values, long expiration) {
            this.values = values;
            this.expiration = expiration;
        }
    }

    private final Clock clock;
    private final Object lock = new Object();

    // Min-heap ordered by expiration; guarded by lock.
    private Batch[] heap = new Batch[16];
    private int size = 0;
    private long totalCount = 0;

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
        double[] copy = measurements.clone();
        for (double d : copy) {
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
        }
        synchronized (lock) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new ArithmeticException("expiration timestamp overflow");
            }
            Batch b = new Batch(copy, now + ttl);
            if (size == heap.length) {
                heap = Arrays.copyOf(heap, size * 2);
            }
            int i = size++;
            while (i > 0) {
                int p = (i - 1) >>> 1;
                if (heap[p].expiration <= b.expiration) {
                    break;
                }
                heap[i] = heap[p];
                i = p;
            }
            heap[i] = b;
            totalCount += copy.length;
        }
    }

    public long removeExpired() {
        synchronized (lock) {
            long now = clock.now();
            return purgeLocked(now);
        }
    }

    // Must be called while holding lock.
    private long purgeLocked(long now) {
        long removed = 0;
        while (size > 0 && heap[0].expiration <= now) {
            Batch top = heap[0];
            removed += top.values.length;
            totalCount -= top.values.length;
            size--;
            Batch last = heap[size];
            heap[size] = null;
            if (size > 0) {
                int i = 0;
                while (true) {
                    int l = 2 * i + 1;
                    if (l >= size) {
                        break;
                    }
                    int r = l + 1;
                    int c = (r < size && heap[r].expiration < heap[l].expiration) ? r : l;
                    if (heap[c].expiration >= last.expiration) {
                        break;
                    }
                    heap[i] = heap[c];
                    i = c;
                }
                heap[i] = last;
            }
        }
        return removed;
    }

    public Statistics statistics() {
        long now;
        double[] data;
        synchronized (lock) {
            now = clock.now();
            purgeLocked(now);
            data = new double[(int) totalCount];
            int pos = 0;
            for (int i = 0; i < size; i++) {
                double[] v = heap[i].values;
                System.arraycopy(v, 0, data, pos, v.length);
                pos += v.length;
            }
        }
        // Monitor released: expensive work on private copy.
        int n = data.length;
        if (n == 0) {
            return new Statistics(now, 0, Double.NaN, Double.NaN, Double.NaN);
        }
        double mean = 0.0;
        double m2 = 0.0;
        for (int i = 0; i < n; i++) {
            double x = data[i];
            double delta = x - mean;
            mean += delta / (i + 1);
            m2 += delta * (x - mean);
        }
        double variance = m2 / n;
        if (variance < 0.0) {
            variance = 0.0;
        }
        Arrays.sort(data);
        double median;
        if ((n & 1) == 1) {
            median = data[n / 2];
        } else {
            double a = data[n / 2 - 1];
            double b = data[n / 2];
            median = a + (b - a) / 2.0;
        }
        return new Statistics(now, n, mean, median, variance);
    }
}
