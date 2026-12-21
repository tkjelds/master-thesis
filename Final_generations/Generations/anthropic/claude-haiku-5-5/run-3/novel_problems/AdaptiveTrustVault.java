@AdaptiveTrustVault.ThreadSafe
public final class AdaptiveTrustVault {
    @interface ThreadSafe {}


    public interface Clock {
        long now();
    }

    public static final class MetricsSnapshot {
        public final long truePositives;
        public final long falsePositives;
        public final long falseNegatives;
        public final long trueNegatives;
        public final double f1;
        public final double effectiveTtl;
        public final long storedEntries;

        MetricsSnapshot(long tp, long fp, long fn, long tn, double f1, double effectiveTtl, long storedEntries) {
            this.truePositives = tp;
            this.falsePositives = fp;
            this.falseNegatives = fn;
            this.trueNegatives = tn;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntries = storedEntries;
        }
    }

    private static final class Node {
        final String key;
        String credential;
        byte[] payload;
        long depositTime;
        Node next;

        Node(String key, String credential, byte[] payload, long depositTime) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
        }
    }

    private static final class Stripe {
        Node[] buckets = new Node[16];
        int size;
    }

    private static final int STRIPES = 16;

    private final long baseTtl;
    private final Clock clock;

    // Guarded by metricsLock.
    private final Object metricsLock = new Object();
    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private double effectiveTtl;

    // Each stripe is guarded by its own monitor (the Stripe object).
    private final Stripe[] stripes = new Stripe[STRIPES];

    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) {
            throw new IllegalArgumentException("baseTtl must be positive");
        }
        requireNonNull(clock, "clock");
        this.baseTtl = baseTtl;
        this.clock = clock;
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe();
        }
        synchronized (metricsLock) {
            this.effectiveTtl = computeTtl();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        requireNonNull(key, "key");
        requireNonNull(credential, "credential");
        requireNonNull(payload, "payload");
        if (credential.length() == 0) {
            throw new IllegalArgumentException("credential must not be empty");
        }
        byte[] copy = payload.clone();
        Stripe s = stripes[stripeIndex(key.hashCode())];
        synchronized (s) {
            long now = clock.now();
            putNode(s, key, credential, copy, now);
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        requireNonNull(key, "key");
        requireNonNull(credential, "credential");
        Stripe s = stripes[stripeIndex(key.hashCode())];
        synchronized (metricsLock) {
            synchronized (s) {
                long now = clock.now();
                Node node = findNode(s, key);
                boolean aliveOld = node != null
                        && (double) (now - node.depositTime) < effectiveTtl;
                boolean matched = node != null && node.credential.equals(credential);
                boolean nonEmpty = credential.length() > 0;

                // Detect exhaustion before any mutation.
                if (aliveOld) {
                    if (matched) {
                        if (tp == Long.MAX_VALUE) {
                            throw new IllegalStateException("TP counter exhausted");
                        }
                    } else if (fn == Long.MAX_VALUE) {
                        throw new IllegalStateException("FN counter exhausted");
                    }
                } else if (nonEmpty) {
                    if (fp == Long.MAX_VALUE) {
                        throw new IllegalStateException("FP counter exhausted");
                    }
                } else if (tn == Long.MAX_VALUE) {
                    throw new IllegalStateException("TN counter exhausted");
                }

                // Classify and update exactly one counter.
                if (aliveOld) {
                    if (matched) {
                        tp++;
                    } else {
                        fn++;
                    }
                } else if (nonEmpty) {
                    fp++;
                } else {
                    tn++;
                }

                // Recompute TTL from the new metric state.
                effectiveTtl = computeTtl();

                byte[] result = null;
                if (node != null) {
                    boolean aliveNew = (double) (now - node.depositTime) < effectiveTtl;
                    if (aliveOld && aliveNew) {
                        if (matched) {
                            result = node.payload.clone();
                        }
                    } else {
                        // Expired entries are removed and never resurrected.
                        removeNode(s, key);
                    }
                }
                return result;
            }
        }
    }

    public void cleanup() {
        synchronized (metricsLock) {
            long now = clock.now();
            double ttl = effectiveTtl;
            sweepStripes(0, now, ttl);
        }
    }

    public MetricsSnapshot snapshotMetrics() {
        synchronized (metricsLock) {
            long count = countStripes(0);
            double f1 = computeF1();
            return new MetricsSnapshot(tp, fp, fn, tn, f1, effectiveTtl, count);
        }
    }

    // ---- Metric helpers (caller must hold metricsLock) ----

    private double computeF1() {
        double twoTp = 2.0 * (double) tp;
        double denom = twoTp + (double) fp + (double) fn;
        if (denom == 0.0) {
            return 1.0;
        }
        return twoTp / denom;
    }

    private double computeTtl() {
        return (double) baseTtl * computeF1();
    }

    // ---- Stripe-level helpers (caller must hold the stripe monitor) ----

    private static int stripeIndex(int h) {
        return (h & 0x7fffffff) % STRIPES;
    }

    private static int bucketIndex(int h, int length) {
        int spread = h ^ (h >>> 16);
        return (spread & 0x7fffffff) % length;
    }

    private static Node findNode(Stripe s, String key) {
        int idx = bucketIndex(key.hashCode(), s.buckets.length);
        for (Node n = s.buckets[idx]; n != null; n = n.next) {
            if (n.key.equals(key)) {
                return n;
            }
        }
        return null;
    }

    private static void putNode(Stripe s, String key, String credential, byte[] payload, long time) {
        Node existing = findNode(s, key);
        if (existing != null) {
            existing.credential = credential;
            existing.payload = payload;
            existing.depositTime = time;
            return;
        }
        if (s.size + 1 > s.buckets.length * 3 / 4) {
            resize(s);
        }
        int idx = bucketIndex(key.hashCode(), s.buckets.length);
        Node node = new Node(key, credential, payload, time);
        node.next = s.buckets[idx];
        s.buckets[idx] = node;
        s.size++;
    }

    private static void resize(Stripe s) {
        int newLen = s.buckets.length * 2;
        Node[] nb = new Node[newLen];
        for (int i = 0; i < s.buckets.length; i++) {
            Node n = s.buckets[i];
            while (n != null) {
                Node next = n.next;
                int idx = bucketIndex(n.key.hashCode(), newLen);
                n.next = nb[idx];
                nb[idx] = n;
                n = next;
            }
        }
        s.buckets = nb;
    }

    private static void removeNode(Stripe s, String key) {
        int idx = bucketIndex(key.hashCode(), s.buckets.length);
        Node prev = null;
        Node n = s.buckets[idx];
        while (n != null) {
            if (n.key.equals(key)) {
                if (prev == null) {
                    s.buckets[idx] = n.next;
                } else {
                    prev.next = n.next;
                }
                s.size--;
                return;
            }
            prev = n;
            n = n.next;
        }
    }

    private static void sweepStripe(Stripe s, long now, double ttl) {
        for (int b = 0; b < s.buckets.length; b++) {
            Node prev = null;
            Node n = s.buckets[b];
            while (n != null) {
                Node next = n.next;
                boolean alive = (double) (now - n.depositTime) < ttl;
                if (!alive) {
                    if (prev == null) {
                        s.buckets[b] = next;
                    } else {
                        prev.next = next;
                    }
                    s.size--;
                } else {
                    prev = n;
                }
                n = next;
            }
        }
    }

    // Acquires all stripe monitors in index order, holding metricsLock (already held).
    private void sweepStripes(int i, long now, double ttl) {
        if (i == STRIPES) {
            return;
        }
        synchronized (stripes[i]) {
            sweepStripe(stripes[i], now, ttl);
            sweepStripes(i + 1, now, ttl);
        }
    }

    // Acquires all stripe monitors in index order, holding metricsLock (already held).
    private long countStripes(int i) {
        if (i == STRIPES) {
            return 0L;
        }
        synchronized (stripes[i]) {
            long here = stripes[i].size;
            return here + countStripes(i + 1);
        }
    }

    private static void requireNonNull(Object o, String name) {
        if (o == null) {
            throw new NullPointerException(name + " must not be null");
        }
    }
}
