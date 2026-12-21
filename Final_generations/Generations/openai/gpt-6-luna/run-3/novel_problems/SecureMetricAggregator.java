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

    private static final double MAX_FINITE = 1.7976931348623157e308;

    private static final class Batch {
        final double[] values;
        final long expiration;
        Batch next;

        Batch(double[] values, long expiration) {
            this.values = values;
            this.expiration = expiration;
        }
    }

    private static final class SnapshotValue {
        final double value;
        SnapshotValue next;

        SnapshotValue(double value) {
            this.value = value;
        }
    }

    private final Clock clock;
    private final Object monitor = new Object();

    private Batch head;
    private Batch tail;
    private long totalMeasurements;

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

        double[] copied = new double[measurements.length];
        for (int i = 0; i < measurements.length; i++) {
            double value = measurements[i];
            if (!(value <= MAX_FINITE && value >= -MAX_FINITE)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copied[i] = value;
        }

        long now = clock.now();
        if (ttl > Long.MAX_VALUE - now) {
            throw new ArithmeticException("expiration timestamp overflow");
        }
        long expiration = now + ttl;
        Batch batch = new Batch(copied, expiration);

        synchronized (monitor) {
            if (Long.MAX_VALUE - totalMeasurements < copied.length) {
                throw new IllegalStateException("measurement count overflow");
            }
            if (tail == null) {
                head = batch;
                tail = batch;
            } else {
                tail.next = batch;
                tail = batch;
            }
            totalMeasurements += copied.length;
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
        SnapshotValue snapshotHead = null;
        SnapshotValue snapshotTail = null;
        long count;

        synchronized (monitor) {
            purgeExpired(now);
            count = totalMeasurements;

            for (Batch batch = head; batch != null; batch = batch.next) {
                for (double value : batch.values) {
                    SnapshotValue copied = new SnapshotValue(value);
                    if (snapshotTail == null) {
                        snapshotHead = copied;
                        snapshotTail = copied;
                    } else {
                        snapshotTail.next = copied;
                        snapshotTail = copied;
                    }
                }
            }
        }

        if (count == 0) {
            double nan = 0.0 / 0.0;
            return new Statistics(now, 0, nan, nan, nan);
        }

        double mean = calculateMean(snapshotHead, count);
        SnapshotValue sorted = sort(snapshotHead);
        double median = calculateMedian(sorted, count);
        double variance = calculatePopulationVariance(sorted, count, mean);

        return new Statistics(now, count, mean, median, variance);
    }

    private long purgeExpired(long now) {
        long removed = 0;
        Batch previous = null;
        Batch current = head;

        while (current != null) {
            Batch next = current.next;
            if (current.expiration <= now) {
                removed += current.values.length;
                totalMeasurements -= current.values.length;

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

    private static double calculateMean(SnapshotValue values, long count) {
        double mean = 0.0;
        long seen = 0;

        for (SnapshotValue current = values; current != null; current = current.next) {
            seen++;
            double value = current.value;

            if (seen == 1) {
                mean = value;
            } else {
                double divisor = (double) seen;
                boolean sameSign =
                        (mean >= 0.0 && value >= 0.0)
                                || (mean <= 0.0 && value <= 0.0);

                if (sameSign) {
                    mean += (value - mean) / divisor;
                } else {
                    mean = mean * (((double) seen - 1.0) / divisor)
                            + value / divisor;
                }
            }
        }

        return mean;
    }

    private static double calculateMedian(SnapshotValue sorted, long count) {
        long middle = count / 2;
        SnapshotValue current = sorted;

        for (long i = 0; i < middle; i++) {
            current = current.next;
        }

        if ((count & 1L) != 0L) {
            return current.value;
        }

        double upper = current.value;
        double lower = sorted.value;
        for (long i = 0; i < middle - 1; i++) {
            sorted = sorted.next;
        }
        lower = sorted.value;

        if ((lower >= 0.0 && upper >= 0.0) || (lower <= 0.0 && upper <= 0.0)) {
            return lower + (upper - lower) / 2.0;
        }
        return lower / 2.0 + upper / 2.0;
    }

    private static double calculatePopulationVariance(
            SnapshotValue values, long count, double mean) {
        double scale = 0.0;
        double sumSquares = 0.0;

        for (SnapshotValue current = values; current != null; current = current.next) {
            double difference = current.value - mean;
            double absoluteDifference = difference < 0.0 ? -difference : difference;

            if (absoluteDifference > MAX_FINITE) {
                return 1.0 / 0.0;
            }
            if (absoluteDifference == 0.0) {
                continue;
            }

            if (scale < absoluteDifference) {
                double ratio = scale / absoluteDifference;
                sumSquares = 1.0 + sumSquares * ratio * ratio;
                scale = absoluteDifference;
            } else {
                double ratio = absoluteDifference / scale;
                sumSquares += ratio * ratio;
            }
        }

        if (scale == 0.0) {
            return 0.0;
        }

        double fraction = sumSquares / (double) count;
        double standardDeviation = scale * squareRoot(fraction);
        return standardDeviation * standardDeviation;
    }

    private static double squareRoot(double value) {
        if (value == 0.0 || value == 1.0 / 0.0) {
            return value;
        }

        double estimate = value >= 1.0 ? value : 1.0;
        for (;;) {
            double next = (estimate + value / estimate) / 2.0;
            if (next == estimate || next == 0.0) {
                return estimate;
            }
            estimate = next;
        }
    }

    private static SnapshotValue sort(SnapshotValue head) {
        if (head == null || head.next == null) {
            return head;
        }

        SnapshotValue slow = head;
        SnapshotValue fast = head.next;
        while (fast != null && fast.next != null) {
            slow = slow.next;
            fast = fast.next.next;
        }

        SnapshotValue right = slow.next;
        slow.next = null;

        return merge(sort(head), sort(right));
    }

    private static SnapshotValue merge(SnapshotValue left, SnapshotValue right) {
        SnapshotValue dummy = new SnapshotValue(0.0);
        SnapshotValue tail = dummy;

        while (left != null && right != null) {
            if (left.value <= right.value) {
                tail.next = left;
                left = left.next;
            } else {
                tail.next = right;
                right = right.next;
            }
            tail = tail.next;
        }

        tail.next = left != null ? left : right;
        return dummy.next;
    }
}
