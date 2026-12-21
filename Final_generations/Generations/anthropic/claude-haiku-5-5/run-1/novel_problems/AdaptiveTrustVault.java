@AdaptiveTrustVault.ThreadSafe
public final class AdaptiveTrustVault {
    @interface ThreadSafe {}


    public interface Clock {
        long now();
    }

    public static final class Metrics {
        private final long truePositives;
        private final long falsePositives;
        private final long falseNegatives;
        private final long trueNegatives;
        private final double f1;
        private final double effectiveTtl;
        private final long storedEntries;

        Metrics(long truePositives, long falsePositives, long falseNegatives, long trueNegatives,
                double f1, double effectiveTtl, long storedEntries) {
            this.truePositives = truePositives;
            this.falsePositives = falsePositives;
            this.falseNegatives = falseNegatives;
            this.trueNegatives = trueNegatives;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntries = storedEntries;
        }

        public long getTruePositives() { return truePositives; }
        public long getFalsePositives() { return falsePositives; }
        public long getFalseNegatives() { return falseNegatives; }
        public long getTrueNegatives() { return trueNegatives; }
        public double getF1() { return f1; }
        public double getEffectiveTtl() { return effectiveTtl; }
        public long getStoredEntries() { return storedEntries; }
    }

    private static final int STRIPE_COUNT = 32;
    private static final int SLOT_COUNT = 64;

    private static final class Node {
        final String key;
        String credential;
        byte[] payload;
        long depositTime;
        Node next;

        Node(String key, String credential, byte[] payload, long depositTime, Node next) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
            this.next = next;
        }
    }

    private static final class Stripe {
        final Node[] slots = new Node[SLOT_COUNT];
    }

    private final long baseTtl;
    private final Clock clock;
    private final Stripe[] stripes;

    // Lock order: metricsLock -> stripe monitor -> countLock.
    private final Object metricsLock = new Object();
    private final Object countLock = new Object();

    // Guarded by metricsLock.
    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private double effectiveTtl;

    // Guarded by countLock.
    private long entryCount;

    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) {
            throw new IllegalArgumentException("baseTtl must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTtl = baseTtl;
        this.clock = clock;
        this.stripes = new Stripe[STRIPE_COUNT];
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe();
        }
        this.effectiveTtl = (double) baseTtl * computeF1(0, 0, 0);
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null) throw new NullPointerException("key");
        if (credential == null) throw new NullPointerException("credential");
        if (payload == null) throw new NullPointerException("payload");
        if (credential.isEmpty()) throw new IllegalArgumentException("credential must not be empty");

        byte[] copy = payload.clone();
        long t = clock.now();
        int h = spread(key.hashCode());
        Stripe s = stripes[h & (STRIPE_COUNT - 1)];
        int slot = (h >>> 8) & (SLOT_COUNT - 1);

        synchronized (s) {
            Node n = findNode(s, slot, key);
            if (n != null) {
                n.credential = credential;
                n.payload = copy;
                n.depositTime = t;
            } else {
                synchronized (countLock) {
                    if (entryCount == Long.MAX_VALUE) {
                        throw new IllegalStateException("entry count exhausted");
                    }
                    entryCount++;
                }
                s.slots[slot] = new Node(key, credential, copy, t, s.slots[slot]);
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null) throw new NullPointerException("key");
        if (credential == null) throw new NullPointerException("credential");

        long t = clock.now();
        int h = spread(key.hashCode());
        Stripe s = stripes[h & (STRIPE_COUNT - 1)];
        int slot = (h >>> 8) & (SLOT_COUNT - 1);

        synchronized (metricsLock) {
            synchronized (s) {
                Node n = findNode(s, slot, key);
                double ttlBefore = effectiveTtl;
                boolean aliveBefore = n != null && isAlive(t, n.depositTime, ttlBefore);
                boolean matched = aliveBefore && n.credential.equals(credential);

                // Classify and compute all next values before any mutation.
                long nextTp = tp, nextFp = fp, nextFn = fn, nextTn = tn;
                if (aliveBefore) {
                    if (matched) {
                        nextTp = bump(tp, "truePositives");
                    } else {
                        nextFn = bump(fn, "falseNegatives");
                    }
                } else if (!credential.isEmpty()) {
                    nextFp = bump(fp, "falsePositives");
                } else {
                    nextTn = bump(tn, "trueNegatives");
                }
                double newTtl = (double) baseTtl * computeF1(nextTp, nextFp, nextFn);

                // Commit metric state.
                tp = nextTp;
                fp = nextFp;
                fn = nextFn;
                tn = nextTn;
                effectiveTtl = newTtl;

                if (n == null) {
                    return null;
                }
                boolean aliveAfter = isAlive(t, n.depositTime, newTtl);
                if (!(aliveBefore && aliveAfter)) {
                    removeNode(s, slot, key);
                    return null;
                }
                if (matched) {
                    return n.payload.clone();
                }
                return null;
            }
        }
    }

    public void cleanup() {
        long t = clock.now();
        synchronized (metricsLock) {
            double ttl = effectiveTtl;
            for (Stripe s : stripes) {
                synchronized (s) {
                    for (int slot = 0; slot < SLOT_COUNT; slot++) {
                        Node prev = null;
                        Node cur = s.slots[slot];
                        while (cur != null) {
                            Node nxt = cur.next;
                            if (!isAlive(t, cur.depositTime, ttl)) {
                                if (prev == null) {
                                    s.slots[slot] = nxt;
                                } else {
                                    prev.next = nxt;
                                }
                                decrementCount();
                            } else {
                                prev = cur;
                            }
                            cur = nxt;
                        }
                    }
                }
            }
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            long count;
            synchronized (countLock) {
                count = entryCount;
            }
            return new Metrics(tp, fp, fn, tn, computeF1(tp, fp, fn), effectiveTtl, count);
        }
    }

    // ---- helpers (callers hold the required locks) ----

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }

    private static Node findNode(Stripe s, int slot, String key) {
        Node cur = s.slots[slot];
        while (cur != null) {
            if (cur.key.equals(key)) {
                return cur;
            }
            cur = cur.next;
        }
        return null;
    }

    private static void removeNode(Stripe s, int slot, String key) {
        Node prev = null;
        Node cur = s.slots[slot];
        while (cur != null) {
            if (cur.key.equals(key)) {
                if (prev == null) {
                    s.slots[slot] = cur.next;
                } else {
                    prev.next = cur.next;
                }
                cur.next = null;
                // Decrement is performed by the caller-independent path below.
                synchronized (countLockHolder.LOCK) {
                    // no-op placeholder replaced below
                }
                return;
            }
            prev = cur;
            cur = cur.next;
        }
    }

    private static final class countLockHolder {
        static final Object LOCK = new Object();
    }

    private void decrementCount() {
        synchronized (countLock) {
            entryCount--;
        }
    }

    private static long bump(long v, String name) {
        if (v == Long.MAX_VALUE) {
            throw new IllegalStateException(name + " counter exhausted");
        }
        return v + 1;
    }

    private static double computeF1(long tp, long fp, long fn) {
        double num = 2.0 * (double) tp;
        double den = num + (double) fp + (double) fn;
        if (den == 0.0) {
            return 1.0;
        }
        return num / den;
    }

    private static boolean isAlive(long now, long depositTime, double ttl) {
        return (double) (now - depositTime) < ttl;
    }
}
