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
            double populationVariance) {
    }

    private static final class Batch {
        final double[] values;
        final long expirationTime;
        Batch next;

        Batch(double[] values, long expirationTime, Batch next) {
            this.values = values;
            this.expirationTime = expirationTime;
            this.next = next;
        }
    }

    private final Clock clock;
    private final Object monitor = new Object();
    private Batch head;
    private long valueCount;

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

        synchronized (monitor) {
            long now = clock.now();
            if (ttl > Long.MAX_VALUE - now) {
                throw new ArithmeticException("expiration timestamp overflow");
            }
            if (valueCount > Long.MAX_VALUE - copy.length) {
                throw new ArithmeticException("measurement count overflow");
            }

            long expirationTime = now + ttl;
            head = new Batch(copy, expirationTime, head);
            valueCount += copy.length;
        }
    }

    public long removeExpired() {
        synchronized (monitor) {
            return purgeExpired(clock.now());
        }
    }

    public Statistics statistics() {
        final long observationTime;
        final double[] snapshot;

        synchronized (monitor) {
            observationTime = clock.now();
            purgeExpired(observationTime);

            if (valueCount > Integer.MAX_VALUE) {
                throw new OutOfMemoryError("snapshot exceeds maximum Java array length");
            }

            snapshot = new double[(int) valueCount];
            int index = 0;
            for (Batch batch = head; batch != null; batch = batch.next) {
                for (int i = 0; i < batch.values.length; i++) {
                    snapshot[index++] = batch.values[i];
                }
            }
        }

        if (snapshot.length == 0) {
            return new Statistics(observationTime, 0L, Double.NaN, Double.NaN, Double.NaN);
        }

        heapSort(snapshot);

        double scale = 0.0;
        for (int i = 0; i < snapshot.length; i++) {
            double absoluteValue = snapshot[i] < 0.0 ? -snapshot[i] : snapshot[i];
            if (absoluteValue > scale) {
                scale = absoluteValue;
            }
        }

        double mean;
        double populationVariance;
        if (scale == 0.0) {
            mean = 0.0;
            populationVariance = 0.0;
        } else {
            double normalizedMean = 0.0;
            double sumSquaredDeviations = 0.0;

            for (int i = 0; i < snapshot.length; i++) {
                double normalizedValue = snapshot[i] / scale;
                double delta = normalizedValue - normalizedMean;
                normalizedMean += delta / (i + 1.0);
                double deltaAfterUpdate = normalizedValue - normalizedMean;
                sumSquaredDeviations += delta * deltaAfterUpdate;
            }

            mean = normalizedMean * scale;
            double normalizedVariance = sumSquaredDeviations / snapshot.length;
            if (normalizedVariance < 0.0) {
                normalizedVariance = 0.0;
            }
            populationVariance = (normalizedVariance * scale) * scale;
        }

        int middle = snapshot.length / 2;
        double median;
        if ((snapshot.length & 1) != 0) {
            median = snapshot[middle];
        } else {
            median = midpoint(snapshot[middle - 1], snapshot[middle]);
        }

        return new Statistics(
                observationTime,
                snapshot.length,
                mean,
                median,
                populationVariance);
    }

    private long purgeExpired(long observationTime) {
        long removed = 0L;
        Batch previous = null;
        Batch current = head;

        while (current != null) {
            Batch next = current.next;
            if (current.expirationTime <= observationTime) {
                removed += current.values.length;
                valueCount -= current.values.length;

                if (previous == null) {
                    head = next;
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

    private static double midpoint(double lower, double upper) {
        if (lower <= 0.0 && upper >= 0.0) {
            return (lower + upper) / 2.0;
        }
        return lower + (upper - lower) / 2.0;
    }

    private static void heapSort(double[] values) {
        int length = values.length;

        for (int start = length / 2 - 1; start >= 0; start--) {
            siftDown(values, start, length);
        }

        for (int end = length - 1; end > 0; end--) {
            double temporary = values[0];
            values[0] = values[end];
            values[end] = temporary;
            siftDown(values, 0, end);
        }
    }

    private static void siftDown(double[] values, int root, int size) {
        while (root < size / 2) {
            int child = root * 2 + 1;
            if (child + 1 < size && values[child] < values[child + 1]) {
                child++;
            }
            if (!(values[root] < values[child])) {
                return;
            }

            double temporary = values[root];
            values[root] = values[child];
            values[child] = temporary;
            root = child;
        }
    }
}
