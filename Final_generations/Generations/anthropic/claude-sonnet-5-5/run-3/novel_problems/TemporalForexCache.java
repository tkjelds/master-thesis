import java.io.Serializable;

@TemporalForexCache.ThreadSafe
public class TemporalForexCache {
    @interface ThreadSafe {}


    public interface Clock {
        long now();
    }

    public static final class Conversion {
        private final double value;
        private final long revision;
        private final long observationTime;

        Conversion(double value, long revision, long observationTime) {
            this.value = value;
            this.revision = revision;
            this.observationTime = observationTime;
        }

        public double value() { return value; }
        public long revision() { return revision; }
        public long observationTime() { return observationTime; }

        @Override
        public String toString() {
            return "Conversion[value=" + value + ", revision=" + revision
                    + ", observationTime=" + observationTime + "]";
        }
    }

    public static final class Snapshot {
        private final String[] currencies;
        private final double[] rates;
        private final long[] expirations;
        private final long revision;
        private final long observationTime;

        Snapshot(String[] c, double[] r, long[] e, long revision, long observationTime) {
            this.currencies = c;
            this.rates = r;
            this.expirations = e;
            this.revision = revision;
            this.observationTime = observationTime;
        }

        public int size() { return currencies.length; }
        public String currency(int i) { return currencies[i]; }
        public double rate(int i) { return rates[i]; }
        public long expiration(int i) { return expirations[i]; }
        public boolean isValid(int i) { return expirations[i] > observationTime; }
        public long revision() { return revision; }
        public long observationTime() { return observationTime; }
        public String[] currencies() { return currencies.clone(); }
        public double[] rates() { return rates.clone(); }
        public long[] expirations() { return expirations.clone(); }
    }

    private static final class Node {
        final String key;
        double rate;
        long expiry;
        Node next;

        Node(String key, double rate, long expiry, Node next) {
            this.key = key;
            this.rate = rate;
            this.expiry = expiry;
            this.next = next;
        }
    }

    private final Clock clock;
    private final Object lock = new Object();

    // Guarded by lock
    private Node[] table = new Node[16];
    private int size = 0;
    private long revision = 0;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    private static void checkName(String s) {
        if (s == null || s.isEmpty()) {
            throw new IllegalArgumentException("invalid currency name");
        }
    }

    private static void checkRate(double r) {
        if (Double.isNaN(r) || Double.isInfinite(r) || r <= 0.0) {
            throw new IllegalArgumentException("invalid rate");
        }
    }

    private static int index(String key, int length) {
        int h = key.hashCode();
        h ^= (h >>> 16);
        return h & (length - 1);
    }

    // ---- unsynchronized helpers; callers hold lock ----

    private Node find(String key) {
        Node n = table[index(key, table.length)];
        while (n != null) {
            if (n.key.equals(key)) return n;
            n = n.next;
        }
        return null;
    }

    private void ensureCapacity(int additional) {
        long needed = (long) size + additional;
        int len = table.length;
        if (needed * 4 <= (long) len * 3) return;
        long newLen = len;
        while (needed * 4 > newLen * 3) {
            newLen <<= 1;
            if (newLen >= (1 << 30)) { newLen = 1 << 30; break; }
        }
        if (newLen == len) return;
        Node[] nt = new Node[(int) newLen];
        for (int i = 0; i < len; i++) {
            Node n = table[i];
            while (n != null) {
                Node nx = n.next;
                int idx = index(n.key, nt.length);
                n.next = nt[idx];
                nt[idx] = n;
                n = nx;
            }
        }
        table = nt;
    }

    private void put(String key, double rate, long expiry) {
        Node n = find(key);
        if (n != null) {
            n.rate = rate;
            n.expiry = expiry;
            return;
        }
        int idx = index(key, table.length);
        table[idx] = new Node(key, rate, expiry, table[idx]);
        size++;
    }

    // ---- public API ----

    public void updateRate(String currency, double rate, long ttl) {
        checkName(currency);
        checkRate(rate);
        if (ttl <= 0) throw new IllegalArgumentException("ttl must be positive");
        synchronized (lock) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new ArithmeticException("expiration overflow");
            }
            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }
            ensureCapacity(1);
            put(currency, rate, now + ttl);
            revision++;
        }
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("arrays must not be null");
        }
        final String[] cs = currencies.clone();
        final double[] rs = rates.clone();
        if (cs.length == 0 || cs.length != rs.length) {
            throw new IllegalArgumentException("arrays empty or mismatched");
        }
        if (ttl <= 0) throw new IllegalArgumentException("ttl must be positive");
        int n = cs.length;
        for (int i = 0; i < n; i++) {
            checkName(cs[i]);
            checkRate(rs[i]);
        }
        // duplicate detection with local open-addressing set
        int cap = 4;
        while (cap < n * 2 + 1) cap <<= 1;
        String[] seen = new String[cap];
        for (int i = 0; i < n; i++) {
            int idx = index(cs[i], cap);
            while (seen[idx] != null) {
                if (seen[idx].equals(cs[i])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
                idx = (idx + 1) & (cap - 1);
            }
            seen[idx] = cs[i];
        }
        synchronized (lock) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new ArithmeticException("expiration overflow");
            }
            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }
            long exp = now + ttl;
            ensureCapacity(n);
            for (int i = 0; i < n; i++) {
                put(cs[i], rs[i], exp);
            }
            revision++;
        }
    }

    public Conversion convert(String from, String to, double amount) {
        checkName(from);
        checkName(to);
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("invalid amount");
        }
        double fromRate;
        double toRate;
        long rev;
        long now;
        synchronized (lock) {
            now = clock.now();
            Node f = find(from);
            Node t = find(to);
            if (f == null || f.expiry <= now) {
                throw new IllegalStateException("missing or expired rate: " + from);
            }
            if (t == null || t.expiry <= now) {
                throw new IllegalStateException("missing or expired rate: " + to);
            }
            fromRate = f.rate;
            toRate = t.rate;
            rev = revision;
        }
        double value = amount / fromRate * toRate;
        return new Conversion(value, rev, now);
    }

    public int prune() {
        synchronized (lock) {
            long now = clock.now();
            int count = 0;
            for (int i = 0; i < table.length; i++) {
                for (Node n = table[i]; n != null; n = n.next) {
                    if (n.expiry <= now) count++;
                }
            }
            if (count == 0) return 0;
            if (revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }
            for (int i = 0; i < table.length; i++) {
                Node prev = null;
                Node n = table[i];
                while (n != null) {
                    Node nx = n.next;
                    if (n.expiry <= now) {
                        if (prev == null) table[i] = nx;
                        else prev.next = nx;
                    } else {
                        prev = n;
                    }
                    n = nx;
                }
            }
            size -= count;
            revision++;
            return count;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long now = clock.now();
            String[] cs = new String[size];
            double[] rs = new double[size];
            long[] es = new long[size];
            int k = 0;
            for (int i = 0; i < table.length; i++) {
                for (Node n = table[i]; n != null; n = n.next) {
                    cs[k] = n.key;
                    rs[k] = n.rate;
                    es[k] = n.expiry;
                    k++;
                }
            }
            return new Snapshot(cs, rs, es, revision, now);
        }
    }
}
