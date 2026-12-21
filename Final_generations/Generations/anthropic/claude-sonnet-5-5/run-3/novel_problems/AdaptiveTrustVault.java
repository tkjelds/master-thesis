@AdaptiveTrustVault.ThreadSafe
public class AdaptiveTrustVault {
    @interface ThreadSafe {}


    public interface Clock {
        long now();
    }

    public static final class Metrics {
        private final long tp, fp, fn, tn;
        private final double f1;
        private final double effectiveTtl;
        private final long storedEntries;

        Metrics(long tp, long fp, long fn, long tn, double f1, double effectiveTtl, long storedEntries) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntries = storedEntries;
        }

        public long getTp() { return tp; }
        public long getFp() { return fp; }
        public long getFn() { return fn; }
        public long getTn() { return tn; }
        public double getF1() { return f1; }
        public double getEffectiveTtl() { return effectiveTtl; }
        public long getStoredEntries() { return storedEntries; }
    }

    private static final class Node {
        final String key;
        final String credential;
        final byte[] payload;
        final long time;
        Node next;

        Node(String key, String credential, byte[] payload, long time) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.time = time;
        }
    }

    private static final class Stripe {
        Node[] table = new Node[8];
        int size = 0;
    }

    private static final int STRIPES = 16;

    private final long baseTtl;
    private final Clock clock;
    private final Stripe[] stripes = new Stripe[STRIPES];

    // Guarded by metricsLock
    private final Object metricsLock = new Object();
    private long tp, fp, fn, tn;
    private long storedCount;

    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) {
            throw new IllegalArgumentException("baseTtl must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTtl = baseTtl;
        this.clock = clock;
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe();
        }
    }

    // ---- metric helpers (call with metricsLock held) ----

    private double currentF1() {
        double denom = 2.0 * tp + (double) fp + (double) fn;
        if (denom == 0.0) {
            return 1.0;
        }
        return (2.0 * tp) / denom;
    }

    private double currentTtl() {
        return (double) baseTtl * currentF1();
    }

    private static boolean isAlive(long now, long depositTime, double ttl) {
        long age = now - depositTime;
        if (age < 0) {
            age = 0;
        }
        return (double) age < ttl;
    }

    // ---- stripe helpers (call with stripe lock held) ----

    private static int hash(String key) {
        int h = key.hashCode();
        h ^= (h >>> 16);
        return h & 0x7fffffff;
    }

    private Stripe stripeFor(String key) {
        return stripes[hash(key) % STRIPES];
    }

    private static Node find(Stripe s, String key) {
        int idx = hash(key) % s.table.length;
        for (Node n = s.table[idx]; n != null; n = n.next) {
            if (n.key.equals(key)) {
                return n;
            }
        }
        return null;
    }

    private static boolean removeNode(Stripe s, String key) {
        int idx = hash(key) % s.table.length;
        Node prev = null;
        for (Node n = s.table[idx]; n != null; prev = n, n = n.next) {
            if (n.key.equals(key)) {
                if (prev == null) {
                    s.table[idx] = n.next;
                } else {
                    prev.next = n.next;
                }
                s.size--;
                return true;
            }
        }
        return false;
    }

    private static void resizeIfNeeded(Stripe s) {
        if (s.size * 4 <= s.table.length * 3) {
            return;
        }
        Node[] old = s.table;
        Node[] nt = new Node[old.length * 2];
        for (int i = 0; i < old.length; i++) {
            Node n = old[i];
            while (n != null) {
                Node next = n.next;
                int idx = hash(n.key) % nt.length;
                n.next = nt[idx];
                nt[idx] = n;
                n = next;
            }
        }
        s.table = nt;
    }

    private static boolean credentialsEqual(String a, String b) {
        int la = a.length();
        int lb = b.length();
        int diff = la ^ lb;
        int len = la < lb ? la : lb;
        for (int i = 0; i < len; i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    // ---- public API ----

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new NullPointerException("null argument");
        }
        if (credential.isEmpty()) {
            throw new IllegalArgumentException("empty credential not permitted");
        }
        byte[] copy = payload.clone();
        Stripe s = stripeFor(key);
        synchronized (s) {
            long now = clock.now();
            Node node = new Node(key, credential, copy, now);
            boolean existed = removeNode(s, key);
            int idx = hash(key) % s.table.length;
            node.next = s.table[idx];
            s.table[idx] = node;
            s.size++;
            resizeIfNeeded(s);
            if (!existed) {
                synchronized (metricsLock) {
                    storedCount++;
                }
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new NullPointerException("null argument");
        }
        Stripe s = stripeFor(key);
        synchronized (s) {
            long now = clock.now();
            Node n = find(s, key);
            synchronized (metricsLock) {
                double oldTtl = currentTtl();
                boolean alive = n != null && isAlive(now, n.time, oldTtl);
                boolean match = alive && credentialsEqual(n.credential, credential);

                int kind; // 0 TP, 1 FN, 2 FP, 3 TN
                if (alive) {
                    kind = match ? 0 : 1;
                } else {
                    kind = credential.isEmpty() ? 3 : 2;
                }
                long cur;
                switch (kind) {
                    case 0: cur = tp; break;
                    case 1: cur = fn; break;
                    case 2: cur = fp; break;
                    default: cur = tn; break;
                }
                if (cur == Long.MAX_VALUE) {
                    throw new IllegalStateException("metric counter exhausted");
                }

                if (n != null && !alive) {
                    removeNode(s, key);
                    storedCount--;
                }

                switch (kind) {
                    case 0: tp++; break;
                    case 1: fn++; break;
                    case 2: fp++; break;
                    default: tn++; break;
                }

                double newTtl = currentTtl();
                byte[] result = null;
                if (alive) {
                    boolean aliveNew = isAlive(now, n.time, newTtl);
                    if (!aliveNew) {
                        removeNode(s, key);
                        storedCount--;
                    } else if (match) {
                        result = n.payload.clone();
                    }
                }
                return result;
            }
        }
    }

    public int cleanup() {
        return cleanupFrom(0);
    }

    // Acquires all stripe locks in index order, then performs the sweep.
    private int cleanupFrom(int i) {
        if (i < STRIPES) {
            synchronized (stripes[i]) {
                return cleanupFrom(i + 1);
            }
        }
        long now = clock.now();
        synchronized (metricsLock) {
            double ttl = currentTtl();
            int removed = 0;
            for (int k = 0; k < STRIPES; k++) {
                Stripe s = stripes[k];
                for (int b = 0; b < s.table.length; b++) {
                    Node prev = null;
                    Node n = s.table[b];
                    while (n != null) {
                        Node next = n.next;
                        if (!isAlive(now, n.time, ttl)) {
                            if (prev == null) {
                                s.table[b] = next;
                            } else {
                                prev.next = next;
                            }
                            s.size--;
                            removed++;
                        } else {
                            prev = n;
                        }
                        n = next;
                    }
                }
            }
            storedCount -= removed;
            return removed;
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            double f1 = currentF1();
            return new Metrics(tp, fp, fn, tn, f1, (double) baseTtl * f1, storedCount);
        }
    }
}
