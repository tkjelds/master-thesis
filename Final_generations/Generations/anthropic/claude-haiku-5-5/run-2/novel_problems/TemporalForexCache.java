@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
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

        public double getValue() {
            return value;
        }

        public long getRevision() {
            return revision;
        }

        public long getObservationTime() {
            return observationTime;
        }
    }

    public static final class Entry {
        private final String currency;
        private final double rate;
        private final long expiration;

        Entry(String currency, double rate, long expiration) {
            this.currency = currency;
            this.rate = rate;
            this.expiration = expiration;
        }

        public String getCurrency() {
            return currency;
        }

        public double getRate() {
            return rate;
        }

        public long getExpiration() {
            return expiration;
        }
    }

    public static final class Snapshot {
        private final long revision;
        private final long observationTime;
        private final Entry[] entries;

        Snapshot(long revision, long observationTime, Entry[] entries) {
            this.revision = revision;
            this.observationTime = observationTime;
            this.entries = entries;
        }

        public long getRevision() {
            return revision;
        }

        public long getObservationTime() {
            return observationTime;
        }

        public int size() {
            return entries.length;
        }

        public Entry[] getEntries() {
            return entries.clone();
        }
    }

    /**
     * Immutable published state. Arrays are sorted by currency name and are never
     * mutated after publication, so lock-free readers always see a coherent view.
     */
    private static final class State {
        final String[] names;
        final double[] rates;
        final long[] expirations;
        final long revision;

        State(String[] names, double[] rates, long[] expirations, long revision) {
            this.names = names;
            this.rates = rates;
            this.expirations = expirations;
            this.revision = revision;
        }

        int indexOf(String key) {
            int lo = 0;
            int hi = names.length - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                int cmp = names[mid].compareTo(key);
                if (cmp < 0) {
                    lo = mid + 1;
                } else if (cmp > 0) {
                    hi = mid - 1;
                } else {
                    return mid;
                }
            }
            return -1;
        }
    }

    private final Clock clock;
    // Serializes writers only (updates and prune). Readers never take this monitor.
    private final Object writeLock = new Object();
    private volatile State state;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        this.state = new State(new String[0], new double[0], new long[0], 0L);
    }

    /*
     * Blocking policy: the cache is unbounded, so no operation waits for capacity.
     * Writers contend only on the short writeLock critical section (no waiting on
     * conditions). convert/snapshot are lock-free reads of an immutable state and
     * never block. convert on a missing or expired currency fails immediately with
     * IllegalStateException.
     */

    public void updateRate(String currency, double rate, long ttl) {
        validateName(currency);
        validateRate(rate);
        validateTtl(ttl);
        commit(new String[] { currency }, new double[] { rate }, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("arrays must not be null");
        }
        if (currencies.length == 0) {
            throw new IllegalArgumentException("batch must not be empty");
        }
        if (currencies.length != rates.length) {
            throw new IllegalArgumentException("array lengths differ");
        }
        validateTtl(ttl);

        // Copy first so later caller mutations cannot affect validation or commit.
        String[] names = currencies.clone();
        double[] values = rates.clone();
        for (int i = 0; i < names.length; i++) {
            validateName(names[i]);
            validateRate(values[i]);
        }
        sortPairs(names, values);
        for (int i = 1; i < names.length; i++) {
            if (names[i].equals(names[i - 1])) {
                throw new IllegalArgumentException("duplicate currency in batch: " + names[i]);
            }
        }
        commit(names, values, ttl);
    }

    public Conversion convert(String from, String to, double amount) {
        validateName(from);
        validateName(to);
        validateAmount(amount);

        State s = state;
        long observationTime = clock.now();

        int fi = s.indexOf(from);
        if (fi < 0 || s.expirations[fi] <= observationTime) {
            throw new IllegalStateException("no valid rate for currency: " + from);
        }
        int ti = s.indexOf(to);
        if (ti < 0 || s.expirations[ti] <= observationTime) {
            throw new IllegalStateException("no valid rate for currency: " + to);
        }
        double fromRate = s.rates[fi];
        double toRate = s.rates[ti];
        double value = amount / fromRate * toRate;
        return new Conversion(value, s.revision, observationTime);
    }

    public int prune() {
        synchronized (writeLock) {
            State cur = state;
            long now = clock.now();
            int n = cur.names.length;
            int expired = 0;
            for (int i = 0; i < n; i++) {
                if (cur.expirations[i] <= now) {
                    expired++;
                }
            }
            if (expired == 0) {
                return 0;
            }
            long revision = nextRevision(cur);
            int keep = n - expired;
            String[] nn = new String[keep];
            double[] nr = new double[keep];
            long[] ne = new long[keep];
            int k = 0;
            for (int i = 0; i < n; i++) {
                if (cur.expirations[i] > now) {
                    nn[k] = cur.names[i];
                    nr[k] = cur.rates[i];
                    ne[k] = cur.expirations[i];
                    k++;
                }
            }
            state = new State(nn, nr, ne, revision);
            return expired;
        }
    }

    public Snapshot snapshot() {
        State s = state;
        long observationTime = clock.now();
        int n = s.names.length;
        Entry[] entries = new Entry[n];
        for (int i = 0; i < n; i++) {
            entries[i] = new Entry(s.names[i], s.rates[i], s.expirations[i]);
        }
        return new Snapshot(s.revision, observationTime, entries);
    }

    // ---- internal helpers ----

    private void commit(String[] names, double[] rates, long ttl) {
        synchronized (writeLock) {
            State cur = state;
            long now = clock.now();
            long expiration = expirationFor(now, ttl);
            long revision = nextRevision(cur);
            state = merge(cur, names, rates, expiration, revision);
        }
    }

    private static long expirationFor(long now, long ttl) {
        if (ttl > Long.MAX_VALUE - now) {
            throw new IllegalArgumentException("expiration overflow");
        }
        return now + ttl;
    }

    private static long nextRevision(State cur) {
        if (cur.revision == Long.MAX_VALUE) {
            throw new IllegalStateException("revision overflow");
        }
        return cur.revision + 1L;
    }

    /** Merges sorted batch entries into the current state; all batch entries share one expiration. */
    private static State merge(State cur, String[] bn, double[] br, long expiration, long revision) {
        int n = cur.names.length;
        int m = bn.length;
        String[] nn = new String[n + m];
        double[] nr = new double[n + m];
        long[] ne = new long[n + m];
        int i = 0;
        int j = 0;
        int k = 0;
        while (i < n || j < m) {
            int take;
            if (j >= m) {
                take = -1;
            } else if (i >= n) {
                take = 1;
            } else {
                int cmp = cur.names[i].compareTo(bn[j]);
                take = cmp < 0 ? -1 : (cmp > 0 ? 1 : 0);
            }
            if (take < 0) {
                nn[k] = cur.names[i];
                nr[k] = cur.rates[i];
                ne[k] = cur.expirations[i];
                i++;
            } else {
                nn[k] = bn[j];
                nr[k] = br[j];
                ne[k] = expiration;
                if (take == 0) {
                    i++;
                }
                j++;
            }
            k++;
        }
        if (k < nn.length) {
            String[] tn = new String[k];
            double[] tr = new double[k];
            long[] te = new long[k];
            System.arraycopy(nn, 0, tn, 0, k);
            System.arraycopy(nr, 0, tr, 0, k);
            System.arraycopy(ne, 0, te, 0, k);
            nn = tn;
            nr = tr;
            ne = te;
        }
        return new State(nn, nr, ne, revision);
    }

    private static void sortPairs(String[] names, double[] values) {
        int n = names.length;
        String[] tn = new String[n];
        double[] tv = new double[n];
        mergeSort(names, values, tn, tv, 0, n);
    }

    private static void mergeSort(String[] names, double[] values, String[] tn, double[] tv, int lo, int hi) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSort(names, values, tn, tv, lo, mid);
        mergeSort(names, values, tn, tv, mid, hi);
        int i = lo;
        int j = mid;
        int k = lo;
        while (i < mid && j < hi) {
            if (names[i].compareTo(names[j]) <= 0) {
                tn[k] = names[i];
                tv[k] = values[i];
                i++;
            } else {
                tn[k] = names[j];
                tv[k] = values[j];
                j++;
            }
            k++;
        }
        while (i < mid) {
            tn[k] = names[i];
            tv[k] = values[i];
            i++;
            k++;
        }
        while (j < hi) {
            tn[k] = names[j];
            tv[k] = values[j];
            j++;
            k++;
        }
        System.arraycopy(tn, lo, names, lo, hi - lo);
        System.arraycopy(tv, lo, values, lo, hi - lo);
    }

    private static void validateName(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency name must be non-null and non-empty");
        }
    }

    private static void validateRate(double rate) {
        if (Double.isNaN(rate) || Double.isInfinite(rate) || rate <= 0.0) {
            throw new IllegalArgumentException("rate must be positive and finite");
        }
    }

    private static void validateTtl(long ttl) {
        if (ttl <= 0L) {
            throw new IllegalArgumentException("ttl must be positive");
        }
    }

    private static void validateAmount(double amount) {
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("amount must be nonnegative and finite");
        }
    }
}
