@AdaptiveTrustVault.ThreadSafe
public final class AdaptiveTrustVault {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public static final class Metrics {
        public final long tp;
        public final long fp;
        public final long fn;
        public final long tn;
        public final double f1;
        public final double effectiveTTL;
        public final long storedEntryCount;

        private Metrics(long tp, long fp, long fn, long tn,
                       double f1, double effectiveTTL, long storedEntryCount) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTTL = effectiveTTL;
            this.storedEntryCount = storedEntryCount;
        }

        public long getTP() {
            return tp;
        }

        public long getFP() {
            return fp;
        }

        public long getFN() {
            return fn;
        }

        public long getTN() {
            return tn;
        }

        public double getF1() {
            return f1;
        }

        public double getEffectiveTTL() {
            return effectiveTTL;
        }

        public long getStoredEntryCount() {
            return storedEntryCount;
        }
    }

    private static final int BUCKET_COUNT = 64;

    private static final class Entry {
        final String key;
        final String credential;
        final byte[] payload;
        final long depositedAt;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositedAt, Entry next) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositedAt = depositedAt;
            this.next = next;
        }
    }

    private static final class Bucket {
        final Object monitor = new Object();
        Entry head;
    }

    private interface LockedAction {
        void run();
    }

    private final long baseTTL;
    private final Clock clock;
    private final Bucket[] buckets;
    private final Object metricsMonitor = new Object();

    private long tp;
    private long fp;
    private long fn;
    private long tn;

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0) {
            throw new IllegalArgumentException("baseTTL must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }

        this.baseTTL = baseTTL;
        this.clock = clock;
        this.buckets = new Bucket[BUCKET_COUNT];
        for (int i = 0; i < BUCKET_COUNT; i++) {
            buckets[i] = new Bucket();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (credential == null) {
            throw new NullPointerException("credential");
        }
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (credential.length() == 0) {
            throw new IllegalArgumentException("credential must not be empty");
        }

        byte[] payloadCopy = copyBytes(payload);
        Bucket bucket = buckets[bucketIndex(key)];

        synchronized (bucket.monitor) {
            long depositedAt = currentTime();
            Entry previous = null;
            Entry current = bucket.head;

            while (current != null) {
                if (current.key.equals(key)) {
                    Entry replacement = new Entry(
                            key, credential, payloadCopy, depositedAt, current.next);
                    if (previous == null) {
                        bucket.head = replacement;
                    } else {
                        previous.next = replacement;
                    }
                    return;
                }
                previous = current;
                current = current.next;
            }

            bucket.head = new Entry(key, credential, payloadCopy, depositedAt, bucket.head);
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (credential == null) {
            throw new NullPointerException("credential");
        }

        Bucket bucket = buckets[bucketIndex(key)];

        synchronized (bucket.monitor) {
            synchronized (metricsMonitor) {
                long now = currentTime();
                double oldTTL = effectiveTTL(tp, fp, fn);

                Entry previous = null;
                Entry entry = bucket.head;
                while (entry != null && !entry.key.equals(key)) {
                    previous = entry;
                    entry = entry.next;
                }

                boolean aliveBeforeAttempt =
                        entry != null && isAlive(now, entry.depositedAt, oldTTL);
                boolean matches = aliveBeforeAttempt && entry.credential.equals(credential);

                int counterToIncrement;
                if (aliveBeforeAttempt) {
                    counterToIncrement = matches ? 0 : 2;
                } else {
                    counterToIncrement = credential.length() == 0 ? 3 : 1;
                }

                ensureCounterAvailable(counterToIncrement);

                if (counterToIncrement == 0) {
                    tp++;
                } else if (counterToIncrement == 1) {
                    fp++;
                } else if (counterToIncrement == 2) {
                    fn++;
                } else {
                    tn++;
                }

                if (entry != null && !aliveBeforeAttempt) {
                    removeEntry(bucket, previous, entry);
                    return null;
                }

                double newTTL = effectiveTTL(tp, fp, fn);
                boolean aliveAfterAttempt =
                        entry != null && isAlive(now, entry.depositedAt, newTTL);

                if (entry != null && !aliveAfterAttempt) {
                    removeEntry(bucket, previous, entry);
                }

                if (matches && aliveAfterAttempt) {
                    return copyBytes(entry.payload);
                }
                return null;
            }
        }
    }

    public void cleanup() {
        withAllBuckets(0, new LockedAction() {
            @Override
            public void run() {
                cleanupWithAllBucketsLocked();
            }
        });
    }

    public Metrics snapshotMetrics() {
        final Metrics[] result = new Metrics[1];

        withAllBuckets(0, new LockedAction() {
            @Override
            public void run() {
                synchronized (metricsMonitor) {
                    long count = 0;
                    for (int i = 0; i < buckets.length; i++) {
                        Entry entry = buckets[i].head;
                        while (entry != null) {
                            count++;
                            entry = entry.next;
                        }
                    }

                    double score = f1Score(tp, fp, fn);
                    result[0] = new Metrics(
                            tp, fp, fn, tn, score, baseTTL * score, count);
                }
            }
        });

        return result[0];
    }

    private void cleanupWithAllBucketsLocked() {
        synchronized (metricsMonitor) {
            long now = currentTime();
            double ttl = effectiveTTL(tp, fp, fn);

            for (int i = 0; i < buckets.length; i++) {
                Bucket bucket = buckets[i];
                Entry previous = null;
                Entry entry = bucket.head;

                while (entry != null) {
                    Entry next = entry.next;
                    if (!isAlive(now, entry.depositedAt, ttl)) {
                        if (previous == null) {
                            bucket.head = next;
                        } else {
                            previous.next = next;
                        }
                    } else {
                        previous = entry;
                    }
                    entry = next;
                }
            }
        }
    }

    private void withAllBuckets(final int index, final LockedAction action) {
        if (index == buckets.length) {
            action.run();
            return;
        }

        synchronized (buckets[index].monitor) {
            withAllBuckets(index + 1, action);
        }
    }

    private int bucketIndex(String key) {
        return (key.hashCode() & 0x7fffffff) % BUCKET_COUNT;
    }

    private long currentTime() {
        long now = clock.now();
        if (now < 0) {
            throw new IllegalStateException("clock returned a negative time");
        }
        return now;
    }

    private boolean isAlive(long now, long depositedAt, double ttl) {
        return now - depositedAt < ttl;
    }

    private double effectiveTTL(long truePositives, long falsePositives, long falseNegatives) {
        return baseTTL * f1Score(truePositives, falsePositives, falseNegatives);
    }

    private double f1Score(long truePositives, long falsePositives, long falseNegatives) {
        double numerator = 2.0 * (double) truePositives;
        double denominator = numerator
                + (double) falsePositives
                + (double) falseNegatives;
        return denominator == 0.0 ? 1.0 : numerator / denominator;
    }

    private void ensureCounterAvailable(int counter) {
        long value;
        if (counter == 0) {
            value = tp;
        } else if (counter == 1) {
            value = fp;
        } else if (counter == 2) {
            value = fn;
        } else {
            value = tn;
        }

        if (value == Long.MAX_VALUE) {
            throw new ArithmeticException("metric counter exhausted");
        }
    }

    private void removeEntry(Bucket bucket, Entry previous, Entry entry) {
        if (previous == null) {
            bucket.head = entry.next;
        } else {
            previous.next = entry.next;
        }
    }

    private byte[] copyBytes(byte[] source) {
        byte[] copy = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }
}
