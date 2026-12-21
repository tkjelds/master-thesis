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
        public final double effectiveTtl;
        public final long storedEntryCount;

        private Metrics(long tp, long fp, long fn, long tn, double f1,
                        double effectiveTtl, long storedEntryCount) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntryCount = storedEntryCount;
        }

        public long getTp() {
            return tp;
        }

        public long getFp() {
            return fp;
        }

        public long getFn() {
            return fn;
        }

        public long getTn() {
            return tn;
        }

        public double getF1() {
            return f1;
        }

        public double getEffectiveTtl() {
            return effectiveTtl;
        }

        public long getStoredEntryCount() {
            return storedEntryCount;
        }
    }

    private static final int SHARD_COUNT = 64;

    private static final class Entry {
        final String key;
        String credential;
        byte[] payload;
        long depositTime;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositTime) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
        }
    }

    private static final class Shard {
        Entry head;
    }

    private final long baseTtl;
    private final Clock clock;
    private final Shard[] shards;
    private final Object metricsLock = new Object();

    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private long storedEntryCount;

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0) {
            throw new IllegalArgumentException("baseTTL must be positive");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }

        this.baseTtl = baseTTL;
        this.clock = clock;
        this.shards = new Shard[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            shards[i] = new Shard();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new IllegalArgumentException("inputs must not be null");
        }
        if (credential.length() == 0) {
            throw new IllegalArgumentException("credential must not be empty");
        }

        byte[] retainedPayload = copy(payload);
        Shard shard = shardFor(key);

        synchronized (shard) {
            synchronized (metricsLock) {
                long depositTime = readTime();
                Entry entry = find(shard, key);
                if (entry == null) {
                    if (storedEntryCount == Long.MAX_VALUE) {
                        throw new ArithmeticException("stored-entry count exhausted");
                    }
                    entry = new Entry(key, credential, retainedPayload, depositTime);
                    entry.next = shard.head;
                    shard.head = entry;
                    storedEntryCount++;
                } else {
                    entry.credential = credential;
                    entry.payload = retainedPayload;
                    entry.depositTime = depositTime;
                }
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new IllegalArgumentException("inputs must not be null");
        }

        Shard shard = shardFor(key);
        byte[] payloadToReturn = null;

        synchronized (shard) {
            synchronized (metricsLock) {
                long now = readTime();
                double preAttemptTtl = effectiveTtl(tp, fp, fn);
                Entry entry = find(shard, key);
                boolean alive = entry != null && isAlive(entry, now, preAttemptTtl);
                boolean matches = alive && entry.credential.equals(credential);

                int classification;
                if (alive) {
                    classification = matches ? 0 : 2;
                } else {
                    classification = credential.length() == 0 ? 3 : 1;
                }

                ensureCounterCanIncrement(classification);

                if (entry != null && !alive) {
                    unlink(shard, entry);
                    storedEntryCount--;
                    entry = null;
                }

                incrementCounter(classification);
                double postAttemptTtl = effectiveTtl(tp, fp, fn);

                if (entry != null && !isAlive(entry, now, postAttemptTtl)) {
                    unlink(shard, entry);
                    storedEntryCount--;
                    entry = null;
                }

                if (matches && entry != null) {
                    payloadToReturn = entry.payload;
                }
            }
        }

        return payloadToReturn == null ? null : copy(payloadToReturn);
    }

    public void cleanup() {
        cleanupLocked(0);
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            double f1 = f1(tp, fp, fn);
            return new Metrics(tp, fp, fn, tn, f1, baseTtl * f1,
                    storedEntryCount);
        }
    }

    private void cleanupLocked(int shardIndex) {
        if (shardIndex < SHARD_COUNT) {
            synchronized (shards[shardIndex]) {
                cleanupLocked(shardIndex + 1);
            }
            return;
        }

        synchronized (metricsLock) {
            long now = readTime();
            double ttl = effectiveTtl(tp, fp, fn);

            for (Shard shard : shards) {
                Entry previous = null;
                Entry current = shard.head;
                while (current != null) {
                    Entry next = current.next;
                    if (!isAlive(current, now, ttl)) {
                        if (previous == null) {
                            shard.head = next;
                        } else {
                            previous.next = next;
                        }
                        storedEntryCount--;
                    } else {
                        previous = current;
                    }
                    current = next;
                }
            }
        }
    }

    private long readTime() {
        long now = clock.now();
        if (now < 0) {
            throw new IllegalStateException("clock returned a negative time");
        }
        return now;
    }

    private Shard shardFor(String key) {
        return shards[(key.hashCode() & 0x7fffffff) % SHARD_COUNT];
    }

    private static Entry find(Shard shard, String key) {
        Entry current = shard.head;
        while (current != null) {
            if (current.key.equals(key)) {
                return current;
            }
            current = current.next;
        }
        return null;
    }

    private static void unlink(Shard shard, Entry target) {
        Entry previous = null;
        Entry current = shard.head;
        while (current != null) {
            if (current == target) {
                if (previous == null) {
                    shard.head = current.next;
                } else {
                    previous.next = current.next;
                }
                return;
            }
            previous = current;
            current = current.next;
        }
    }

    private static boolean isAlive(Entry entry, long now, double ttl) {
        return (now - entry.depositTime) < ttl;
    }

    private double effectiveTtl(long tp, long fp, long fn) {
        return baseTtl * f1(tp, fp, fn);
    }

    private static double f1(long tp, long fp, long fn) {
        double truePositiveTerm = 2.0 * (double) tp;
        double denominator = truePositiveTerm + (double) fp + (double) fn;
        return denominator == 0.0 ? 1.0 : truePositiveTerm / denominator;
    }

    private void ensureCounterCanIncrement(int classification) {
        long counter;
        if (classification == 0) {
            counter = tp;
        } else if (classification == 1) {
            counter = fp;
        } else if (classification == 2) {
            counter = fn;
        } else {
            counter = tn;
        }

        if (counter == Long.MAX_VALUE) {
            throw new ArithmeticException("metric counter exhausted");
        }
    }

    private void incrementCounter(int classification) {
        if (classification == 0) {
            tp++;
        } else if (classification == 1) {
            fp++;
        } else if (classification == 2) {
            fn++;
        } else {
            tn++;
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
