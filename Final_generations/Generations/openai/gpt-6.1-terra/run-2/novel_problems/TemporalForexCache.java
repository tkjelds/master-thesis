@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public static final class Conversion {
        public final double value;
        public final long revision;
        public final long observationTime;

        private Conversion(double value, long revision, long observationTime) {
            this.value = value;
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }

    public static final class RateEntry {
        public final String currency;
        public final double rate;
        public final long expiration;

        private RateEntry(String currency, double rate, long expiration) {
            this.currency = currency;
            this.rate = rate;
            this.expiration = expiration;
        }
    }

    public static final class Snapshot {
        public final RateEntry[] entries;
        public final long revision;
        public final long observationTime;

        private Snapshot(RateEntry[] entries, long revision, long observationTime) {
            this.entries = entries;
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }

    /*
     * Entries are initialized before their containing State is published.
     * An expiration is assigned exactly once and never changed afterward.
     */
    private static final class StoredRate {
        final String currency;
        final double rate;
        long expiration;

        StoredRate(String currency, double rate, long expiration) {
            this.currency = currency;
            this.rate = rate;
            this.expiration = expiration;
        }
    }

    private static final class State {
        final StoredRate[] table;
        final int count;
        final long revision;

        State(StoredRate[] table, int count, long revision) {
            this.table = table;
            this.count = count;
            this.revision = revision;
        }
    }

    private static final class Observation {
        final State state;
        final long time;

        Observation(State state, long time) {
            this.state = state;
            this.time = time;
        }
    }

    private final Clock clock;
    private final Object commitMonitor = new Object();

    /*
     * PENDING is visible only during the short update commit. Readers that
     * encounter it wait for that commit rather than observing its contents.
     */
    private final State pending = new State(null, 0, 0);
    private volatile State state = new State(new StoredRate[16], 0, 0);

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    public void updateRate(String currency, double rate, long ttl) {
        updateRatesBatch(new String[] { currency }, new double[] { rate }, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null
                || currencies.length == 0
                || currencies.length != rates.length) {
            throw new IllegalArgumentException("invalid batch arrays");
        }
        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        int length = currencies.length;
        String[] namesCopy = new String[length];
        double[] ratesCopy = new double[length];
        for (int i = 0; i < length; i++) {
            namesCopy[i] = currencies[i];
            ratesCopy[i] = rates[i];
        }

        String[] seen = new String[capacityFor(length)];
        for (int i = 0; i < length; i++) {
            String name = namesCopy[i];
            double rate = ratesCopy[i];
            validateCurrency(name);
            if (!(rate > 0.0) || Double.isInfinite(rate) || Double.isNaN(rate)) {
                throw new IllegalArgumentException("rate must be positive and finite");
            }

            int index = name.hashCode() & (seen.length - 1);
            while (seen[index] != null) {
                if (seen[index].equals(name)) {
                    throw new IllegalArgumentException("duplicate currency");
                }
                index = (index + 1) & (seen.length - 1);
            }
            seen[index] = name;
        }

        for (;;) {
            State base = stableState();

            int added = 0;
            for (int i = 0; i < length; i++) {
                if (find(base.table, namesCopy[i]) == null) {
                    added++;
                }
            }

            long newCount = (long) base.count + added;
            int requiredCapacity = capacityFor(newCount);
            int capacity = base.table.length;
            if (capacity < requiredCapacity) {
                capacity = requiredCapacity;
            }

            StoredRate[] nextTable = new StoredRate[capacity];
            for (int i = 0; i < base.table.length; i++) {
                StoredRate entry = base.table[i];
                if (entry != null) {
                    put(nextTable, entry);
                }
            }

            StoredRate[] replacements = new StoredRate[length];
            for (int i = 0; i < length; i++) {
                StoredRate entry = new StoredRate(namesCopy[i], ratesCopy[i], 0);
                replacements[i] = entry;
                put(nextTable, entry);
            }

            boolean committed = false;
            synchronized (commitMonitor) {
                if (state == base) {
                    if (base.revision == Long.MAX_VALUE) {
                        throw new ArithmeticException("revision overflow");
                    }
                    State next = new State(nextTable, (int) newCount, base.revision + 1);

                    state = pending;
                    try {
                        long time = clock.now();
                        if (time > Long.MAX_VALUE - ttl) {
                            throw new ArithmeticException("expiration overflow");
                        }
                        long expiration = time + ttl;
                        for (int i = 0; i < replacements.length; i++) {
                            replacements[i].expiration = expiration;
                        }
                        state = next;
                        committed = true;
                    } finally {
                        if (!committed) {
                            state = base;
                        }
                    }
                }
            }
            if (committed) {
                return;
            }
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (amount < 0.0 || Double.isNaN(amount) || Double.isInfinite(amount)) {
            throw new IllegalArgumentException("amount must be nonnegative and finite");
        }

        Observation observation = observe();
        StoredRate fromRate = find(observation.state.table, from);
        StoredRate toRate = find(observation.state.table, to);
        if (fromRate == null || toRate == null
                || fromRate.expiration <= observation.time
                || toRate.expiration <= observation.time) {
            throw new IllegalStateException("missing or expired rate");
        }

        double value = amount / fromRate.rate * toRate.rate;
        return new Conversion(value, observation.state.revision, observation.time);
    }

    public int prune() {
        for (;;) {
            Observation observation = observe();
            State base = observation.state;
            int removed = 0;

            for (int i = 0; i < base.table.length; i++) {
                StoredRate entry = base.table[i];
                if (entry != null && entry.expiration <= observation.time) {
                    removed++;
                }
            }

            if (removed == 0) {
                if (state == base) {
                    return 0;
                }
                continue;
            }

            StoredRate[] nextTable = new StoredRate[base.table.length];
            for (int i = 0; i < base.table.length; i++) {
                StoredRate entry = base.table[i];
                if (entry != null && entry.expiration > observation.time) {
                    put(nextTable, entry);
                }
            }

            boolean committed = false;
            synchronized (commitMonitor) {
                if (state == base) {
                    if (base.revision == Long.MAX_VALUE) {
                        throw new ArithmeticException("revision overflow");
                    }
                    state = new State(nextTable, base.count - removed, base.revision + 1);
                    committed = true;
                }
            }
            if (committed) {
                return removed;
            }
        }
    }

    public Snapshot snapshot() {
        Observation observation = observe();
        State captured = observation.state;
        RateEntry[] entries = new RateEntry[captured.count];
        int position = 0;
        for (int i = 0; i < captured.table.length; i++) {
            StoredRate entry = captured.table[i];
            if (entry != null) {
                entries[position++] =
                        new RateEntry(entry.currency, entry.rate, entry.expiration);
            }
        }
        return new Snapshot(entries, captured.revision, observation.time);
    }

    private State stableState() {
        for (;;) {
            State current = state;
            if (current != pending) {
                return current;
            }
            synchronized (commitMonitor) {
                // Wait for the in-progress commit to leave the monitor.
            }
        }
    }

    private Observation observe() {
        for (;;) {
            State current = stableState();
            long time = clock.now();
            if (state == current) {
                return new Observation(current, time);
            }
        }
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static int capacityFor(long count) {
        long needed = count * 2L;
        if (needed > (1L << 30)) {
            throw new IllegalArgumentException("too many currencies");
        }
        int capacity = 16;
        while (capacity < needed) {
            capacity <<= 1;
        }
        return capacity;
    }

    private static StoredRate find(StoredRate[] table, String currency) {
        int index = currency.hashCode() & (table.length - 1);
        for (;;) {
            StoredRate entry = table[index];
            if (entry == null) {
                return null;
            }
            if (entry.currency.equals(currency)) {
                return entry;
            }
            index = (index + 1) & (table.length - 1);
        }
    }

    private static void put(StoredRate[] table, StoredRate entry) {
        int index = entry.currency.hashCode() & (table.length - 1);
        while (table[index] != null
                && !table[index].currency.equals(entry.currency)) {
            index = (index + 1) & (table.length - 1);
        }
        table[index] = entry;
    }
}
