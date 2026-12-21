@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {
    }

    public record Entry(String currency, double rate, long expiration) {
    }

    public static final class Snapshot {
        private final Entry[] entries;
        private final long revision;
        private final long observationTime;

        private Snapshot(Entry[] entries, long revision, long observationTime) {
            this.entries = entries.clone();
            this.revision = revision;
            this.observationTime = observationTime;
        }

        public Entry[] entries() {
            return entries.clone();
        }

        public long revision() {
            return revision;
        }

        public long observationTime() {
            return observationTime;
        }
    }

    private static final class State {
        final String[] currencies;
        final double[] rates;
        final long[] expirations;
        final long revision;

        State(String[] currencies, double[] rates, long[] expirations, long revision) {
            this.currencies = currencies;
            this.rates = rates;
            this.expirations = expirations;
            this.revision = revision;
        }
    }

    private static final class Capture {
        final State state;
        final long observationTime;

        Capture(State state, long observationTime) {
            this.state = state;
            this.observationTime = observationTime;
        }
    }

    private final Clock clock;
    private final Object writerLock = new Object();
    private volatile State state = new State(new String[0], new double[0], new long[0], 0L);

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
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("batch arrays must not be null");
        }
        if (currencies.length == 0 || currencies.length != rates.length) {
            throw new IllegalArgumentException("batch arrays must be nonempty and have equal lengths");
        }

        String[] copiedCurrencies = new String[currencies.length];
        double[] copiedRates = new double[rates.length];
        for (int i = 0; i < currencies.length; i++) {
            copiedCurrencies[i] = currencies[i];
            copiedRates[i] = rates[i];
        }

        if (ttl <= 0L) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        for (int i = 0; i < copiedCurrencies.length; i++) {
            validateCurrency(copiedCurrencies[i]);
            validateRate(copiedRates[i]);
            for (int j = 0; j < i; j++) {
                if (copiedCurrencies[i].equals(copiedCurrencies[j])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
            }
        }

        synchronized (writerLock) {
            State old = state;
            long now = readClock();
            if (ttl > Long.MAX_VALUE - now) {
                throw new IllegalArgumentException("expiration time overflows");
            }
            if (old.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("cache revision exhausted");
            }
            long expiration = now + ttl;

            int missing = 0;
            for (int i = 0; i < copiedCurrencies.length; i++) {
                if (indexOf(old, copiedCurrencies[i]) < 0) {
                    missing++;
                }
            }
            if (missing > Integer.MAX_VALUE - old.currencies.length) {
                throw new IllegalStateException("cache is too large");
            }

            int newLength = old.currencies.length + missing;
            String[] newCurrencies = new String[newLength];
            double[] newRates = new double[newLength];
            long[] newExpirations = new long[newLength];

            System.arraycopy(old.currencies, 0, newCurrencies, 0, old.currencies.length);
            System.arraycopy(old.rates, 0, newRates, 0, old.rates.length);
            System.arraycopy(old.expirations, 0, newExpirations, 0, old.expirations.length);

            int appendAt = old.currencies.length;
            for (int i = 0; i < copiedCurrencies.length; i++) {
                int position = indexOf(newCurrencies, appendAt, copiedCurrencies[i]);
                if (position < 0) {
                    position = appendAt++;
                    newCurrencies[position] = copiedCurrencies[i];
                }
                newRates[position] = copiedRates[i];
                newExpirations[position] = expiration;
            }

            state = new State(newCurrencies, newRates, newExpirations, old.revision + 1L);
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (!(amount >= 0.0) || !(amount <= Double.MAX_VALUE)) {
            throw new IllegalArgumentException("amount must be finite and nonnegative");
        }

        Capture capture = capture();
        State capturedState = capture.state;
        int fromIndex = indexOf(capturedState, from);
        int toIndex = indexOf(capturedState, to);

        if (fromIndex < 0 || toIndex < 0
                || capturedState.expirations[fromIndex] <= capture.observationTime
                || capturedState.expirations[toIndex] <= capture.observationTime) {
            throw new IllegalStateException("missing or expired currency rate");
        }

        double fromRate = capturedState.rates[fromIndex];
        double toRate = capturedState.rates[toIndex];
        double value = amount / fromRate * toRate;
        return new Conversion(value, capturedState.revision, capture.observationTime);
    }

    public int prune() {
        synchronized (writerLock) {
            State old = state;
            long now = readClock();

            int removed = 0;
            for (int i = 0; i < old.currencies.length; i++) {
                if (old.expirations[i] <= now) {
                    removed++;
                }
            }
            if (removed == 0) {
                return 0;
            }
            if (old.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("cache revision exhausted");
            }

            int kept = old.currencies.length - removed;
            String[] newCurrencies = new String[kept];
            double[] newRates = new double[kept];
            long[] newExpirations = new long[kept];

            int destination = 0;
            for (int i = 0; i < old.currencies.length; i++) {
                if (old.expirations[i] > now) {
                    newCurrencies[destination] = old.currencies[i];
                    newRates[destination] = old.rates[i];
                    newExpirations[destination] = old.expirations[i];
                    destination++;
                }
            }

            state = new State(newCurrencies, newRates, newExpirations, old.revision + 1L);
            return removed;
        }
    }

    public Snapshot snapshot() {
        Capture capture = capture();
        State capturedState = capture.state;
        Entry[] entries = new Entry[capturedState.currencies.length];
        for (int i = 0; i < entries.length; i++) {
            entries[i] = new Entry(
                    capturedState.currencies[i],
                    capturedState.rates[i],
                    capturedState.expirations[i]);
        }
        return new Snapshot(entries, capturedState.revision, capture.observationTime);
    }

    private Capture capture() {
        for (;;) {
            State before = state;
            long now = readClock();
            State after = state;
            if (before == after) {
                return new Capture(before, now);
            }
        }
    }

    private long readClock() {
        long now = clock.now();
        if (now < 0L) {
            throw new IllegalStateException("clock returned a negative time");
        }
        return now;
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static void validateRate(double rate) {
        if (!(rate > 0.0) || !(rate <= Double.MAX_VALUE)) {
            throw new IllegalArgumentException("rate must be positive and finite");
        }
    }

    private static int indexOf(State state, String currency) {
        return indexOf(state.currencies, state.currencies.length, currency);
    }

    private static int indexOf(String[] currencies, int length, String currency) {
        for (int i = 0; i < length; i++) {
            if (currency.equals(currencies[i])) {
                return i;
            }
        }
        return -1;
    }
}
