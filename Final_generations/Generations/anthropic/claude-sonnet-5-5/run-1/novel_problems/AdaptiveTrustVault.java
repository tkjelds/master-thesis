import java.lang.*;

@AdaptiveTrustVault.ThreadSafe
public class AdaptiveTrustVault {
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
        public final int storedEntries;

        Metrics(long tp, long fp, long fn, long tn, double f1, double effectiveTtl, int storedEntries) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntries = storedEntries;
        }
    }

    private static final class Entry {
        final String key;
        final String credential;
        final byte[] payload;
        final long depositTime;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositTime) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
        }
    }

    private static final class Stripe {
        Entry[] table = new Entry[8];
        int size = 0;

        private static int hash(String key) {
            int h = key.hashCode();
            return h ^ (h >>> 16);
        }

        private int index(String key, int len) {
            return (hash(key) >>> 4) & (len - 1);
        }

        Entry find(String key) {
            Entry e = table[index(key, table.length)];
            while (e != null) {
                if (e.key.equals(key)) return e;
                e = e.next;
            }
            return null;
        }

        // returns true if an existing entry was replaced
        boolean put(Entry ne) {
            boolean replaced = remove(ne.key);
            if (size + 1 > table.length * 3 / 4) resize();
            int i = index(ne.key, table.length);
            ne.next = table[i];
            table[i] = ne;
            size++;
            return replaced;
        }

        boolean remove(String key) {
            int i = index(key, table.length);
            Entry prev = null;
            Entry e = table[i];
            while (e != null) {
                if (e.key.equals(key)) {
                    if (prev == null) table[i] = e.next;
                    else prev.next = e.next;
                    e.next = null;
                    size--;
                    return true;
                }
                prev = e;
                e = e.next;
            }
            return false;
        }

        private void resize() {
            Entry[] old = table;
            Entry[] nt = new Entry[old.length * 2];
            for (int b = 0; b < old.length; b++) {
                Entry e = old[b];
                while (e != null) {
                    Entry nx = e.next;
                    int i = index(e.key, nt.length);
                    e.next = nt[i];
                    nt[i] = e;
                    e = nx;
                }
            }
            table = nt;
        }

        int removeExpired(long now, double ttl) {
            int removed = 0;
            for (int b = 0; b < table.length; b++) {
                Entry prev = null;
                Entry e = table[b];
                while (e != null) {
                    Entry nx = e.next;
                    if (!isAlive(e, now, ttl)) {
                        if (prev == null) table[b] = nx;
                        else prev.next = nx;
                        e.next = null;
                        size--;
                        removed++;
                    } else {
                        prev = e;
                    }
                    e = nx;
                }
            }
            return removed;
        }
    }

    private static final int STRIPES = 16;

    private final long baseTtl;
    private final Clock clock;
    private final Stripe[] stripes = new Stripe[STRIPES];

    // Lock order: stripe locks (ascending index) then metricsLock.
    private final Object metricsLock = new Object();
    private long tp, fp, fn, tn;
    private double f1 = 1.0;
    private double ttl;
    private int storedCount = 0;

    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) throw new IllegalArgumentException("baseTtl must be positive");
        if (clock == null) throw new NullPointerException("clock");
        this.baseTtl = baseTtl;
        this.clock = clock;
        for (int i = 0; i < STRIPES; i++) stripes[i] = new Stripe();
        this.ttl = (double) baseTtl;
    }

    private static boolean isAlive(Entry e, long now, double ttl) {
        long age = now - e.depositTime;
        if (age < 0) age = 0;
        return (double) age < ttl;
    }

    private Stripe stripeFor(String key) {
        int h = key.hashCode();
        h ^= (h >>> 16);
        return stripes[h & (STRIPES - 1)];
    }

    private static boolean credEquals(String a, String b) {
        int la = a.length();
        int lb = b.length();
        int diff = la ^ lb;
        int n = la < lb ? la : lb;
        for (int i = 0; i < n; i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    // must hold metricsLock
    private void recomputeLocked() {
        double denom = 2.0 * (double) tp + (double) fp + (double) fn;
        if (denom == 0.0) {
            f1 = 1.0;
        } else {
            f1 = (2.0 * (double) tp) / denom;
        }
        ttl = (double) baseTtl * f1;
    }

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
            synchronized (metricsLock) {
                long now = clock.now();
                Entry ne = new Entry(key, credential, copy, now);
                boolean replaced = s.put(ne);
                if (!replaced) storedCount++;
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new NullPointerException("null argument");
        }
        Stripe s = stripeFor(key);
        synchronized (s) {
            Entry e = s.find(key);
            synchronized (metricsLock) {
                long now = clock.now();
                boolean alive = e != null && isAlive(e, now, ttl);
                boolean match = alive && credEquals(e.credential, credential);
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
                switch (kind) {
                    case 0: tp++; break;
                    case 1: fn++; break;
                    case 2: fp++; break;
                    default: tn++; break;
                }
                recomputeLocked();
                boolean aliveNow = alive && isAlive(e, now, ttl);
                if (e != null && !aliveNow) {
                    s.remove(key);
                    storedCount--;
                }
                if (match && aliveNow) {
                    return e.payload.clone();
                }
                return null;
            }
        }
    }

    private int cleanupFrom(int idx) {
        if (idx == STRIPES) {
            synchronized (metricsLock) {
                long now = clock.now();
                int removed = 0;
                for (int i = 0; i < STRIPES; i++) {
                    removed += stripes[i].removeExpired(now, ttl);
                }
                storedCount -= removed;
                return removed;
            }
        }
        synchronized (stripes[idx]) {
            return cleanupFrom(idx + 1);
        }
    }

    public int cleanup() {
        return cleanupFrom(0);
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return new Metrics(tp, fp, fn, tn, f1, ttl, storedCount);
        }
    }
}
