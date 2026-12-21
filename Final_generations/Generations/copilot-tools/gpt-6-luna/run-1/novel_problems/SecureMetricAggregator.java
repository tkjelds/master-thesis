@SecureMetricAggregator.ThreadSafe
public final class SecureMetricAggregator {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public static record Statistics(
            long observationTime,
            long count,
            double mean,
            double median,
            double variance) {
    }

    private static final class Batch {
        private final double[] values;
        private final long expiration;
        private Batch next;

        private Batch(double[] values, long expiration, Batch next) {
            this.values = values;
            this.expiration = expiration;
            this.next = next;
        }
    }

    private final Clock clock;
    private final Object monitor = new Object();
    private Batch batches;

    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    public void put(double[] measurements, long ttl) {
        if (measurements == null || measurements.length == 0) {
            throw new IllegalArgumentException("measurements must not be null or empty");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        double[] copy = new double[measurements.length];
        for (int i = 0; i < measurements.length; i++) {
            double value = measurements[i];
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copy[i] = value;
        }

        long now = clock.now();
        if (ttl > Long.MAX_VALUE - now) {
            throw new ArithmeticException("expiration timestamp overflow");
        }
        long expiration = now + ttl;

        synchronized (monitor) {
            batches = new Batch(copy, expiration, batches);
        }
    }

    public long removeExpired() {
        long now = clock.now();
        synchronized (monitor) {
            return purgeExpired(now);
        }
    }

    public Statistics statistics() {
        long now = clock.now();
        double[] snapshot;

        synchronized (monitor) {
            purgeExpired(now);

            long total = 0;
            for (Batch batch = batches; batch != null; batch = batch.next) {
                if (batch.values.length > Integer.MAX_VALUE - total) {
                    throw new IllegalStateException("too many measurements to snapshot");
                }
                total += batch.values.length;
            }

            snapshot = new double[(int) total];
            int offset = 0;
            for (Batch batch = batches; batch != null; batch = batch.next) {
                for (double value : batch.values) {
                    snapshot[offset++] = value;
                }
            }
        }

        if (snapshot.length == 0) {
            return new Statistics(now, 0, Double.NaN, Double.NaN, Double.NaN);
        }

        sort(snapshot);

        long count = 0;
        double mean = 0.0;
        double variance = 0.0;
        for (double value : snapshot) {
            count++;
            double n = count;
            double delta = value - mean;
            double meanStep;
            if ((value < 0.0 && mean > 0.0) || (value > 0.0 && mean < 0.0)) {
                meanStep = value / n - mean / n;
            } else {
                meanStep = delta / n;
            }
            mean += meanStep;

            if (count > 1) {
                double coefficient = (n - 1.0) / (n * n);
                variance = variance * ((n - 1.0) / n) + (delta * coefficient) * delta;
            }
        }

        int middle = snapshot.length / 2;
        double median;
        if ((snapshot.length & 1) == 1) {
            median = snapshot[middle];
        } else {
            median = snapshot[middle - 1] / 2.0 + snapshot[middle] / 2.0;
        }

        return new Statistics(now, count, mean, median, variance);
    }

    private long purgeExpired(long now) {
        long removed = 0;
        Batch previous = null;
        Batch current = batches;

        while (current != null) {
            Batch next = current.next;
            if (current.expiration <= now) {
                removed += current.values.length;
                if (previous == null) {
                    batches = next;
                } else {
                    previous.next = next;
                }
            } else {
                previous = current;
            }
            current = next;
        }

        return removed;
    }

    private static void sort(double[] values) {
        int length = values.length;
        for (int root = length / 2 - 1; root >= 0; root--) {
            siftDown(values, root, length);
        }
        for (int end = length - 1; end > 0; end--) {
            double value = values[0];
            values[0] = values[end];
            values[end] = value;
            siftDown(values, 0, end);
        }
    }

    private static void siftDown(double[] values, int root, int size) {
        while (root <= (size - 2) / 2 && size > 1) {
            int child = root * 2 + 1;
            if (child + 1 < size && values[child] < values[child + 1]) {
                child++;
            }
            if (values[root] >= values[child]) {
                return;
            }
            double value = values[root];
            values[root] = values[child];
            values[child] = value;
            root = child;
        }
    }
}
