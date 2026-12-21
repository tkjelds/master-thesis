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

    public static final class RateEntry {
        private final String currency;
        private final double rate;
        private final long expiration;

        RateEntry(String currency, double rate, long expiration) {
            this.currency = currency;
            this.rate = rate;
            this.expiration = expiration;
        }

        public String currency() { return currency; }
        public double rate() { return rate; }
        public long expiration() { return expiration; }
    }

    public static final class Snapshot {
        private final long revision;
        private final long observationTime;
        private final RateEntry[] entries;

        Snapshot(long revision, long observationTime, RateEntry[] entries) {
            this.revision = revision;
            this.observationTime = observationTime;
            this.entries = entries;
        }

        public long revision() { return revision; }
        public long observationTime() { return observationTime; }

        /** Returns a fresh copy of the entries (including any expired but unpruned ones). */
        public RateEntry[] entries() {
            RateEntry[] c = new RateEntry[entries.length];
            for (int i = 0; i < c.length; i++) c[i] = entries[i];
            return c;
        }
    }

    // Simple hash map of immutable entries; guarded externally by the cache monitor
    // (or used thread-confined for duplicate detection).
    private static final class Node {
        RateEntry entry;
        Node next;
        Node(RateEntry entry, Node next) {
            this.entry = entry;
            this.next = next;
        }
    }

    private static final class RateMap {
        private Node[] table = new Node[16];
        private int size = 0;

        private static int hash(String k) {
            int h = k.hashCode();
            return h ^ (h >>> 16);
        }

        RateEntry get(String key) {
            int idx = hash(key) & (table.length - 1);
            for (Node n = table[idx]; n != null; n = n.next) {
                if (n.entry.currency.equals(key)) return n.entry;
            }
            return null;
        }

        void put(RateEntry e) {
            int idx = hash(e.currency) & (table.length - 1);
            for (Node n = table[idx]; n != null; n = n.next) {
                if (n.entry.currency.equals(e.currency)) {
                    n.entry = e;
                    return;
                }
            }
            table[idx] = new Node(e, table[idx]);
            size++;
            if (size > table.length - (table.length >> 2)) resize();
        }

        private void resize() {
            Node[] old = table;
            Node[] nt = new Node[old.length * 2];
            for (int i = 0; i < old.length; i++) {
                Node n = old[i];
                while (n != null) {
                    Node next = n.next;
                    int idx = hash(n.entry.currency) & (nt.length - 1);
                    n.next = nt[idx];
                    nt[idx] = n;
                    n = next;
                }
            }
            table = nt;
        }

        int countExpired(long now) {
            int c = 0;
            for (int i = 0; i < table.length; i++) {
                for (Node n = table[i]; n != null; n = n.next) {
                    if (n.entry.expiration <= now) c++;
                }
            }
            return c;
        }

        int removeExpired(long now) {
            int removed = 0;
            for (int i = 0; i < table.length; i++) {
                Node head = null;
                Node tail = null;
                Node n = table[i];
                while (n != null) {
                    Node next = n.next;
                    if (n.entry.expiration <= now) {
                        removed++;
                    } else {
                        n.next = null;
                        if (tail == null) head = n; else tail.next = n;
                        tail = n;
                    }
                    n = next;
                }
                table[i] = head;
            }
            size -= removed;
            return removed;
        }

        RateEntry[] toArray() {
            RateEntry[] out = new RateEntry[size];
            int k = 0;
            for (int i = 0; i < table.length; i++) {
                for (Node n = table[i]; n != null; n = n.next) {
                    out[k++] = n.entry;
                }
            }
            return out;
        }
    }

    private final Clock clock;
    private final Object monitor = new Object();
    private final RateMap rates = new RateMap();   // guarded by monitor
    private long revision = 0;                     // guarded by monitor

    public TemporalForexCache(Clock clock) {
        if (clock == null) throw new IllegalArgumentException("clock must not be null");
        this.clock = clock;
    }

    private static void checkName(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("invalid currency name");
        }
    }

    private static void checkRate(double rate) {
        if (!(rate > 0.0) || Double.isNaN(rate) || Double.isInfinite(rate)) {
            throw new IllegalArgumentException("invalid rate: " + rate);
        }
    }

    private static void checkTtl(long ttl) {
        if (ttl <= 0) throw new IllegalArgumentException("ttl must be positive");
    }

    public void updateRate(String currency, double rate, long ttl) {
        checkName(currency);
        checkRate(rate);
        checkTtl(ttl);
        synchronized (monitor) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new IllegalArgumentException("expiration overflow");
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            rates.put(new RateEntry(currency, rate, now + ttl));
            revision++;
        }
    }

    public void updateRatesBatch(String[] currencies, double[] newRates, long ttl) {
        if (currencies == null || newRates == null) {
            throw new IllegalArgumentException("arrays must not be null");
        }
        // Copy inputs first so later caller mutation cannot affect validation/commit.
        String[] names = new String[currencies.length];
        for (int i = 0; i < names.length; i++) names[i] = currencies[i];
        double[] vals = new double[newRates.length];
        for (int i = 0; i < vals.length; i++) vals[i] = newRates[i];

        if (names.length == 0 || names.length != vals.length) {
            throw new IllegalArgumentException("arrays empty or mismatched");
        }
        checkTtl(ttl);
        RateMap seen = new RateMap();
        for (int i = 0; i < names.length; i++) {
            checkName(names[i]);
            checkRate(vals[i]);
            if (seen.get(names[i]) != null) {
                throw new IllegalArgumentException("duplicate currency: " + names[i]);
            }
            seen.put(new RateEntry(names[i], vals[i], 0L));
        }
        synchronized (monitor) {
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new IllegalArgumentException("expiration overflow");
            }
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            long exp = now + ttl;
            for (int i = 0; i < names.length; i++) {
                rates.put(new RateEntry(names[i], vals[i], exp));
            }
            revision++;
        }
    }

    public Conversion convert(String from, String to, double amount) {
        checkName(from);
        checkName(to);
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("invalid amount: " + amount);
        }
        RateEntry f;
        RateEntry t;
        long rev;
        long now;
        synchronized (monitor) {
            now = clock.now();
            rev = revision;
            f = rates.get(from);
            t = (f == null) ? null : rates.get(to);
        }
        if (f == null || f.expiration <= now) {
            throw new IllegalStateException("missing or expired rate: " + from);
        }
        if (t == null || t.expiration <= now) {
            throw new IllegalStateException("missing or expired rate: " + to);
        }
        double value = amount / f.rate * t.rate;
        return new Conversion(value, rev, now);
    }

    public int prune() {
        synchronized (monitor) {
            long now = clock.now();
            int expired = rates.countExpired(now);
            if (expired == 0) return 0;
            if (revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            int removed = rates.removeExpired(now);
            revision++;
            return removed;
        }
    }

    public Snapshot snapshot() {
        synchronized (monitor) {
            long now = clock.now();
            return new Snapshot(revision, now, rates.toArray());
        }
    }
}
