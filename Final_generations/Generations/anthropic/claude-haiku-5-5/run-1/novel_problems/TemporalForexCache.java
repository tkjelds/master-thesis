@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}


    public interface Clock {
        long now();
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

        public Entry[] getEntries() {
            return entries.clone();
        }
    }

    /** Immutable published state: revision plus entries sorted by currency name, unique names. */
    private static final class State {
        final long revision;
        final Entry[] entries;

        State(long revision, Entry[] entries) {
            this.revision = revision;
            this.entries = entries;
        }
    }

    private final Clock clock;
    // Serializes writers only (updates and prune). Readers use the volatile published state.
    private final Object writeLock = new Object();
    private volatile State state;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        this.state = new State(0L, new Entry[0]);
    }

    /**
     * Updates one rate. Throws IllegalArgumentException for invalid input and
     * IllegalStateException if the revision cannot advance.
     */
    public void updateRate(String currency, double rate, long ttl) {
        checkCurrency(currency);
        checkRate(rate);
        checkTtl(ttl);
        Entry[] batch = new Entry[] { new Entry(currency, rate, 0L) };
        commit(batch, ttl);
    }

    /**
     * Atomically updates a batch of rates at one observation time, advancing the revision once.
     * Inputs are copied and fully validated before any mutation.
     */
    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("arrays must not be null");
        }
        if (currencies.length == 0 || currencies.length != rates.length) {
            throw new IllegalArgumentException("arrays must be nonempty and of equal length");
        }
        String[] names = currencies.clone();
        double[] values = rates.clone();
        checkTtl(ttl);
        int n = names.length;
        Entry[] pending = new Entry[n];
        for (int i = 0; i < n; i++) {
            checkCurrency(names[i]);
            checkRate(values[i]);
            pending[i] = new Entry(names[i], values[i], 0L);
        }
        mergeSort(pending, new Entry[n], 0, n);
        for (int i = 1; i < n; i++) {
            if (pending[i - 1].currency.equals(pending[i].currency)) {
                throw new IllegalArgumentException("duplicate currency in batch: " + pending[i].currency);
            }
        }
        commit(pending, ttl);
    }

    /**
     * Converts amount from one currency to another using a valid (unexpired) rate for both.
     * Throws IllegalStateException if either rate is missing or expired.
     */
    public Conversion convert(String from, String to, double amount) {
        checkCurrency(from);
        checkCurrency(to);
        checkAmount(amount);
        long t = clock.now();
        State s = state;  // single volatile read: rates, expirations and revision are coherent
        int fi = find(s.entries, from);
        int ti = find(s.entries, to);
        if (fi < 0 || ti < 0) {
            throw new IllegalStateException("missing rate");
        }
        Entry fe = s.entries[fi];
        Entry te = s.entries[ti];
        if (!(fe.expiration > t) || !(te.expiration > t)) {
            throw new IllegalStateException("expired rate");
        }
        double value = amount / fe.rate * te.rate;
        return new Conversion(value, s.revision, t);
    }

    /**
     * Removes expired rates at one captured time. Advances revision only if something was removed.
     * Returns the number of removed rates.
     */
    public int prune() {
        synchronized (writeLock) {
            long t = clock.now();
            State s = state;
            int removed = 0;
            for (Entry e : s.entries) {
                if (e.expiration <= t) {
                    removed++;
                }
            }
            if (removed == 0) {
                return 0;
            }
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            Entry[] kept = new Entry[s.entries.length - removed];
            int k = 0;
            for (Entry e : s.entries) {
                if (e.expiration > t) {
                    kept[k++] = e;
                }
            }
            state = new State(s.revision + 1, kept);
            return removed;
        }
    }

    /**
     * Returns copies of all stored entries together with one coherent revision and observation time.
     * Does not prune.
     */
    public Snapshot snapshot() {
        long t = clock.now();
        State s = state;
        Entry[] copy = new Entry[s.entries.length];
        for (int i = 0; i < copy.length; i++) {
            Entry e = s.entries[i];
            copy[i] = new Entry(e.currency, e.rate, e.expiration);
        }
        return new Snapshot(s.revision, t, copy);
    }

    // ---- internal helpers ----

    /** Commits a validated, sorted, unique batch. Expirations are computed at one observation time. */
    private void commit(Entry[] batch, long ttl) {
        synchronized (writeLock) {
            long t = clock.now();
            if (ttl > Long.MAX_VALUE - t) {
                throw new IllegalArgumentException("expiration overflow");
            }
            State s = state;
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            long exp = t + ttl;
            Entry[] incoming = new Entry[batch.length];
            for (int i = 0; i < batch.length; i++) {
                incoming[i] = new Entry(batch[i].currency, batch[i].rate, exp);
            }
            state = new State(s.revision + 1, merge(s.entries, incoming));
        }
    }

    /** Merges two sorted unique arrays; incoming entries replace old entries with equal names. */
    private static Entry[] merge(Entry[] old, Entry[] incoming) {
        Entry[] out = new Entry[old.length + incoming.length];
        int i = 0, j = 0, k = 0;
        while (i < old.length || j < incoming.length) {
            if (j >= incoming.length) {
                out[k++] = old[i++];
            } else if (i >= old.length) {
                out[k++] = incoming[j++];
            } else {
                int c = old[i].currency.compareTo(incoming[j].currency);
                if (c < 0) {
                    out[k++] = old[i++];
                } else if (c > 0) {
                    out[k++] = incoming[j++];
                } else {
                    out[k++] = incoming[j++];
                    i++;
                }
            }
        }
        if (k == out.length) {
            return out;
        }
        Entry[] trimmed = new Entry[k];
        System.arraycopy(out, 0, trimmed, 0, k);
        return trimmed;
    }

    /** Binary search by currency name; returns index or -1. */
    private static int find(Entry[] entries, String name) {
        int lo = 0, hi = entries.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = entries[mid].currency.compareTo(name);
            if (c < 0) {
                lo = mid + 1;
            } else if (c > 0) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -1;
    }

    private static void mergeSort(Entry[] a, Entry[] tmp, int lo, int hi) {
        if (hi - lo < 2) {
            return;
        }
        int mid = (lo + hi) >>> 1;
        mergeSort(a, tmp, lo, mid);
        mergeSort(a, tmp, mid, hi);
        int i = lo, j = mid, k = lo;
        while (i < mid && j < hi) {
            if (a[i].currency.compareTo(a[j].currency) <= 0) {
                tmp[k++] = a[i++];
            } else {
                tmp[k++] = a[j++];
            }
        }
        while (i < mid) {
            tmp[k++] = a[i++];
        }
        while (j < hi) {
            tmp[k++] = a[j++];
        }
        System.arraycopy(tmp, lo, a, lo, hi - lo);
    }

    private static void checkCurrency(String c) {
        if (c == null) {
            throw new IllegalArgumentException("currency must not be null");
        }
        if (c.isEmpty()) {
            throw new IllegalArgumentException("currency must not be empty");
        }
    }

    private static void checkRate(double r) {
        if (Double.isNaN(r) || Double.isInfinite(r) || r <= 0.0) {
            throw new IllegalArgumentException("rate must be positive and finite");
        }
    }

    private static void checkAmount(double a) {
        if (Double.isNaN(a) || Double.isInfinite(a) || a < 0.0) {
            throw new IllegalArgumentException("amount must be nonnegative and finite");
        }
    }

    private static void checkTtl(long ttl) {
        if (ttl <= 0L) {
            throw new IllegalArgumentException("ttl must be positive");
        }
    }
}
