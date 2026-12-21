import java.io.Serializable;

interface Clock {
    long now();
}

@SecureMetricAggregator.ThreadSafe
public class SecureMetricAggregator {
    @interface ThreadSafe {}


    public static record Statistics(long observationTime, long count, double mean, double median, double variance) {
    }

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

    // Guarded by lock: binary min-heap ordered by expiration.
    private Batch[] heap = new Batch[16];
    private int heapSize = 0;
    private long totalValues = 0;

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
        double[] copy = new double[measurements.length];
        for (int i = 0; i < copy.length; i++) {
            double v = measurements[i];
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copy[i] = v;
        }
        synchronized (lock) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new ArithmeticException("expiration timestamp overflow");
            }
            Batch b = new Batch(now + ttl, copy);
            if (heapSize == heap.length) {
                Batch[] bigger = new Batch[heap.length * 2];
                for (int i = 0; i < heapSize; i++) {
                    bigger[i] = heap[i];
                }
                heap = bigger;
            }
            int i = heapSize++;
            while (i > 0) {
                int p = (i - 1) >>> 1;
                if (heap[p].expiration <= b.expiration) {
                    break;
                }
                heap[i] = heap[p];
                i = p;
            }
            heap[i] = b;
            totalValues += copy.length;
        }
    }

    public long removeExpired() {
        synchronized (lock) {
            long now = clock.now();
            return purgeLocked(now);
        }
    }

    // Must hold lock.
    private long purgeLocked(long now) {
        long removed = 0;
        while (heapSize > 0 && heap[0].expiration <= now) {
            Batch top = heap[0];
            removed += top.values.length;
            totalValues -= top.values.length;
            heapSize--;
            Batch last = heap[heapSize];
            heap[heapSize] = null;
            if (heapSize > 0) {
                int i = 0;
                while (true) {
                    int l = 2 * i + 1;
                    if (l >= heapSize) {
                        break;
                    }
                    int r = l + 1;
                    int c = (r < heapSize && heap[r].expiration < heap[l].expiration) ? r : l;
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
            if (totalValues > Integer.MAX_VALUE - 8) {
                throw new IllegalStateException("too many values");
            }
            data = new double[(int) totalValues];
            int pos = 0;
            for (int i = 0; i < heapSize; i++) {
                double[] v = heap[i].values;
                System.arraycopy(v, 0, data, pos, v.length);
                pos += v.length;
            }
        }
        // Monitor released: all work below is on a private copy.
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
        heapSort(data);
        double median;
        if ((n & 1) == 1) {
            median = data[n / 2];
        } else {
            double a = data[n / 2 - 1];
            double b = data[n / 2];
            if ((a < 0) != (b < 0)) {
                median = (a + b) / 2.0;
            } else {
                median = a + (b - a) / 2.0;
            }
        }
        return new Statistics(now, n, mean, median, variance);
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

    private static void siftDown(double[] a, int i, int n) {
        double v = a[i];
        while (true) {
            int l = 2 * i + 1;
            if (l >= n) {
                break;
            }
            int r = l + 1;
            int c = (r < n && a[r] > a[l]) ? r : l;
            if (a[c] <= v) {
                break;
            }
            a[i] = a[c];
            i = c;
        }
        a[i] = v;
    }
}
