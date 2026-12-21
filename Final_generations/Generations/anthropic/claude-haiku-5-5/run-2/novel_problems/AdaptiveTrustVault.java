@AdaptiveTrustVault.ThreadSafe
public final class AdaptiveTrustVault {
    @interface ThreadSafe {}


    public interface Clock {
        long now();
    }

    public static final class MetricsSnapshot {
        private final long truePositives;
        private final long falsePositives;
        private final long falseNegatives;
        private final long trueNegatives;
        private final double f1;
        private final long effectiveTtl;
        private final long storedEntries;

        private MetricsSnapshot(long tp, long fp, long fn, long tn,
                                double f1, long effectiveTtl, long storedEntries) {
            this.truePositives = tp;
            this.falsePositives = fp;
            this.falseNegatives = fn;
            this.trueNegatives = tn;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntries = storedEntries;
        }

        public long getTruePositives() { return truePositives; }
        public long getFalsePositives() { return falsePositives; }
        public long getFalseNegatives() { return falseNegatives; }
        public long getTrueNegatives() { return trueNegatives; }
        public double getF1() { return f1; }
        public long getEffectiveTtl() { return effectiveTtl; }
        public long getStoredEntries() { return storedEntries; }
    }

    private static final int STRIPE_COUNT = 64;
    private static final int STRIPE_MASK = STRIPE_COUNT - 1;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 29;

    private static final int KIND_TP = 0;
    private static final int KIND_FN = 1;
    private static final int KIND_FP = 2;
    private static final int KIND_TN = 3;

    private static final class Node {
        final String key;
        final int hash;
        String credential;
        byte[] payload;
        long depositTime;
        Node next;

        Node(String key, int hash, String credential, byte[] payload, long depositTime) {
            this.key = key;
            this.hash = hash;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[INITIAL_BUCKETS];
        int size;
    }

    private final long baseTtl;
    private final Clock clock;

    // Entry storage: each stripe is guarded by its own monitor.
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];

