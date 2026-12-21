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

    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    public void put(double[] measurements, long ttl) {
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        if (measurements == null || measurements.length == 0) {
            throw new IllegalArgumentException("measurements must not be null or empty");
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
        if (now > Long.MAX_VALUE - ttl) {
            throw new ArithmeticException("expiration timestamp overflow");
        }

        Batch batch = new Batch(copy, now + ttl);
        synchronized (monitor) {
            if (tail == null) {
                head = batch;
            } else {
                tail.next = batch;
            }
            tail = batch;
        }
    }

    public long removeExpired() {
        long now = clock.now();
        synchronized (monitor) {
            return purgeExpiredLocked(now);
        }
    }

    public Statistics statistics() {
        long now = clock.now();
        double[] snapshot;
        synchronized (monitor) {
            purgeExpiredLocked(now);

            long count = 0;
            for (Batch batch = head; batch != null; batch = batch.next) {
                count += batch.values.length;
            }
            if (count > Integer.MAX_VALUE) {
                throw new IllegalStateException("too many measurements to create a snapshot");
            }

            snapshot = new double[(int) count];
            int offset = 0;
            for (Batch batch = head; batch != null; batch = batch.next) {
                System.arraycopy(batch.values, 0, snapshot, offset, batch.values.length);
                offset += batch.values.length;
            }
        }

        if (snapshot.length == 0) {
            return new Statistics(now, 0, Double.NaN, Double.NaN, Double.NaN);
        }

        double scale = 0.0;
        for (double value : snapshot) {
            double absolute = Math.abs(value);
            if (absolute > scale) {
                scale = absolute;
            }
        }

        double normalizedMean = 0.0;
        if (scale != 0.0) {
            double sum = 0.0;
            double compensation = 0.0;
            for (double value : snapshot) {
                double adjusted = value / scale - compensation;
                double nextSum = sum + adjusted;
                compensation = (nextSum - sum) - adjusted;
                sum = nextSum;
            }
            normalizedMean = sum / snapshot.length;
            if (normalizedMean > 1.0) {
                normalizedMean = 1.0;
            } else if (normalizedMean < -1.0) {
                normalizedMean = -1.0;
            }
        }
        double mean = scale * normalizedMean;

        sortAscending(snapshot);
        int middle = snapshot.length / 2;
        double median;
        if ((snapshot.length & 1) != 0) {
            median = snapshot[middle];
        } else {
            median = average(snapshot[middle - 1], snapshot[middle]);
        }

        double variance = 0.0;
        if (scale != 0.0) {
            double sumSquares = 0.0;
            double compensation = 0.0;
            for (double value : snapshot) {
                double difference = value / scale - normalizedMean;
                double square = difference * difference;
                double adjusted = square - compensation;
                double nextSum = sumSquares + adjusted;
                compensation = (nextSum - sumSquares) - adjusted;
                sumSquares = nextSum;
            }
            double normalizedVariance = sumSquares / snapshot.length;
            double standardDeviation = scale * Math.sqrt(normalizedVariance);
            variance = standardDeviation * standardDeviation;
        }

        return new Statistics(snapshot.length, snapshot.length, mean, median, variance);
    }

    private long purgeExpiredLocked(long now) {
        long removed = 0;
        Batch previous = null;
        Batch current = head;

        while (current != null) {
            if (current.expiration <= now) {
                removed += current.values.length;
                if (previous == null) {
                    head = current.next;
                } else {
                    previous.next = current.next;
                }
                if (tail == current) {
                    tail = previous;
                }
                current = current.next;
            } else {
                previous = current;
                current = current.next;
            }
        }

        return removed;
    }

    private static double average(double first, double second) {
        if ((first < 0.0 && second < 0.0) || (first >= 0.0 && second >= 0.0)) {
            return first + (second - first) / 2.0;
        }
        return first / 2.0 + second / 2.0;
    }

    private static void sortAscending(double[] values) {
        int size = values.length;
        for (int root = size / 2 - 1; root >= 0; root--) {
            siftDown(values, root, size);
        }
        for (int end = size - 1; end > 0; end--) {
            double value = values[0];
            values[0] = values[end];
            values[end] = value;
            siftDown(values, 0, end);
        }
    }

    private static void siftDown(double[] values, int root, int size) {
        while (size > 1 && root <= (size - 2) / 2) {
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
