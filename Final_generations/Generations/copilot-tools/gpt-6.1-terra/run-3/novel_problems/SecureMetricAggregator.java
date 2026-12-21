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

    private static final int SHARD_COUNT = 16;

    private final Clock clock;
    private final Shard[] shards = new Shard[SHARD_COUNT];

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

    private static final class SnapshotBatch {
        final double[] values;
        final SnapshotBatch next;

        SnapshotBatch(double[] values, SnapshotBatch next) {
            this.values = values;
            this.next = next;
        }
    }

    private static final class Capture {
        final long time;
        final long count;
        final SnapshotBatch batches;

        Capture(long time, long count, SnapshotBatch batches) {
            this.time = time;
            this.count = count;
            this.batches = batches;
        }
    }

    public SecureMetricAggregator(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        for (int i = 0; i < shards.length; i++) {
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
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copy[i] = value;
        }

        int index = (int) (Thread.currentThread().getId() % SHARD_COUNT);
        Shard shard = shards[index];
        synchronized (shard) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new IllegalArgumentException("expiration timestamp overflows");
            }
            shard.head = new Batch(copy, now + ttl, shard.head);
        }
    }

    public long removeExpired() {
        return capture(0, false).count;
    }

    public Statistics statistics() {
        Capture snapshot = capture(0, true);
        long count = snapshot.count;
        if (count == 0) {
            return new Statistics(snapshot.time, 0, Double.NaN, Double.NaN, Double.NaN);
        }

        double scale = 0.0;
        for (SnapshotBatch batch = snapshot.batches; batch != null; batch = batch.next) {
            for (double value : batch.values) {
                scale = Math.max(scale, Math.abs(value));
            }
        }

        double mean = 0.0;
        double variance = 0.0;
        if (scale != 0.0) {
            double sum = 0.0;
            double correction = 0.0;
            for (SnapshotBatch batch = snapshot.batches; batch != null; batch = batch.next) {
                for (double value : batch.values) {
                    double term = value / scale;
                    double next = sum + term;
                    if (Math.abs(sum) >= Math.abs(term)) {
                        correction += (sum - next) + term;
                    } else {
                        correction += (term - next) + sum;
                    }
                    sum = next;
                }
            }

            double normalizedMean = (sum + correction) / count;
            normalizedMean = Math.max(-1.0, Math.min(1.0, normalizedMean));
            mean = normalizedMean * scale;

            double squaredSum = 0.0;
            double squaredCorrection = 0.0;
            double residualSum = 0.0;
            double residualCorrection = 0.0;
            for (SnapshotBatch batch = snapshot.batches; batch != null; batch = batch.next) {
                for (double value : batch.values) {
                    double residual = value / scale - normalizedMean;

                    double nextResidual = residualSum + residual;
                    if (Math.abs(residualSum) >= Math.abs(residual)) {
                        residualCorrection += (residualSum - nextResidual) + residual;
                    } else {
                        residualCorrection += (residual - nextResidual) + residualSum;
                    }
                    residualSum = nextResidual;

                    double square = residual * residual;
                    double nextSquared = squaredSum + square;
                    if (Math.abs(squaredSum) >= Math.abs(square)) {
                        squaredCorrection += (squaredSum - nextSquared) + square;
                    } else {
                        squaredCorrection += (square - nextSquared) + squaredSum;
                    }
                    squaredSum = nextSquared;
                }
            }

            double residualTotal = residualSum + residualCorrection;
            double normalizedVariance =
                    ((squaredSum + squaredCorrection)
                            - residualTotal * (residualTotal / count)) / count;
            normalizedVariance = Math.max(0.0, normalizedVariance);
            double standardDeviation = Math.sqrt(normalizedVariance) * scale;
            variance = standardDeviation * standardDeviation;
        }

        double lower = select(snapshot.batches, (count - 1) / 2);
        double median;
        if ((count & 1L) != 0) {
            median = lower;
        } else {
            double upper = select(snapshot.batches, count / 2);
            if ((lower <= 0.0 && upper >= 0.0)
                    || (Math.abs(lower) <= Double.MAX_VALUE / 2.0
                        && Math.abs(upper) <= Double.MAX_VALUE / 2.0)) {
                median = (lower + upper) / 2.0;
            } else {
                median = lower / 2.0 + upper / 2.0;
            }
        }

        return new Statistics(snapshot.time, count, mean, median, variance);
    }

    private Capture capture(int index, boolean copyValues) {
        if (index < shards.length) {
            synchronized (shards[index]) {
                return capture(index + 1, copyValues);
            }
        }

        long now = clock.now();
        long count = 0;
        SnapshotBatch snapshot = null;

        for (Shard shard : shards) {
            Batch previous = null;
            Batch current = shard.head;
            while (current != null) {
                if (current.expiration <= now) {
                    if (!copyValues) {
                        count += current.values.length;
                    }
                    if (previous == null) {
                        shard.head = current.next;
                    } else {
                        previous.next = current.next;
                    }
                } else {
                    if (copyValues) {
                        double[] values = new double[current.values.length];
                        System.arraycopy(current.values, 0, values, 0, values.length);
                        snapshot = new SnapshotBatch(values, snapshot);
                        count += values.length;
                    }
                    previous = current;
                }
                current = current.next;
            }
        }
        return new Capture(now, count, snapshot);
    }

    private static double select(SnapshotBatch batches, long rank) {
        long prefix = 0;
        long prefixMask = 0;

        for (int bitIndex = 0; bitIndex < Long.SIZE; bitIndex++) {
            long bit = Long.MIN_VALUE >>> bitIndex;
            long zeroCount = 0;
            for (SnapshotBatch batch = batches; batch != null; batch = batch.next) {
                for (double value : batch.values) {
                    long bits = Double.doubleToRawLongBits(value);
                    long key = bits < 0 ? ~bits : bits ^ Long.MIN_VALUE;
                    if ((key & prefixMask) == prefix && (key & bit) == 0) {
                        zeroCount++;
                    }
                }
            }
            if (rank >= zeroCount) {
                rank -= zeroCount;
                prefix |= bit;
            }
            prefixMask |= bit;
        }

        long bits = (prefix & Long.MIN_VALUE) != 0
                ? prefix ^ Long.MIN_VALUE
                : ~prefix;
        return Double.longBitsToDouble(bits);
    }
}