    // Metrics state: guarded by metricsLock (always acquired after any stripe lock).
    private final Object metricsLock = new Object();
    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private double f1 = 1.0;
    private long effectiveTtl;
    private long storedEntries;

    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) {
            throw new IllegalArgumentException("baseTtl must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTtl = baseTtl;
        this.clock = clock;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe();
        }
        refreshMetricsLocked();
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null) throw new NullPointerException("key");
        if (credential == null) throw new NullPointerException("credential");
        if (payload == null) throw new NullPointerException("payload");
        if (credential.isEmpty()) {
            throw new IllegalArgumentException("credential must not be empty");
        }
        byte[] copy = payload.clone();
        int h = hash(key);
        Stripe s = stripes[h & STRIPE_MASK];
        synchronized (s) {
            synchronized (metricsLock) {
                long now = clock.now();
                Node e = findNode(s, h, key);
                if (e != null) {
                    e.credential = credential;
                    e.payload = copy;
                    e.depositTime = now;
                } else {
                    if (storedEntries == Long.MAX_VALUE) {
                        throw new IllegalStateException("stored entry counter exhausted");
                    }
                    insertNode(s, new Node(key, h, credential, copy, now));
                    storedEntries++;
                }
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null) throw new NullPointerException("key");
        if (credential == null) throw new NullPointerException("credential");
        int h = hash(key);
        Stripe s = stripes[h & STRIPE_MASK];
        synchronized (s) {
            synchronized (metricsLock) {
                long now = clock.now();
                Node e = findNode(s, h, key);
                boolean hasEntry = e != null;
                long oldTtl = effectiveTtl;
                boolean aliveOld = hasEntry && (now - e.depositTime) < oldTtl;
                boolean credMatch = aliveOld && e.credential.equals(credential);

                int kind;
                if (aliveOld) {
                    kind = credMatch ? KIND_TP : KIND_FN;
                } else {
                    kind = credential.isEmpty() ? KIND_TN : KIND_FP;
                }

                // Detect exhaustion before any mutation.
                if (counterValue(kind) == Long.MAX_VALUE) {
                    throw new IllegalStateException("metric counter exhausted");
                }

                incrementCounter(kind);
                refreshMetricsLocked();

                boolean aliveNew = hasEntry && (now - e.depositTime) < effectiveTtl;
                if (hasEntry && (!aliveOld || !aliveNew)) {
                    removeNode(s, e);
                    storedEntries--;
                }

                if (aliveOld && aliveNew && credMatch) {
                    return e.payload.clone();
                }
                return null;
            }
        }
    }

    public void cleanup() {
        lockAllStripesAndCleanup(0);
    }

    public MetricsSnapshot snapshotMetrics() {
        synchronized (metricsLock) {
            return new MetricsSnapshot(tp, fp, fn, tn, f1, effectiveTtl, storedEntries);
        }
    }

    // ---- cleanup helpers ----

    private void lockAllStripesAndCleanup(int index) {
        if (index == STRIPE_COUNT) {
            synchronized (metricsLock) {
                long now = clock.now();
                long ttl = effectiveTtl;
                for (int i = 0; i < STRIPE_COUNT; i++) {
                    sweepStripe(stripes[i], now, ttl);
                }
            }
            return;
        }
        synchronized (stripes[index]) {
            lockAllStripesAndCleanup(index + 1);
        }
    }

    // Caller must hold the stripe lock and metricsLock.
    private void sweepStripe(Stripe s, long now, long ttl) {
        Node[] t = s.buckets;
        for (int i = 0; i < t.length; i++) {
            Node prev = null;
            Node n = t[i];
            while (n != null) {
                Node next = n.next;
                if ((now - n.depositTime) >= ttl) {
                    if (prev == null) {
                        t[i] = next;
                    } else {
                        prev.next = next;
                    }
                    s.size--;
                    storedEntries--;
                } else {
                    prev = n;
                }
                n = next;
            }
        }
    }

    // ---- metrics helpers (caller holds metricsLock) ----

    private long counterValue(int kind) {
        switch (kind) {
            case KIND_TP: return tp;
            case KIND_FN: return fn;
            case KIND_FP: return fp;
            default: return tn;
        }
    }

    private void incrementCounter(int kind) {
        switch (kind) {
            case KIND_TP: tp++; break;
            case KIND_FN: fn++; break;
            case KIND_FP: fp++; break;
            default: tn++; break;
        }
    }

    private void refreshMetricsLocked() {
        double tp2 = 2.0 * (double) tp;
        double denom = tp2 + (double) fp + (double) fn;
        f1 = (denom == 0.0) ? 1.0 : tp2 / denom;
        double scaled = (double) baseTtl * f1;
        if (scaled >= (double) Long.MAX_VALUE) {
            effectiveTtl = Long.MAX_VALUE;
        } else {
            effectiveTtl = (long) scaled;
        }
    }

    // ---- stripe table helpers (caller holds the stripe lock) ----

    private static int hash(String key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static Node findNode(Stripe s, int h, String key) {
        Node[] t = s.buckets;
        int idx = (h >>> 6) & (t.length - 1);
        for (Node n = t[idx]; n != null; n = n.next) {
            if (n.hash == h && n.key.equals(key)) {
                return n;
            }
        }
        return null;
    }

    private static void insertNode(Stripe s, Node n) {
        if (s.size + 1 > s.buckets.length * 2 && s.buckets.length < MAX_BUCKETS) {
            resize(s);
        }
        Node[] t = s.buckets;
        int idx = (n.hash >>> 6) & (t.length - 1);
        n.next = t[idx];
        t[idx] = n;
        s.size++;
    }

    private static void resize(Stripe s) {
        Node[] old = s.buckets;
        Node[] nt = new Node[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Node n = old[i];
            while (n != null) {
                Node next = n.next;
                int idx = (n.hash >>> 6) & (nt.length - 1);
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        s.buckets = nt;
    }

    private static void removeNode(Stripe s, Node target) {
        Node[] t = s.buckets;
        int idx = (target.hash >>> 6) & (t.length - 1);
        Node prev = null;
        for (Node n = t[idx]; n != null; n = n.next) {
            if (n == target) {
                if (prev == null) {
                    t[idx] = n.next;
                } else {
                    prev.next = n.next;
                }
                n.next = null;
                s.size--;
                return;
            }
            prev = n;
        }
    }
}
