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

        private Metrics(long tp, long fp, long fn, long tn, double f1,
                        double effectiveTTL, long storedEntryCount) {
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

    private interface LockedOperation {
        void run();
    }

    private final long baseTTL;
    private final Clock clock;
    private final Object metricsLock = new Object();
    private final Object[] bucketLocks = new Object[BUCKET_COUNT];
    private final Entry[] buckets = new Entry[BUCKET_COUNT];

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
        for (int i = 0; i < BUCKET_COUNT; i++) {
            bucketLocks[i] = new Object();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new NullPointerException("key, credential, and payload must not be null");
        }
        if (credential.length() == 0) {
            throw new IllegalArgumentException("credential must not be empty");
        }

        byte[] retainedPayload = copy(payload);
        int bucket = bucketIndex(key);
        synchronized (bucketLocks[bucket]) {
            long depositedAt = clock.now();
            Entry previous = null;
            Entry current = buckets[bucket];
            while (current != null) {
                if (current.key.equals(key)) {
                    Entry replacement = new Entry(key, credential, retainedPayload,
                            depositedAt, current.next);
                    if (previous == null) {
                        buckets[bucket] = replacement;
                    } else {
                        previous.next = replacement;
                    }
                    return;
                }
                previous = current;
                current = current.next;
            }
            buckets[bucket] = new Entry(key, credential, retainedPayload,
                    depositedAt, buckets[bucket]);
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new NullPointerException("key and credential must not be null");
        }

        int bucket = bucketIndex(key);
        synchronized (metricsLock) {
            synchronized (bucketLocks[bucket]) {
                long now = clock.now();
                Entry previous = null;
                Entry entry = buckets[bucket];
                while (entry != null && !entry.key.equals(key)) {
                    previous = entry;
                    entry = entry.next;
                }

                double ttlBefore = effectiveTTL();
                boolean aliveBefore = entry != null
                        && (double) (now - entry.depositedAt) < ttlBefore;
                boolean matches = aliveBefore && entry.credential.equals(credential);

                if (aliveBefore) {
                    ensureIncrementable(matches ? tp : fn);
                } else if (credential.length() != 0) {
                    ensureIncrementable(fp);
                } else {
                    ensureIncrementable(tn);
                }

                if (aliveBefore && matches) {
                    tp++;
                } else if (aliveBefore) {
                    fn++;
                } else if (credential.length() != 0) {
                    fp++;
                } else {
                    tn++;
                }

                if (entry != null && !aliveBefore) {
                    removeEntry(bucket, previous, entry);
                    entry = null;
                }

                double ttlAfter = effectiveTTL();
                if (entry != null && (double) (now - entry.depositedAt) >= ttlAfter) {
                    removeEntry(bucket, previous, entry);
                    entry = null;
                }

                if (aliveBefore && matches && entry != null) {
                    return copy(entry.payload);
                }
                return null;
            }
        }
    }

    public void cleanup() {
        synchronized (metricsLock) {
            withAllBuckets(0, new LockedOperation() {
                @Override
                public void run() {
                    long now = clock.now();
                    double ttl = effectiveTTL();
                    for (int i = 0; i < BUCKET_COUNT; i++) {
                        Entry previous = null;
                        Entry current = buckets[i];
                        while (current != null) {
                            Entry next = current.next;
                            if ((double) (now - current.depositedAt) >= ttl) {
                                if (previous == null) {
                                    buckets[i] = next;
                                } else {
                                    previous.next = next;
                                }
                            } else {
                                previous = current;
                            }
                            current = next;
                        }
                    }
                }
            });
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            final Metrics[] result = new Metrics[1];
            withAllBuckets(0, new LockedOperation() {
                @Override
                public void run() {
                    long count = 0;
                    for (int i = 0; i < BUCKET_COUNT; i++) {
                        for (Entry entry = buckets[i]; entry != null; entry = entry.next) {
                            count++;
                        }
                    }
                    double f1 = f1();
                    result[0] = new Metrics(tp, fp, fn, tn, f1,
                            baseTTL * f1, count);
                }
            });
            return result[0];
        }
    }

    private void removeEntry(int bucket, Entry previous, Entry entry) {
        if (previous == null) {
            buckets[bucket] = entry.next;
        } else {
            previous.next = entry.next;
        }
    }

    private double effectiveTTL() {
        return baseTTL * f1();
    }

    private double f1() {
        double denominator = 2.0 * (double) tp + (double) fp + (double) fn;
        if (denominator == 0.0) {
            return 1.0;
        }
        return (2.0 * (double) tp) / denominator;
    }

    private void ensureIncrementable(long counter) {
        if (counter == Long.MAX_VALUE) {
            throw new IllegalStateException("metric counter exhausted");
        }
    }

    private int bucketIndex(String key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return hash & (BUCKET_COUNT - 1);
    }

    private byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private void withAllBuckets(final int index, final LockedOperation operation) {
        if (index == BUCKET_COUNT) {
            operation.run();
            return;
        }
        synchronized (bucketLocks[index]) {
            withAllBuckets(index + 1, operation);
        }
    }
}
