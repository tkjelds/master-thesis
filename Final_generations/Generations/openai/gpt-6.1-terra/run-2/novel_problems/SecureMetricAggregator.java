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
            double populationVariance) {
    }

    private static final int SHARD_COUNT = 32;
    private static final double MAX_FINITE = 1.7976931348623157e308;
    private static final double NAN = 0.0 / 0.0;

    private final Clock clock;
    private final Shard[] shards;
    private volatile int nextShard;

    private static final class Shard {
        Batch head;
    }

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

    private static final class Snapshot {
        long observationTime;
        long removed;
        long count;
        SnapshotBatch batches;
    }

    private static final class SnapshotBatch {
        double[] values;
        int position;
        SnapshotBatch next;

        SnapshotBatch left;
        SnapshotBatch right;
        SnapshotBatch parent;

        SnapshotBatch(double[] values, SnapshotBatch next) {
            this.values = values;
            this.next = next;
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
        if (measurements == null || measurements.length == 0 || ttl <= 0) {
            throw new IllegalArgumentException("invalid measurements or TTL");
        }

        double[] copy = new double[measurements.length];
        for (int i = 0; i < measurements.length; i++) {
            double value = measurements[i];
            if (value != value || value > MAX_FINITE || value < -MAX_FINITE) {
                throw new IllegalArgumentException("measurements must be finite");
            }
            copy[i] = value;
        }

        int index = nextShard;
        nextShard = (index + 1) & (SHARD_COUNT - 1);
        Shard shard = shards[index];

        synchronized (shard) {
            long now = clock.now();
            if (now > 9223372036854775807L - ttl) {
                throw new IllegalArgumentException("expiration timestamp overflow");
            }
            shard.head = new Batch(copy, now + ttl, shard.head);
        }
    }

    public long removeExpired() {
        Snapshot snapshot = collect(0, false);
        return snapshot.removed;
    }

    public Statistics statistics() {
        Snapshot snapshot = collect(0, true);
        if (snapshot.count == 0) {
            return new Statistics(snapshot.observationTime, 0, NAN, NAN, NAN);
        }

        double scale = 0.0;
        for (SnapshotBatch batch = snapshot.batches; batch != null; batch = batch.next) {
            for (int i = 0; i < batch.values.length; i++) {
                double magnitude = abs(batch.values[i]);
                if (magnitude > scale) {
                    scale = magnitude;
                }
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
            for (SnapshotBatch batch = snapshot.batches; batch != null; batch = batch.next) {
                for (int i = 0; i < batch.values.length; i++) {
                    double value = batch.values[i] / scale;
                    double updated = sum + value;
                    if (abs(sum) >= abs(value)) {
                        correction += (sum - updated) + value;
                    } else {
                        correction += (value - updated) + sum;
                    }
                    sum = updated;
                }
            }
            mean = ((sum + correction) / snapshot.count) * scale;

            double squaredSum = 0.0;
            double squaredCorrection = 0.0;
            for (SnapshotBatch batch = snapshot.batches; batch != null; batch = batch.next) {
                for (int i = 0; i < batch.values.length; i++) {
                    double value = batch.values[i];
                    double difference = value - mean;
                    double normalized;
                    if (difference > MAX_FINITE || difference < -MAX_FINITE) {
                        normalized = value / scale - mean / scale;
                    } else {
                        normalized = difference / scale;
                    }

                    double square = normalized * normalized;
                    double adjusted = square - squaredCorrection;
                    double updated = squaredSum + adjusted;
                    squaredCorrection = (updated - squaredSum) - adjusted;
                    squaredSum = updated;
                }
            }
            double normalizedVariance = squaredSum / snapshot.count;
            variance = (normalizedVariance * scale) * scale;
        }

        MedianHeap heap = new MedianHeap();
        for (SnapshotBatch batch = snapshot.batches; batch != null; ) {
            SnapshotBatch next = batch.next;
            heapSort(batch.values);
            heap.add(batch);
            batch = next;
        }

        long middle = snapshot.count / 2;
        double lower = 0.0;
        double upper = 0.0;
        for (long i = 0; i <= middle; i++) {
            double value = heap.removeMinimum();
            if ((snapshot.count & 1L) == 0 && i == middle - 1) {
                lower = value;
            }
            if (i == middle) {
                upper = value;
            }
        }

        double median;
        if ((snapshot.count & 1L) != 0) {
            median = upper;
        } else if (lower < 0.0 && upper > 0.0) {
            median = (lower + upper) / 2.0;
        } else {
            median = lower + (upper - lower) / 2.0;
        }

        return new Statistics(snapshot.observationTime, snapshot.count, mean, median, variance);
    }

    private Snapshot collect(int index, boolean copyValues) {
        if (index < SHARD_COUNT) {
            synchronized (shards[index]) {
                return collect(index + 1, copyValues);
            }
        }

        Snapshot snapshot = new Snapshot();
        long now = clock.now();
        snapshot.observationTime = now;

        for (int i = 0; i < SHARD_COUNT; i++) {
            Shard shard = shards[i];
            Batch previous = null;
            Batch current = shard.head;

            while (current != null) {
                Batch next = current.next;
                if (current.expiration <= now) {
                    if (previous == null) {
                        shard.head = next;
                    } else {
                        previous.next = next;
                    }
                    snapshot.removed += current.values.length;
                } else {
                    if (copyValues) {
                        double[] values = new double[current.values.length];
                        for (int j = 0; j < values.length; j++) {
                            values[j] = current.values[j];
                        }
                        snapshot.batches = new SnapshotBatch(values, snapshot.batches);
                        snapshot.count += values.length;
                    }
                    previous = current;
                }
                current = next;
            }
        }
        return snapshot;
    }

    private static double abs(double value) {
        return value < 0.0 ? -value : value;
    }

    private static void heapSort(double[] values) {
        int size = values.length;
        for (int i = size / 2; i > 0; ) {
            i--;
            siftDown(values, i, size);
        }
        for (int end = size - 1; end > 0; end--) {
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

    private static final class MedianHeap {
        private SnapshotBatch root;
        private long size;

        void add(SnapshotBatch node) {
            node.left = null;
            node.right = null;
            node.parent = null;
            node.position = 0;
            size++;

            if (size == 1) {
                root = node;
                return;
            }

            SnapshotBatch parent = nodeAt(size / 2);
            node.parent = parent;
            if ((size & 1L) == 0) {
                parent.left = node;
            } else {
                parent.right = node;
            }

            while (node.parent != null && less(node, node.parent)) {
                swapPayload(node, node.parent);
                node = node.parent;
            }
        }

        double removeMinimum() {
            double result = root.values[root.position++];
            if (root.position == root.values.length) {
                if (size == 1) {
                    root = null;
                    size = 0;
                    return result;
                }

                SnapshotBatch last = nodeAt(size);
                root.values = last.values;
                root.position = last.position;
                if (last.parent.left == last) {
                    last.parent.left = null;
                } else {
                    last.parent.right = null;
                }
                size--;
            }

            SnapshotBatch node = root;
            while (node.left != null) {
                SnapshotBatch smaller = node.left;
                if (node.right != null && less(node.right, smaller)) {
                    smaller = node.right;
                }
                if (!less(smaller, node)) {
                    break;
                }
                swapPayload(node, smaller);
                node = smaller;
            }
            return result;
        }

        private SnapshotBatch nodeAt(long index) {
            long bit = 1;
            while (bit <= index / 2) {
                bit <<= 1;
            }
            SnapshotBatch node = root;
            for (bit >>>= 1; bit != 0; bit >>>= 1) {
                node = (index & bit) == 0 ? node.left : node.right;
            }
            return node;
        }

        private static boolean less(SnapshotBatch a, SnapshotBatch b) {
            return a.values[a.position] < b.values[b.position];
        }

        private static void swapPayload(SnapshotBatch a, SnapshotBatch b) {
            double[] values = a.values;
            int position = a.position;
            a.values = b.values;
            a.position = b.position;
            b.values = values;
            b.position = position;
        }
    }
}
