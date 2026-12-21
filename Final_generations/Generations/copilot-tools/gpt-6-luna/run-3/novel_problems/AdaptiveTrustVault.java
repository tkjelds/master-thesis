@AdaptiveTrustVault.ThreadSafe
public final class AdaptiveTrustVault {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public static final class Metrics {
        public final long truePositives;
        public final long falsePositives;
        public final long falseNegatives;
        public final long trueNegatives;
        public final double f1;
        public final double effectiveTTL;
        public final long storedEntryCount;

        private Metrics(long truePositives, long falsePositives,
                        long falseNegatives, long trueNegatives,
                        double f1, double effectiveTTL, long storedEntryCount) {
            this.truePositives = truePositives;
            this.falsePositives = falsePositives;
            this.falseNegatives = falseNegatives;
            this.trueNegatives = trueNegatives;
            this.f1 = f1;
            this.effectiveTTL = effectiveTTL;
            this.storedEntryCount = storedEntryCount;
        }
    }

    private static final int BUCKET_COUNT = 64;

    private static final class Entry {
        final String key;
        final String credential;
        final byte[] payload;
        final long depositedAt;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositedAt,
              Entry next) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositedAt = depositedAt;
            this.next = next;
        }
    }

    private static final class Bucket {
        Entry head;
    }

    private final long baseTTL;
    private final Clock clock;
    private final Bucket[] buckets = new Bucket[BUCKET_COUNT];
    private final Object metricsMonitor = new Object();

    private long truePositives;
    private long falsePositives;
    private long falseNegatives;
    private long trueNegatives;
    private double f1 = 1.0;
    private double effectiveTTL;

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0) {
            throw new IllegalArgumentException("baseTTL must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTTL = baseTTL;
        this.clock = clock;
        this.effectiveTTL = baseTTL;

        for (int i = 0; i < buckets.length; i++) {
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
        if (credential.length() == 0) {
            throw new IllegalArgumentException("credential must not be empty");
        }
        if (payload == null) {
            throw new NullPointerException("payload");
        }

        byte[] retainedPayload = copy(payload);
        Bucket bucket = bucketFor(key);
        synchronized (bucket) {
            long depositedAt = clock.now();
            Entry previous = null;
            Entry current = bucket.head;
            while (current != null) {
                if (current.key.equals(key)) {
                    Entry replacement = new Entry(
                            key, credential, retainedPayload, depositedAt,
                            current.next);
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
            bucket.head = new Entry(key, credential, retainedPayload,
                                    depositedAt, bucket.head);
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (credential == null) {
            throw new NullPointerException("credential");
        }

        synchronized (metricsMonitor) {
            Bucket bucket = bucketFor(key);
            synchronized (bucket) {
                long now = clock.now();
                Entry previous = null;
                Entry entry = bucket.head;
                while (entry != null && !entry.key.equals(key)) {
                    previous = entry;
                    entry = entry.next;
                }

                boolean alive = entry != null
                        && isAlive(now, entry.depositedAt, effectiveTTL);
                boolean matches = alive && entry.credential.equals(credential);

                if (matches) {
                    ensureCounterAvailable(truePositives);
                } else if (alive) {
                    ensureCounterAvailable(falseNegatives);
                } else if (credential.length() != 0) {
                    ensureCounterAvailable(falsePositives);
                } else {
                    ensureCounterAvailable(trueNegatives);
                }

                if (entry != null && !alive) {
                    if (previous == null) {
                        bucket.head = entry.next;
                    } else {
                        previous.next = entry.next;
                    }
                    entry = null;
                }

                if (matches) {
                    truePositives++;
                } else if (alive) {
                    falseNegatives++;
                } else if (credential.length() != 0) {
                    falsePositives++;
                } else {
                    trueNegatives++;
                }
                recomputeTTL();

                if (matches && isAlive(now, entry.depositedAt, effectiveTTL)) {
                    return copy(entry.payload);
                }
                return null;
            }
        }
    }

    public void cleanup() {
        synchronized (metricsMonitor) {
            cleanupWithAllBucketsLocked(0);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsMonitor) {
            long storedEntryCount = countWithAllBucketsLocked(0);
            return new Metrics(truePositives, falsePositives, falseNegatives,
                               trueNegatives, f1, effectiveTTL,
                               storedEntryCount);
        }
    }

    private Bucket bucketFor(String key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return buckets[hash & (BUCKET_COUNT - 1)];
    }

    private static boolean isAlive(long now, long depositedAt, double ttl) {
        return now - depositedAt < ttl;
    }

    private void ensureCounterAvailable(long counter) {
        if (counter == Long.MAX_VALUE) {
            throw new ArithmeticException("metric counter exhausted");
        }
    }

    private void recomputeTTL() {
        double numerator = 2.0 * truePositives;
        double denominator = numerator + falsePositives + falseNegatives;
        f1 = denominator == 0.0 ? 1.0 : numerator / denominator;
        effectiveTTL = baseTTL * f1;
    }

    private void cleanupWithAllBucketsLocked(int index) {
        if (index == buckets.length) {
            long now = clock.now();
            for (int i = 0; i < buckets.length; i++) {
                Entry previous = null;
                Entry current = buckets[i].head;
                while (current != null) {
                    if (!isAlive(now, current.depositedAt, effectiveTTL)) {
                        if (previous == null) {
                            buckets[i].head = current.next;
                        } else {
                            previous.next = current.next;
                        }
                        current = current.next;
                    } else {
                        previous = current;
                        current = current.next;
                    }
                }
            }
            return;
        }

        synchronized (buckets[index]) {
            cleanupWithAllBucketsLocked(index + 1);
        }
    }

    private long countWithAllBucketsLocked(int index) {
        if (index == buckets.length) {
            long count = 0;
            for (int i = 0; i < buckets.length; i++) {
                for (Entry entry = buckets[i].head; entry != null;
                     entry = entry.next) {
                    count++;
                }
            }
            return count;
        }

        synchronized (buckets[index]) {
            return countWithAllBucketsLocked(index + 1);
        }
    }

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }
}
