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

    private final Clock clock;
    private final Shard[] shards = new Shard[SHARD_COUNT];
    private final Object selectionLock = new Object();
    private int nextShard;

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

    private static final class Value {
        final double number;
        Value next;

        Value(double number, Value next) {
            this.number = number;
            this.next = next;
        }
    }

    private static final class Capture {
        long time;
        long removed;
        long count;
        Value values;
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
        if (measurements == null || measurements.length == 0 || ttl <= 0) {
            throw new IllegalArgumentException("invalid measurements or TTL");
        }

        double[] copy = measurements.clone();
        for (double value : copy) {
            if (value - value != 0.0) {
                throw new IllegalArgumentException("measurements must be finite");
            }
        }

        int index;
        synchronized (selectionLock) {
            index = nextShard;
            nextShard = (nextShard + 1) % SHARD_COUNT;
        }

        Shard shard = shards[index];
        synchronized (shard) {
            long now = clock.now();
            if (ttl > 0x7fffffffffffffffL - now) {
                throw new IllegalArgumentException("expiration timestamp overflow");
            }
            shard.head = new Batch(copy, now + ttl, shard.head);
        }
    }

    public long removeExpired() {
        Capture capture = new Capture();
        captureUnderLocks(0, capture, false);
        return capture.removed;
    }

    public Statistics statistics() {
        Capture capture = new Capture();
        captureUnderLocks(0, capture, true);

        if (capture.count == 0) {
            double nan = 0.0 / 0.0;
            return new Statistics(capture.time, 0, nan, nan, nan);
        }

        double mean = 0.0;
        long seen = 0;
        for (Value value = capture.values; value != null; value = value.next) {
            seen++;
            double n = (double) seen;
            if ((mean >= 0.0 && value.number >= 0.0)
                    || (mean <= 0.0 && value.number <= 0.0)) {
                mean += (value.number - mean) / n;
            } else {
                mean = mean * (1.0 - 1.0 / n) + value.number / n;
            }
        }

        double scale = 0.0;
        double sumSquares = 1.0;
        boolean infiniteVariance = false;
        for (Value value = capture.values; value != null; value = value.next) {
            double difference = value.number - mean;
            if (difference - difference != 0.0) {
                infiniteVariance = true;
                break;
            }
            double absolute = difference < 0.0 ? -difference : difference;
            if (absolute != 0.0) {
                if (scale < absolute) {
                    double ratio = scale / absolute;
                    sumSquares = 1.0 + sumSquares * ratio * ratio;
                    scale = absolute;
                } else {
                    double ratio = absolute / scale;
                    sumSquares += ratio * ratio;
                }
            }
        }

        double variance;
        if (infiniteVariance) {
            variance = 1.0 / 0.0;
        } else if (scale == 0.0) {
            variance = 0.0;
        } else {
            variance = (scale * (sumSquares / (double) capture.count)) * scale;
        }

        Value sorted = sort(capture.values, capture.count);
        long lowerIndex = (capture.count - 1) / 2;
        long upperIndex = capture.count / 2;
        Value current = sorted;
        for (long i = 0; i < lowerIndex; i++) {
            current = current.next;
        }
        double lower = current.number;
        double median = lower;
        if (lowerIndex != upperIndex) {
            double upper = current.next.number;
            if ((lower >= 0.0 && upper >= 0.0)
                    || (lower <= 0.0 && upper <= 0.0)) {
                median = lower + (upper - lower) / 2.0;
            } else {
                median = (lower + upper) / 2.0;
            }
        }

        return new Statistics(capture.time, capture.count, mean, median, variance);
    }

    private void captureUnderLocks(int index, Capture capture, boolean copyValues) {
        if (index == shards.length) {
            capture.time = clock.now();
            for (Shard shard : shards) {
                Batch previous = null;
                Batch batch = shard.head;
                while (batch != null) {
                    Batch next = batch.next;
                    if (batch.expiration <= capture.time) {
                        if (previous == null) {
                            shard.head = next;
                        } else {
                            previous.next = next;
                        }
                        capture.removed += batch.values.length;
                    } else {
                        if (copyValues) {
                            for (double number : batch.values) {
                                capture.values = new Value(number, capture.values);
                                capture.count++;
                            }
                        }
                        previous = batch;
                    }
                    batch = next;
                }
            }
            return;
        }

        synchronized (shards[index]) {
            captureUnderLocks(index + 1, capture, copyValues);
        }
    }

    private static Value sort(Value head, long count) {
        for (long run = 1; run < count; ) {
            Value input = head;
            Value output = null;
            Value tail = null;

            while (input != null) {
                Value left = input;
                Value right = input;
                long leftSize = 0;
                for (long i = 0; i < run && right != null; i++) {
                    leftSize++;
                    right = right.next;
                }
                long rightSize = run;

                while (leftSize > 0 || (rightSize > 0 && right != null)) {
                    Value chosen;
                    if (leftSize == 0) {
                        chosen = right;
                        right = right.next;
                        rightSize--;
                    } else if (rightSize == 0 || right == null
                            || left.number <= right.number) {
                        chosen = left;
                        left = left.next;
                        leftSize--;
                    } else {
                        chosen = right;
                        right = right.next;
                        rightSize--;
                    }

                    if (tail == null) {
                        output = chosen;
                    } else {
                        tail.next = chosen;
                    }
                    tail = chosen;
                }
                input = right;
            }

            tail.next = null;
            head = output;
            if (run > count / 2) {
                break;
            }
            run *= 2;
        }
        return head;
    }
}
