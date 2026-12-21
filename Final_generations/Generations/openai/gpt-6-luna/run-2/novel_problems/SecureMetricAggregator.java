@SecureMetricAggregator.ThreadSafe
public final class SecureMetricAggregator {
    @interface ThreadSafe {}

    @FunctionalInterface
    public interface Clock {
        long now();
    }

    public record Statistics(
            long observationTime,
            long count,
            double mean,
            double median,
            double populationVariance) {
    }

    private static final class Batch {
        final double[] values;
        final long expiration;
        Batch next;

        Batch(double[] values, long expiration) {
            this.values = values;
            this.expiration = expiration;
        }
    }

    private final Clock clock;
    private final Object monitor = new Object();
    private Batch head;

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
        for (double value : copy) {
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
        }

        long now = clock.now();
        if (now > Long.MAX_VALUE - ttl) {
            throw new ArithmeticException("expiration timestamp overflow");
        }

        Batch batch = new Batch(copy, now + ttl);
        synchronized (monitor) {
            batch.next = head;
            head = batch;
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

            long total = 0;
            for (Batch batch = head; batch != null; batch = batch.next) {
                if (total > Integer.MAX_VALUE - (long) batch.values.length) {
                    throw new IllegalStateException("too many measurements for an array snapshot");
                }
                total += batch.values.length;
            }

            snapshot = new double[(int) total];
            int offset = 0;
            for (Batch batch = head; batch != null; batch = batch.next) {
                System.arraycopy(batch.values, 0, snapshot, offset, batch.values.length);
                offset += batch.values.length;
            }
        }

        int count = snapshot.length;
        if (count == 0) {
            return new Statistics(
                    observationTime, 0, Double.NaN, Double.NaN, Double.NaN);
        }

        double scale = 0.0;
        for (double value : snapshot) {
            double absolute = Math.abs(value);
            if (absolute > scale) {
                scale = absolute;
            }
        }

        double normalizedSum = 0.0;
        double compensation = 0.0;
        double runningMean = 0.0;
        double sumSquaredDeviations = 0.0;
        int seen = 0;

        for (double value : snapshot) {
            double normalized = scale == 0.0 ? 0.0 : value / scale;

            double adjusted = normalized - compensation;
            double nextSum = normalizedSum + adjusted;
            compensation = (nextSum - normalizedSum) - adjusted;
            normalizedSum = nextSum;

            seen++;
            double delta = normalized - runningMean;
            runningMean += delta / seen;
            double deltaAfterUpdate = normalized - runningMean;
            sumSquaredDeviations += delta * deltaAfterUpdate;
        }

        double normalizedMean = normalizedSum / count;
        if (normalizedMean > 1.0) {
            normalizedMean = 1.0;
        } else if (normalizedMean < -1.0) {
            normalizedMean = -1.0;
        }
        double mean = normalizedMean * scale;

        heapSort(snapshot);
        double median;
        if ((count & 1) != 0) {
            median = snapshot[count / 2];
        } else {
            double lower = snapshot[count / 2 - 1];
            double upper = snapshot[count / 2];
            if ((lower < 0.0 && upper > 0.0) || (lower > 0.0 && upper < 0.0)) {
                median = lower / 2.0 + upper / 2.0;
            } else {
                median = lower + (upper - lower) / 2.0;
            }
        }

        double normalizedVariance = sumSquaredDeviations / count;
        if (normalizedVariance < 0.0) {
            normalizedVariance = 0.0;
        }
        double variance = (normalizedVariance * scale) * scale;

        return new Statistics(observationTime, count, mean, median, variance);
    }

    private long purgeExpired(long observationTime) {
        long removedMeasurements = 0;
        Batch previous = null;
        Batch current = head;

        while (current != null) {
            Batch next = current.next;
            if (current.expiration <= observationTime) {
                removedMeasurements += current.values.length;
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

        return removedMeasurements;
    }

    private static void heapSort(double[] values) {
        int length = values.length;
        if (length < 2) {
            return;
        }

        for (int start = length / 2 - 1; start >= 0; start--) {
            siftDown(values, start, length - 1);
        }

        for (int end = length - 1; end > 0; end--) {
            double temporary = values[0];
            values[0] = values[end];
            values[end] = temporary;
            siftDown(values, 0, end - 1);
        }
    }

    private static void siftDown(double[] values, int root, int end) {
        while (root <= (end - 1) / 2) {
            int child = root * 2 + 1;
            if (child < end && values[child] < values[child + 1]) {
                child++;
            }
            if (values[root] >= values[child]) {
                return;
            }

            double temporary = values[root];
            values[root] = values[child];
            values[child] = temporary;
            root = child;
        }
    }
}
