import java.lang.*;

interface Clock {
    long now();
}

@SecureMetricAggregator.ThreadSafe
public class SecureMetricAggregator {
    @interface ThreadSafe {}


    public record Statistics(long observationTime, int count, double mean, double median, double variance) {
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

    // Guarded by lock: min-heap ordered by expiration.
    private Batch[] heap = new Batch[16];
    private int heapSize = 0;
    private int totalCount = 0;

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
                throw new IllegalArgumentException("measurement must be finite");
            }
            copy[i] = v;
        }
        synchronized (lock) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new ArithmeticException("expiration timestamp overflow");
            }
            if (totalCount > Integer.MAX_VALUE - copy.length) {
                throw new IllegalStateException("too many measurements");
            }
            Batch b = new Batch(copy, now + ttl);
            if (heapSize == heap.length) {
                Batch[] nh = new Batch[heap.length * 2];
                for (int i = 0; i < heapSize; i++) {
                    nh[i] = heap[i];
                }
                heap = nh;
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
            totalCount += copy.length;
        }
    }

    public int removeExpired() {
        synchronized (lock) {
            long now = clock.now();
            return purgeLocked(now);
        }
    }

    // Must hold lock.
    private int purgeLocked(long now) {
        int removed = 0;
        while (heapSize > 0 && heap[0].expiration <= now) {
            removed += heap[0].values.length;
            popLocked();
        }
        totalCount -= removed;
        return removed;
    }

    private void popLocked() {
        Batch last = heap[--heapSize];
        heap[heapSize] = null;
        if (heapSize == 0) {
            return;
        }
        int i = 0;
        int half = heapSize >>> 1;
        while (i < half) {
            int c = 2 * i + 1;
            int r = c + 1;
            if (r < heapSize && heap[r].expiration < heap[c].expiration) {
                c = r;
            }
            if (last.expiration <= heap[c].expiration) {
                break;
            }
            heap[i] = heap[c];
            i = c;
        }
        heap[i] = last;
    }

    public Statistics statistics() {
        long now;
        double[] data;
        synchronized (lock) {
            now = clock.now();
            purgeLocked(now);
            data = new double[totalCount];
            int pos = 0;
            for (int i = 0; i < heapSize; i++) {
                double[] v = heap[i].values;
                System.arraycopy(v, 0, data, pos, v.length);
                pos += v.length;
            }
        }
        // Monitor released: computations on private copy.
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
        sort(data);
        double median;
        if ((n & 1) == 1) {
            median = data[n / 2];
        } else {
            double a = data[n / 2 - 1];
            double b = data[n / 2];
            double s = a + b;
            if (Double.isInfinite(s)) {
                median = a / 2.0 + b / 2.0;
            } else {
                median = s / 2.0;
            }
        }
        return new Statistics(now, n, mean, median, variance);
    }

    private static void sort(double[] a) {
        if (a.length < 2) {
            return;
        }
        double[] tmp = new double[a.length];
        mergeSort(a, tmp, 0, a.length);
    }

    private static void mergeSort(double[] a, double[] tmp, int lo, int hi) {
        if (hi - lo < 2) {
            return;
        }
        if (hi - lo <= 8) {
            for (int i = lo + 1; i < hi; i++) {
                double v = a[i];
                int j = i - 1;
                while (j >= lo && a[j] > v) {
                    a[j + 1] = a[j];
                    j--;
                }
                a[j + 1] = v;
            }
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSort(a, tmp, lo, mid);
        mergeSort(a, tmp, mid, hi);
        int i = lo, j = mid, k = lo;
        while (i < mid && j < hi) {
            if (a[j] < a[i]) {
                tmp[k++] = a[j++];
            } else {
                tmp[k++] = a[i++];
            }
        }
        while (i < mid) {
            tmp[k++] = a[i++];
        }
        while (j < hi) {
            tmp[k++] = a[j++];
        }
        System.arraycopy(tmp, lo, a, lo, hi - lo);
    }
}
