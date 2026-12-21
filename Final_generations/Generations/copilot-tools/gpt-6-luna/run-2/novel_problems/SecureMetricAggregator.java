@SecureMetricAggregator.ThreadSafe
public final class SecureMetricAggregator {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Statistics(long observationTime, long count, double mean, double median, double variance) {
    }

    private static final class Batch {
        private final double[] values;
        private final long expiration;
        private Batch next;

        private Batch(double[] values, long expiration) {
            this.values = values;
            this.expiration = expiration;
        }
    }

    private final Clock clock;
    private final Object monitor = new Object();
    private Batch head;
    private Batch tail;
    private long measurementCount;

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
        Batch batch = new Batch(copy, expiration);

        synchronized (monitor) {
            if (measurementCount > Long.MAX_VALUE - copy.length) {
                throw new ArithmeticException("measurement count overflow");
            }
            if (tail == null) {
                head = batch;
            } else {
                tail.next = batch;
            }
            tail = batch;
            measurementCount += copy.length;
        }
    }

    public long removeExpired() {
        long observationTime = clock.now();
        synchronized (monitor) {
            return purgeExpired(observationTime);
        }
    }

    public Statistics statistics() {
        long observationTime = clock.now();
        double[] snapshot;

        synchronized (monitor) {
            purgeExpired(observationTime);
            if (measurementCount > Integer.MAX_VALUE) {
                throw new IllegalStateException("snapshot exceeds the maximum Java array size");
            }

            snapshot = new double[(int) measurementCount];
            int index = 0;
            for (Batch batch = head; batch != null; batch = batch.next) {
                for (double value : batch.values) {
                    snapshot[index++] = value;
                }
            }
        }

        if (snapshot.length == 0) {
            return new Statistics(observationTime, 0, Double.NaN, Double.NaN, Double.NaN);
        }

        sort(snapshot);
        double scale = 0.0;
        for (double value : snapshot) {
            double magnitude = Math.abs(value);
            if (magnitude > scale) {
                scale = magnitude;
            }
        }

        double mean;
        double variance;
        if (scale == 0.0) {
            mean = 0.0;
            variance = 0.0;
        } else {
            double sum = 0.0;
            double compensation = 0.0;
            for (double value : snapshot) {
                double adjusted = value / scale - compensation;
                double nextSum = sum + adjusted;
                compensation = (nextSum - sum) - adjusted;
                sum = nextSum;
            }

            double normalizedMean = sum / snapshot.length;
            mean = normalizedMean * scale;

            double squaredDeviations = 0.0;
            compensation = 0.0;
            for (double value : snapshot) {
                double deviation = value / scale - normalizedMean;
                double term = deviation * deviation;
                double adjusted = term - compensation;
                double nextSum = squaredDeviations + adjusted;
                compensation = (nextSum - squaredDeviations) - adjusted;
                squaredDeviations = nextSum;
            }

            double normalizedVariance = squaredDeviations / snapshot.length;
            double standardDeviation = scale * Math.sqrt(normalizedVariance);
            variance = standardDeviation * standardDeviation;
        }

        int middle = snapshot.length / 2;
        double median;
        if ((snapshot.length & 1) != 0) {
            median = snapshot[middle];
        } else {
            median = midpoint(snapshot[middle - 1], snapshot[middle]);
        }

        return new Statistics(observationTime, snapshot.length, mean, median, variance);
    }

    private long purgeExpired(long observationTime) {
        long removed = 0;
        Batch previous = null;
        Batch current = head;

        while (current != null) {
            Batch next = current.next;
            if (current.expiration <= observationTime) {
                removed += current.values.length;
                measurementCount -= current.values.length;
                if (previous == null) {
                    head = next;
                } else {
                    previous.next = next;
                }
                if (tail == current) {
                    tail = previous;
                }
            } else {
                previous = current;
            }
            current = next;
        }

        return removed;
    }

    private static double midpoint(double lower, double upper) {
        if ((lower < 0.0 && upper > 0.0) || (lower > 0.0 && upper < 0.0)) {
            return (lower + upper) / 2.0;
        }
        return lower + (upper - lower) / 2.0;
    }

    private static void sort(double[] values) {
        int length = values.length;

        for (int start = length / 2 - 1; start >= 0; start--) {
            siftDown(values, start, length);
        }

        for (int end = length - 1; end > 0; end--) {
            double value = values[0];
            values[0] = values[end];
            values[end] = value;
            siftDown(values, 0, end);
        }
    }

    private static void siftDown(double[] values, int root, int size) {
        while (root < size / 2) {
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
