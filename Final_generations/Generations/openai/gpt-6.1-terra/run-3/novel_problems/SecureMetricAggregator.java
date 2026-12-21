@SecureMetricAggregator.ThreadSafe
public final class SecureMetricAggregator {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Statistics(
            long observationTime,
            long count,
            double mean,
            double median,
            double variance) {
    }

    private static final int SHARD_COUNT = 32;
    private static final int PAGE_SHIFT = 10;
    private static final int PAGE_SIZE = 1 << PAGE_SHIFT;
    private static final int PAGE_MASK = PAGE_SIZE - 1;

    private final Clock clock;
    private final Shard[] shards;

    private static final class Batch {
        final double[] values;
        final long expiration;
        Batch next;

        Batch(double[] values, long expiration, Batch next) {
            this.values = values;
            this.expiration = expiration;
            this.next = next;
        }
    }

    private static final class Shard {
        Batch head;
    }

    private static final class Page {
        final double[] values = new double[PAGE_SIZE];
        Page next;
    }

    private static final class Observation {
        long time;
        long removed;
        long count;
        int pageCount;
        Page first;
        Page last;

        void add(double value) {
            int offset = (int) (count & PAGE_MASK);
            if (offset == 0) {
                if (pageCount == Integer.MAX_VALUE) {
                    throw new OutOfMemoryError("Snapshot is too large");
                }
                Page page = new Page();
                if (last == null) {
                    first = page;
                } else {
                    last.next = page;
                }
                last = page;
                pageCount++;
            }
            last.values[offset] = value;
            count++;
        }
    }

    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        this.shards = new Shard[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            shards[i] = new Shard();
        }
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
            if (value != value
                    || value == Double.POSITIVE_INFINITY
                    || value == Double.NEGATIVE_INFINITY) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copy[i] = value;
        }

        long id = Thread.currentThread().getId();
        id ^= id >>> 33;
        id *= 0xff51afd7ed558ccdl;
        id ^= id >>> 33;
        Shard shard = shards[(int) id & (SHARD_COUNT - 1)];

        synchronized (shard) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new IllegalArgumentException("expiration timestamp overflow");
            }
            shard.head = new Batch(copy, now + ttl, shard.head);
        }
    }

    public long removeExpired() {
        Observation observation = new Observation();
        observeWithLocks(0, false, observation);
        return observation.removed;
    }

    public Statistics statistics() {
        Observation observation = new Observation();
        observeWithLocks(0, true, observation);

        long count = observation.count;
        if (count == 0) {
            return new Statistics(
                    observation.time, 0, Double.NaN, Double.NaN, Double.NaN);
        }

        Page[] pages = new Page[observation.pageCount];
        Page page = observation.first;
        for (int i = 0; i < pages.length; i++) {
            pages[i] = page;
            page = page.next;
        }

        double scale = 0.0;
        for (long i = 0; i < count; i++) {
            double value = get(pages, i);
            double magnitude = value < 0.0 ? -value : value;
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
            double correction = 0.0;
            for (long i = 0; i < count; i++) {
                double value = get(pages, i) / scale;
                double next = sum + value;
                if (absolute(sum) >= absolute(value)) {
                    correction += (sum - next) + value;
                } else {
                    correction += (value - next) + sum;
                }
                sum = next;
            }

            double normalizedMean = (sum + correction) / (double) count;
            if (normalizedMean > 1.0) {
                normalizedMean = 1.0;
            } else if (normalizedMean < -1.0) {
                normalizedMean = -1.0;
            }
            mean = normalizedMean * scale;

            double squareSum = 0.0;
            double squareCorrection = 0.0;
            for (long i = 0; i < count; i++) {
                double value = get(pages, i);
                double difference;
                if ((value >= 0.0) == (mean >= 0.0)) {
                    difference = (value - mean) / scale;
                } else {
                    difference = value / scale - mean / scale;
                }
                double square = difference * difference;
                double next = squareSum + square;
                if (absolute(squareSum) >= absolute(square)) {
                    squareCorrection += (squareSum - next) + square;
                } else {
                    squareCorrection += (square - next) + squareSum;
                }
                squareSum = next;
            }
            double normalizedVariance =
                    (squareSum + squareCorrection) / (double) count;
            double standardDeviation = Math.sqrt(normalizedVariance) * scale;
            variance = standardDeviation * standardDeviation;
        }

        heapSort(pages, count);
        double median;
        if ((count & 1L) != 0) {
            median = get(pages, count / 2);
        } else {
            double left = get(pages, count / 2 - 1);
            double right = get(pages, count / 2);
            if ((left >= 0.0) == (right >= 0.0)) {
                median = left + (right - left) / 2.0;
            } else {
                median = left / 2.0 + right / 2.0;
            }
        }

        return new Statistics(observation.time, count, mean, median, variance);
    }

    private void observeWithLocks(int index, boolean copy, Observation result) {
        if (index == SHARD_COUNT) {
            result.time = clock.now();
            for (int i = 0; i < SHARD_COUNT; i++) {
                Shard shard = shards[i];
                Batch previous = null;
                Batch current = shard.head;
                while (current != null) {
                    Batch next = current.next;
                    if (current.expiration <= result.time) {
                        if (previous == null) {
                            shard.head = next;
                        } else {
                            previous.next = next;
                        }
                        result.removed += current.values.length;
                    } else {
                        if (copy) {
                            for (int j = 0; j < current.values.length; j++) {
                                result.add(current.values[j]);
                            }
                        }
                        previous = current;
                    }
                    current = next;
                }
            }
            return;
        }

        synchronized (shards[index]) {
            observeWithLocks(index + 1, copy, result);
        }
    }

    private static double absolute(double value) {
        return value < 0.0 ? -value : value;
    }

    private static double get(Page[] pages, long index) {
        return pages[(int) (index >>> PAGE_SHIFT)].values[(int) index & PAGE_MASK];
    }

    private static void set(Page[] pages, long index, double value) {
        pages[(int) (index >>> PAGE_SHIFT)].values[(int) index & PAGE_MASK] = value;
    }

    private static void heapSort(Page[] pages, long count) {
        for (long root = count / 2; root > 0;) {
            siftDown(pages, --root, count);
        }
        for (long end = count - 1; end > 0; end--) {
            double first = get(pages, 0);
            set(pages, 0, get(pages, end));
            set(pages, end, first);
            siftDown(pages, 0, end);
        }
    }

    private static void siftDown(Page[] pages, long root, long size) {
        while (root < size / 2) {
            long child = root * 2 + 1;
            if (child + 1 < size && get(pages, child) < get(pages, child + 1)) {
                child++;
            }
            double parentValue = get(pages, root);
            double childValue = get(pages, child);
            if (parentValue >= childValue) {
                return;
            }
            set(pages, root, childValue);
            set(pages, child, parentValue);
            root = child;
        }
    }
}
