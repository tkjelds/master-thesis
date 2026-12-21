@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}


    /** Injected time source. Implementations must be thread-safe, nonnegative, monotonic, and nonblocking. */
    public interface Clock {
        long now();
    }

    /** Detached result of a conversion. */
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

        @Override
        public String toString() {
            return "Conversion[value=" + value + ", revision=" + revision
                    + ", observationTime=" + observationTime + "]";
        }
    }

    /** Detached, coherent copy of the cache contents. */
    public static final class Snapshot {
        private final long revision;
        private final long observationTime;
        private final String[] currencies;
        private final double[] rates;
        private final long[] expirations;

        Snapshot(long revision, long observationTime, String[] currencies, double[] rates, long[] expirations) {
            this.revision = revision;
            this.observationTime = observationTime;
            this.currencies = currencies;
            this.rates = rates;
            this.expirations = expirations;
        }

        public long getRevision() {
            return revision;
        }

        public long getObservationTime() {
            return observationTime;
        }

        public int size() {
            return currencies.length;
        }

        public String[] getCurrencies() {
            return currencies.clone();
        }

        public double[] getRates() {
            return rates.clone();
        }

        public long[] getExpirations() {
            return expirations.clone();
        }
    }

    /**
     * Immutable state. Each published State is fully built before being made visible
     * through the volatile reference, so readers never see partially initialized entries.
     * Arrays are sorted by currency name and have exact length equal to the entry count.
     */
    private static final class State {
        final long revision;
        final String[] names;
        final double[] rates;
        final long[] expirations;

        State(long revision, String[] names, double[] rates, long[] expirations) {
            this.revision = revision;
            this.names = names;
            this.rates = rates;
            this.expirations = expirations;
        }
    }

    private final Clock clock;
    private final Object writeLock = new Object();
    // Readers take the current state with a single volatile read; writers replace it
    // (copy-on-write) while holding writeLock. Readers never block.
    private volatile State current;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        this.current = new State(0L, new String[0], new double[0], new long[0]);
    }

    public void updateRate(String currency, double rate, long ttl) {
        validateName(currency);
        validateRate(rate);
        validateTtl(ttl);
        commit(new String[] {currency}, new double[] {rate}, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("arrays must not be null");
        }
        if (currencies.length == 0) {
            throw new IllegalArgumentException("batch must not be empty");
        }
        if (currencies.length != rates.length) {
            throw new IllegalArgumentException("array lengths must match");
        }
        validateTtl(ttl);

        // Defensive copies, then full validation before any mutation.
        String[] names = currencies.clone();
        double[] values = rates.clone();
        for (int i = 0; i < names.length; i++) {
            validateName(names[i]);
            validateRate(values[i]);
        }
        for (int i = 0; i < names.length; i++) {
            for (int j = i + 1; j < names.length; j++) {
                if (names[i].equals(names[j])) {
                    throw new IllegalArgumentException("duplicate currency in batch: " + names[i]);
                }
            }
        }
        commit(names, values, ttl);
    }

    public Conversion convert(String from, String to, double amount) {
        validateName(from);
        validateName(to);
        if (!(amount >= 0.0) || Double.isInfinite(amount)) {
            throw new IllegalArgumentException("amount must be finite and nonnegative");
        }

        // Single volatile read captures rates, expirations, and revision together.
        State s = current;
        long now = clock.now();

        int fi = search(s.names, s.names.length, from);
        if (fi < 0 || s.expirations[fi] <= now) {
            throw new IllegalStateException("no valid rate for currency: " + from);
        }
        int ti = search(s.names, s.names.length, to);
        if (ti < 0 || s.expirations[ti] <= now) {
            throw new IllegalStateException("no valid rate for currency: " + to);
        }

        double fromRate = s.rates[fi];
        double toRate = s.rates[ti];
        // Computed outside any monitor; operates only on immutable captured values.
        double value = amount / fromRate * toRate;
        return new Conversion(value, s.revision, now);
    }

    /**
     * Removes expired rates at one captured observation time.
     * Returns the number removed; revision advances once only if removal occurs.
     */
    public int prune() {
        synchronized (writeLock) {
            State s = current;
            long now = clock.now();

            int removed = 0;
            for (int i = 0; i < s.expirations.length; i++) {
                if (s.expirations[i] <= now) {
                    removed++;
                }
            }
            if (removed == 0) {
                return 0;
            }
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            int kept = s.names.length - removed;
            String[] n = new String[kept];
            double[] r = new double[kept];
            long[] e = new long[kept];
            int j = 0;
            for (int i = 0; i < s.names.length; i++) {
                if (s.expirations[i] > now) {
                    n[j] = s.names[i];
                    r[j] = s.rates[i];
                    e[j] = s.expirations[i];
                    j++;
                }
            }
            current = new State(s.revision + 1L, n, r, e);
            return removed;
        }
    }

    /** Returns copied entries with one coherent revision and observation time, without pruning. */
    public Snapshot snapshot() {
        State s = current;
        long now = clock.now();
        return new Snapshot(s.revision, now, s.names.clone(), s.rates.clone(), s.expirations.clone());
    }

    /**
     * Commits a validated batch atomically at one observation time and advances
     * the revision exactly once. Inputs must already be validated and copied.
     */
    private void commit(String[] names, double[] rates, long ttl) {
        synchronized (writeLock) {
            State s = current;
            if (s.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            long now = clock.now();
            if (ttl > Long.MAX_VALUE - now) {
                throw new IllegalArgumentException("expiration overflow");
            }
            long exp = now + ttl;

            int existing = s.names.length;
            int cap = existing + names.length;
            String[] n = new String[cap];
            double[] r = new double[cap];
            long[] e = new long[cap];
            System.arraycopy(s.names, 0, n, 0, existing);
            System.arraycopy(s.rates, 0, r, 0, existing);
            System.arraycopy(s.expirations, 0, e, 0, existing);

            int count = existing;
            for (int i = 0; i < names.length; i++) {
                int idx = search(n, count, names[i]);
                if (idx >= 0) {
                    r[idx] = rates[i];
                    e[idx] = exp;
                } else {
                    int ins = -idx - 1;
                    int shift = count - ins;
                    if (shift > 0) {
                        System.arraycopy(n, ins, n, ins + 1, shift);
                        System.arraycopy(r, ins, r, ins + 1, shift);
                        System.arraycopy(e, ins, e, ins + 1, shift);
                    }
                    n[ins] = names[i];
                    r[ins] = rates[i];
                    e[ins] = exp;
                    count++;
                }
            }

            String[] fn = new String[count];
            double[] fr = new double[count];
            long[] fe = new long[count];
            System.arraycopy(n, 0, fn, 0, count);
            System.arraycopy(r, 0, fr, 0, count);
            System.arraycopy(e, 0, fe, 0, count);

            current = new State(s.revision + 1L, fn, fr, fe);
        }
    }

    private static int search(String[] names, int count, String key) {
        int lo = 0;
        int hi = count - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = names[mid].compareTo(key);
            if (c < 0) {
                lo = mid + 1;
            } else if (c > 0) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -(lo + 1);
    }

    private static void validateName(String name) {
        if (name == null || name.length() == 0) {
            throw new IllegalArgumentException("currency name must be nonnull and nonempty");
        }
    }

    private static void validateRate(double rate) {
        if (Double.isNaN(rate) || Double.isInfinite(rate) || !(rate > 0.0)) {
            throw new IllegalArgumentException("rate must be positive and finite");
        }
    }

    private static void validateTtl(long ttl) {
        if (ttl <= 0L) {
            throw new IllegalArgumentException("ttl must be positive");
        }
    }
}
