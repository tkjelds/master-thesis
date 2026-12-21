import java.lang.*;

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

        @Override
        public String toString() {
            return currency + "=" + rate + "@" + expiration;
        }
    }

    public static final class Snapshot {
        private final RateEntry[] entries;
        private final long revision;
        private final long observationTime;

        Snapshot(RateEntry[] entries, long revision, long observationTime) {
            this.entries = entries;
            this.revision = revision;
            this.observationTime = observationTime;
        }

        public RateEntry[] entries() { return entries.clone(); }
        public int size() { return entries.length; }
        public long revision() { return revision; }
        public long observationTime() { return observationTime; }
    }

    // Immutable published state.
    private static final class State {
        final RateEntry[][] shards;
        final long revision;

        State(RateEntry[][] shards, long revision) {
            this.shards = shards;
            this.revision = revision;
        }
    }

    private static final class Observed {
        final State state;
        final long time;

        Observed(State state, long time) {
            this.state = state;
            this.time = time;
        }
    }

    private static final int SHARDS = 256;
    private static final RateEntry[] EMPTY = new RateEntry[0];

    private final Clock clock;
    private final Object writeLock = new Object();
    private volatile State root;

    public TemporalForexCache(Clock clock) {
        if (clock == null) throw new IllegalArgumentException("clock");
        this.clock = clock;
        RateEntry[][] init = new RateEntry[SHARDS][];
        for (int i = 0; i < SHARDS; i++) init[i] = EMPTY;
        this.root = new State(init, 0L);
    }

    private static int shardOf(String s) {
        int h = s.hashCode();
        h ^= (h >>> 16);
        return (h & 0x7fffffff) % SHARDS;
    }

    private static void checkName(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("invalid currency name");
        }
    }

    private static void checkRate(double r) {
        if (!(r > 0.0) || Double.isNaN(r) || Double.isInfinite(r)) {
            throw new IllegalArgumentException("invalid rate");
        }
    }

    private static RateEntry find(RateEntry[][] shards, String name) {
        RateEntry[] arr = shards[shardOf(name)];
        for (int i = 0; i < arr.length; i++) {
            if (arr[i].currency.equals(name)) return arr[i];
        }
        return null;
    }

    // Captures a state and an observation time at which that state was current.
    private Observed observe() {
        for (int i = 0; i < 3; i++) {
            State s = root;
            long t = clock.now();
            if (root == s) return new Observed(s, t);
        }
        synchronized (writeLock) {
            return new Observed(root, clock.now());
        }
    }

    public void updateRate(String currency, double rate, long ttl) {
        checkName(currency);
        checkRate(rate);
        if (ttl <= 0) throw new IllegalArgumentException("ttl must be positive");
        commit(new String[] { currency }, new double[] { rate }, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("null arrays");
        }
        String[] names = currencies.clone();
        double[] rs = rates.clone();
        if (names.length == 0 || names.length != rs.length) {
            throw new IllegalArgumentException("empty or mismatched arrays");
        }
        if (ttl <= 0) throw new IllegalArgumentException("ttl must be positive");
        int n = names.length;
        for (int i = 0; i < n; i++) {
            checkName(names[i]);
            checkRate(rs[i]);
        }
        // duplicate detection with local open-addressing table
        int cap = 4;
        while (cap < n * 2) cap <<= 1;
        int[] table = new int[cap];
        for (int i = 0; i < cap; i++) table[i] = -1;
        for (int i = 0; i < n; i++) {
            int h = names[i].hashCode();
            h ^= (h >>> 16);
            int pos = h & (cap - 1);
            while (table[pos] != -1) {
                if (names[table[pos]].equals(names[i])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
                pos = (pos + 1) & (cap - 1);
            }
            table[pos] = i;
        }
        commit(names, rs, ttl);
    }

    private void commit(String[] names, double[] rs, long ttl) {
        synchronized (writeLock) {
            State s = root;
            long now = clock.now();
            if (now > Long.MAX_VALUE - ttl) {
                throw new ArithmeticException("expiration overflow");
            }
            if (s.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }
            long exp = now + ttl;
            RateEntry[][] ns = s.shards.clone();
            boolean[] copied = new boolean[SHARDS];
            for (int k = 0; k < names.length; k++) {
                String name = names[k];
                int idx = shardOf(name);
                RateEntry e = new RateEntry(name, rs[k], exp);
                RateEntry[] arr = ns[idx];
                int found = -1;
                for (int i = 0; i < arr.length; i++) {
                    if (arr[i].currency.equals(name)) { found = i; break; }
                }
                if (found >= 0) {
                    if (!copied[idx]) {
                        arr = arr.clone();
                        ns[idx] = arr;
                        copied[idx] = true;
                    }
                    arr[found] = e;
                } else {
                    RateEntry[] grown = new RateEntry[arr.length + 1];
                    System.arraycopy(arr, 0, grown, 0, arr.length);
                    grown[arr.length] = e;
                    ns[idx] = grown;
                    copied[idx] = true;
                }
            }
            root = new State(ns, s.revision + 1);
        }
    }

    public Conversion convert(String from, String to, double amount) {
        checkName(from);
        checkName(to);
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("invalid amount");
        }
        Observed o = observe();
        RateEntry f = find(o.state.shards, from);
        RateEntry t = find(o.state.shards, to);
        if (f == null || f.expiration <= o.time) {
            throw new IllegalStateException("missing or expired rate: " + from);
        }
        if (t == null || t.expiration <= o.time) {
            throw new IllegalStateException("missing or expired rate: " + to);
        }
        double value = amount / f.rate * t.rate;
        return new Conversion(value, o.state.revision, o.time);
    }

    public int prune() {
        synchronized (writeLock) {
            State s = root;
            long now = clock.now();
            int removed = 0;
            for (int i = 0; i < SHARDS; i++) {
                RateEntry[] arr = s.shards[i];
                for (int j = 0; j < arr.length; j++) {
                    if (arr[j].expiration <= now) removed++;
                }
            }
            if (removed == 0) return 0;
            if (s.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }
            RateEntry[][] ns = s.shards.clone();
            for (int i = 0; i < SHARDS; i++) {
                RateEntry[] arr = s.shards[i];
                int keep = 0;
                for (int j = 0; j < arr.length; j++) {
                    if (arr[j].expiration > now) keep++;
                }
                if (keep == arr.length) continue;
                if (keep == 0) {
                    ns[i] = EMPTY;
                } else {
                    RateEntry[] na = new RateEntry[keep];
                    int p = 0;
                    for (int j = 0; j < arr.length; j++) {
                        if (arr[j].expiration > now) na[p++] = arr[j];
                    }
                    ns[i] = na;
                }
            }
            root = new State(ns, s.revision + 1);
            return removed;
        }
    }

    public Snapshot snapshot() {
        Observed o = observe();
        RateEntry[][] shards = o.state.shards;
        int total = 0;
        for (int i = 0; i < SHARDS; i++) total += shards[i].length;
        RateEntry[] out = new RateEntry[total];
        int p = 0;
        for (int i = 0; i < SHARDS; i++) {
            RateEntry[] arr = shards[i];
            System.arraycopy(arr, 0, out, p, arr.length);
            p += arr.length;
        }
        return new Snapshot(out, o.state.revision, o.time);
    }
}
