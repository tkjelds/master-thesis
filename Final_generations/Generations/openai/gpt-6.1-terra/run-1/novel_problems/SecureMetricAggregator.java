@SecureMetricAggregator.ThreadSafe
public class SecureMetricAggregator {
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

    private static final int PAGE_SIZE = 4096;
    private static final double MAX_FINITE = 1.7976931348623157e308;
    private static final double NAN = 0.0 / 0.0;

    private final Clock clock;
    private final Object monitor = new Object();

    private Batch head;
    private Batch tail;
    private long valueCount;

    private static final class Batch {
        final double[] values;
        final long expiration;
        Batch next;

        Batch(double[] values, long expiration) {
            this.values = values;
            this.expiration = expiration;
        }
    }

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
            if (value != value || value > MAX_FINITE || value < -MAX_FINITE) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copy[i] = value;
        }

        synchronized (monitor) {
            long now = clock.now();
            if (now > 9223372036854775807L - ttl) {
                throw new IllegalArgumentException("expiration timestamp overflow");
            }
            if (valueCount > 9223372036854775807L - copy.length) {
                throw new IllegalStateException("measurement count overflow");
            }

            Batch batch = new Batch(copy, now + ttl);
            if (tail == null) {
                head = batch;
            } else {
                tail.next = batch;
            }
            tail = batch;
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
        final long count;
        final double[][] values;

        synchronized (monitor) {
            observationTime = clock.now();
            purgeExpired(observationTime);
            count = valueCount;

            if (count == 0) {
                return new Statistics(observationTime, 0, NAN, NAN, NAN);
            }

            long pageCount = (count - 1) / PAGE_SIZE + 1;
            if (pageCount > 2147483647L) {
                throw new OutOfMemoryError("snapshot is too large");
            }

            values = new double[(int) pageCount][];
            long remaining = count;
            for (int i = 0; i < values.length; i++) {
                int length = remaining >= PAGE_SIZE ? PAGE_SIZE : (int) remaining;
                values[i] = new double[length];
                remaining -= length;
            }

            int page = 0;
            int offset = 0;
            for (Batch batch = head; batch != null; batch = batch.next) {
                for (int i = 0; i < batch.values.length; i++) {
                    values[page][offset++] = batch.values[i];
                    if (offset == values[page].length) {
                        page++;
                        offset = 0;
                    }
                }
            }
        }

        heapSort(values, count);

        double median;
        long middle = count / 2;
        if ((count & 1L) != 0) {
            median = get(values, middle);
        } else {
            double a = get(values, middle - 1);
            double b = get(values, middle);
            double sum = a + b;
            if (sum > MAX_FINITE || sum < -MAX_FINITE) {
                median = a / 2.0 + b / 2.0;
            } else {
                median = sum / 2.0;
            }
        }

        double scale = 0.0;
        for (long i = 0; i < count; i++) {
            double value = get(values, i);
            double magnitude = value < 0.0 ? -value : value;
            if (magnitude > scale) {
                scale = magnitude;
            }
        }

        if (scale == 0.0) {
            return new Statistics(observationTime, count, 0.0, median, 0.0);
        }

        CompensatedSum sum = new CompensatedSum();
        for (long i = 0; i < count; i++) {
            sum.add(get(values, i) / scale);
        }
        double normalizedMean = sum.value() / (double) count;
        double mean = normalizedMean * scale;

        CompensatedSum squaredDeviations = new CompensatedSum();
        for (long i = 0; i < count; i++) {
            double difference = get(values, i) / scale - normalizedMean;
            squaredDeviations.add(difference * difference);
        }
        double normalizedVariance = squaredDeviations.value() / (double) count;
        double variance = (normalizedVariance * scale) * scale;

        return new Statistics(observationTime, count, mean, median, variance);
    }

    // Called only while holding monitor.
    private long purgeExpired(long now) {
        long removed = 0;
        Batch previous = null;
        Batch current = head;

        while (current != null) {
            Batch next = current.next;
            if (current.expiration <= now) {
                removed += current.values.length;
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

        valueCount -= removed;
        return removed;
    }

    private static double get(double[][] pages, long index) {
        return pages[(int) (index / PAGE_SIZE)][(int) (index % PAGE_SIZE)];
    }

    private static void set(double[][] pages, long index, double value) {
        pages[(int) (index / PAGE_SIZE)][(int) (index % PAGE_SIZE)] = value;
    }

    private static void heapSort(double[][] values, long count) {
        for (long i = count / 2; i > 0; ) {
            i--;
            siftDown(values, i, count);
        }

        for (long end = count - 1; end > 0; end--) {
            double first = get(values, 0);
            set(values, 0, get(values, end));
            set(values, end, first);
            siftDown(values, 0, end);
        }
    }

    private static void siftDown(double[][] values, long root, long size) {
        double value = get(values, root);

        while (root < size / 2) {
            long child = root * 2 + 1;
            long right = child + 1;
            if (right < size && get(values, right) > get(values, child)) {
                child = right;
            }

            double childValue = get(values, child);
            if (value >= childValue) {
                break;
            }
            set(values, root, childValue);
            root = child;
        }

        set(values, root, value);
    }

    private static final class CompensatedSum {
        private double sum;
        private double correction;

        void add(double value) {
            double next = sum + value;
            double sumMagnitude = sum < 0.0 ? -sum : sum;
            double valueMagnitude = value < 0.0 ? -value : value;
            if (sumMagnitude >= valueMagnitude) {
                correction += (sum - next) + value;
            } else {
                correction += (value - next) + sum;
            }
            sum = next;
        }

        double value() {
            return sum + correction;
        }
    }
}
