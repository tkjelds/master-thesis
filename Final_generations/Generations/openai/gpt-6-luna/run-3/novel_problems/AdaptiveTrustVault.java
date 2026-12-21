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

    private static final int STRIPE_COUNT = 64;

    private static final class Entry {
        final String key;
        final String credential;
        final byte[] payload;
        final long depositTime;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositTime, Entry next) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
            this.next = next;
        }
    }

    private final long baseTTL;
    private final Clock clock;
    private final Object metricsMonitor = new Object();
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];
    private final Entry[] buckets = new Entry[STRIPE_COUNT];

    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private double f1 = 1.0;
    private double effectiveTTL;

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0) {
            throw new IllegalArgumentException("baseTTL must be positive");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }

        this.baseTTL = baseTTL;
        this.clock = clock;
        this.effectiveTTL = (double) baseTTL;

        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripeLocks[i] = new Object();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new IllegalArgumentException("inputs must not be null");
        }
        if (credential.length() == 0) {
            throw new IllegalArgumentException("deposit credential must not be empty");
        }

        byte[] retainedPayload = copy(payload);
        int stripe = stripeFor(key);

        synchronized (stripeLocks[stripe]) {
            long depositTime = clock.now();
            Entry previous = null;
            Entry current = buckets[stripe];

            while (current != null) {
                if (current.key.equals(key)) {
                    Entry replacement = new Entry(
                            key, credential, retainedPayload, depositTime, current.next);
                    if (previous == null) {
                        buckets[stripe] = replacement;
                    } else {
                        previous.next = replacement;
                    }
                    return;
                }
                previous = current;
                current = current.next;
            }

            buckets[stripe] = new Entry(key, credential, retainedPayload,
                    depositTime, buckets[stripe]);
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new IllegalArgumentException("inputs must not be null");
        }

        int stripe = stripeFor(key);
        synchronized (metricsMonitor) {
            synchronized (stripeLocks[stripe]) {
                long now = clock.now();
                Entry previous = null;
                Entry entry = buckets[stripe];

                while (entry != null && !entry.key.equals(key)) {
                    previous = entry;
                    entry = entry.next;
                }

                boolean aliveBeforeAttempt =
                        entry != null && isAlive(now, entry, effectiveTTL);
                boolean matches = aliveBeforeAttempt && entry.credential.equals(credential);

                if (aliveBeforeAttempt) {
                    ensureCanIncrement(matches ? tp : fn);
                } else if (credential.length() != 0) {
                    ensureCanIncrement(fp);
                } else {
                    ensureCanIncrement(tn);
                }

                if (aliveBeforeAttempt) {
                    if (matches) {
                        tp++;
                    } else {
                        fn++;
                    }
                } else if (credential.length() != 0) {
                    fp++;
                } else {
                    tn++;
                }

                recomputeTTL();

                boolean aliveAfterAttempt =
                        aliveBeforeAttempt && isAlive(now, entry, effectiveTTL);

                if (!aliveBeforeAttempt || !aliveAfterAttempt) {
                    if (entry != null) {
                        if (previous == null) {
                            buckets[stripe] = entry.next;
                        } else {
                            previous.next = entry.next;
                        }
                    }
                    return null;
                }

                return matches ? copy(entry.payload) : null;
            }
        }
    }

    public void cleanup() {
        synchronized (metricsMonitor) {
            cleanupWithAllStripes(0);
        }
    }

    private void cleanupWithAllStripes(int stripe) {
        if (stripe < STRIPE_COUNT) {
            synchronized (stripeLocks[stripe]) {
                cleanupWithAllStripes(stripe + 1);
            }
            return;
        }

        long now = clock.now();
        double ttl = effectiveTTL;

        for (int i = 0; i < STRIPE_COUNT; i++) {
            Entry previous = null;
            Entry current = buckets[i];

            while (current != null) {
                if (!isAlive(now, current, ttl)) {
                    if (previous == null) {
                        buckets[i] = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    current = previous == null ? buckets[i] : previous.next;
                } else {
                    previous = current;
                    current = current.next;
                }
            }
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsMonitor) {
            return snapshotWithAllStripes(0);
        }
    }

    private Metrics snapshotWithAllStripes(int stripe) {
        if (stripe < STRIPE_COUNT) {
            synchronized (stripeLocks[stripe]) {
                return snapshotWithAllStripes(stripe + 1);
            }
        }

        long count = 0;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            Entry current = buckets[i];
            while (current != null) {
                count++;
                current = current.next;
            }
        }

        return new Metrics(tp, fp, fn, tn, f1, effectiveTTL, count);
    }

    private void recomputeTTL() {
        double numerator = 2.0 * (double) tp;
        double denominator = numerator + (double) fp + (double) fn;
        f1 = denominator == 0.0 ? 1.0 : numerator / denominator;
        effectiveTTL = (double) baseTTL * f1;
    }

    private static void ensureCanIncrement(long counter) {
        if (counter == Long.MAX_VALUE) {
            throw new ArithmeticException("metric counter exhausted");
        }
    }

    private static boolean isAlive(long now, Entry entry, double ttl) {
        return now - entry.depositTime < ttl;
    }

    private static int stripeFor(String key) {
        return key.hashCode() & (STRIPE_COUNT - 1);
    }

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }
}
