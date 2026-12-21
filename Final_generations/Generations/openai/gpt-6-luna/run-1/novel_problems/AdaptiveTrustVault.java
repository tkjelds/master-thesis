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
        public final int storedEntryCount;

        private Metrics(long tp, long fp, long fn, long tn, double f1,
                        double effectiveTtl, int storedEntryCount) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntryCount = storedEntryCount;
        }

        public long getTp() { return tp; }
        public long getFp() { return fp; }
        public long getFn() { return fn; }
        public long getTn() { return tn; }
        public double getF1() { return f1; }
        public double getEffectiveTtl() { return effectiveTtl; }
        public int getStoredEntryCount() { return storedEntryCount; }
    }

    private static final int BUCKET_COUNT = 1024;
    private static final int STRIPE_COUNT = 64;

    private static final class Entry {
        final String key;
        final String credential;
        final byte[] payload;
        final long depositTime;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositTime,
              Entry next) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
            this.next = next;
        }
    }

    private static final class MetricState {
        final long tp;
        final long fp;
        final long fn;
        final long tn;
        final long version;
        final double f1;
        final double ttl;

        MetricState(long tp, long fp, long fn, long tn, long version,
                    long baseTtl) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.version = version;

            double numerator = 2.0 * (double) tp;
            double denominator = numerator + (double) fp + (double) fn;
            this.f1 = denominator == 0.0 ? 1.0 : numerator / denominator;
            this.ttl = (double) baseTtl * this.f1;
        }
    }

    private static final class Gate {
        private int readers;
        private int waitingWriters;
        private boolean writer;

        void enterRead() {
            boolean interrupted = false;
            synchronized (this) {
                while (writer || waitingWriters != 0) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                readers++;
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void leaveRead() {
            synchronized (this) {
                readers--;
                if (readers == 0) {
                    notifyAll();
                }
            }
        }

        void enterWrite() {
            boolean interrupted = false;
            synchronized (this) {
                waitingWriters++;
                try {
                    while (writer || readers != 0) {
                        try {
                            wait();
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                    writer = true;
                } finally {
                    waitingWriters--;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void leaveWrite() {
            synchronized (this) {
                writer = false;
                notifyAll();
            }
        }
    }

    private final long baseTtl;
    private final Clock clock;
    private final Entry[] buckets = new Entry[BUCKET_COUNT];
    private final Object[] stripeLocks = new Object[STRIPE_COUNT];
    private final Object metricsLock = new Object();
    private final Gate gate = new Gate();

    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private long metricVersion;

    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) {
            throw new IllegalArgumentException("base TTL must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTtl = baseTtl;
        this.clock = clock;
        for (int i = 0; i < stripeLocks.length; i++) {
            stripeLocks[i] = new Object();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        requireNonNull(key, "key");
        requireNonNull(credential, "credential");
        requireNonNull(payload, "payload");
        if (credential.length() == 0) {
            throw new IllegalArgumentException("deposit credential must not be empty");
        }

        byte[] retainedPayload = copy(payload);
        int bucket = bucketFor(key);
        Object stripe = stripeLocks[bucket % STRIPE_COUNT];

        gate.enterRead();
        try {
            synchronized (stripe) {
                long depositTime = clock.now();
                Entry previous = null;
                Entry current = buckets[bucket];

                while (current != null && !current.key.equals(key)) {
                    previous = current;
                    current = current.next;
                }

                if (current == null) {
                    buckets[bucket] =
                            new Entry(key, credential, retainedPayload, depositTime,
                                    buckets[bucket]);
                } else {
                    Entry replacement =
                            new Entry(key, credential, retainedPayload,
                                    depositTime, current.next);
                    if (previous == null) {
                        buckets[bucket] = replacement;
                    } else {
                        previous.next = replacement;
                    }
                }
            }
        } finally {
            gate.leaveRead();
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        requireNonNull(key, "key");
        requireNonNull(credential, "credential");

        int bucket = bucketFor(key);
        Object stripe = stripeLocks[bucket % STRIPE_COUNT];

        gate.enterRead();
        try {
            synchronized (stripe) {
                long decisionTime = clock.now();
                Entry entry = findEntry(bucket, key);

                for (;;) {
                    MetricState state = readMetricState();
                    boolean aliveBefore = entry != null
                            && age(decisionTime, entry.depositTime) < state.ttl;
                    boolean matches = aliveBefore
                            && credential.equals(entry.credential);

                    synchronized (metricsLock) {
                        if (metricVersion != state.version) {
                            continue;
                        }

                        int classification;
                        if (aliveBefore) {
                            classification = matches ? 0 : 2; // TP or FN
                        } else {
                            classification = credential.length() == 0 ? 3 : 1;
                            // TN or FP
                        }

                        if (metricVersion == Long.MAX_VALUE
                                || counterIsExhausted(classification)) {
                            throw new ArithmeticException("metric counter exhausted");
                        }

                        incrementCounter(classification);
                        metricVersion++;

                        MetricState updated =
                                new MetricState(tp, fp, fn, tn, metricVersion, baseTtl);

                        if (!aliveBefore && entry != null) {
                            removeEntry(bucket, entry);
                            entry = null;
                        }

                        boolean aliveAfter = entry != null
                                && age(decisionTime, entry.depositTime) < updated.ttl;
                        if (matches && aliveAfter) {
                            return copy(entry.payload);
                        }
                        return null;
                    }
                }
            }
        } finally {
            gate.leaveRead();
        }
    }

    public void cleanup() {
        gate.enterWrite();
        try {
            long cleanupTime = clock.now();
            MetricState state = readMetricState();

            for (int bucket = 0; bucket < buckets.length; bucket++) {
                Entry previous = null;
                Entry current = buckets[bucket];

                while (current != null) {
                    Entry next = current.next;
                    if (age(cleanupTime, current.depositTime) >= state.ttl) {
                        if (previous == null) {
                            buckets[bucket] = next;
                        } else {
                            previous.next = next;
                        }
                    } else {
                        previous = current;
                    }
                    current = next;
                }
            }
        } finally {
            gate.leaveWrite();
        }
    }

    public Metrics snapshotMetrics() {
        gate.enterWrite();
        try {
            MetricState state = readMetricState();
            int count = 0;
            for (int bucket = 0; bucket < buckets.length; bucket++) {
                Entry current = buckets[bucket];
                while (current != null) {
                    count++;
                    current = current.next;
                }
            }
            return new Metrics(state.tp, state.fp, state.fn, state.tn,
                    state.f1, state.ttl, count);
        } finally {
            gate.leaveWrite();
        }
    }

    private MetricState readMetricState() {
        synchronized (metricsLock) {
            return new MetricState(tp, fp, fn, tn, metricVersion, baseTtl);
        }
    }

    private boolean counterIsExhausted(int classification) {
        if (classification == 0) {
            return tp == Long.MAX_VALUE;
        }
        if (classification == 1) {
            return fp == Long.MAX_VALUE;
        }
        if (classification == 2) {
            return fn == Long.MAX_VALUE;
        }
        return tn == Long.MAX_VALUE;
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

    private Entry findEntry(int bucket, String key) {
        Entry current = buckets[bucket];
        while (current != null) {
            if (current.key.equals(key)) {
                return current;
            }
            current = current.next;
        }
        return null;
    }

    private void removeEntry(int bucket, Entry target) {
        Entry previous = null;
        Entry current = buckets[bucket];

        while (current != null) {
            if (current == target) {
                if (previous == null) {
                    buckets[bucket] = current.next;
                } else {
                    previous.next = current.next;
                }
                return;
            }
            previous = current;
            current = current.next;
        }
    }

    private static long age(long now, long depositTime) {
        return now - depositTime;
    }

    private static int bucketFor(String key) {
        int hash = key.hashCode();
        return (hash & 0x7fffffff) % BUCKET_COUNT;
    }

    private static byte[] copy(byte[] source) {
        byte[] result = new byte[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static void requireNonNull(Object value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
    }
}
