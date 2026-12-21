@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {
    }

    public static final class RateEntry {
        public final String currency;
        public final double rate;
        public final long expirationTime;

        private RateEntry(String currency, double rate, long expirationTime) {
            this.currency = currency;
            this.rate = rate;
            this.expirationTime = expirationTime;
        }
    }

    public static final class Snapshot {
        public final long revision;
        public final long observationTime;
        private final RateEntry[] entries;

        private Snapshot(long revision, long observationTime, RateEntry[] entries) {
            this.revision = revision;
            this.observationTime = observationTime;
            this.entries = entries;
        }

        public int size() {
            return entries.length;
        }

        public RateEntry entryAt(int index) {
            return entries[index];
        }

        public RateEntry[] entries() {
            RateEntry[] copy = new RateEntry[entries.length];
            for (int i = 0; i < entries.length; i++) {
                RateEntry entry = entries[i];
                copy[i] = new RateEntry(entry.currency, entry.rate, entry.expirationTime);
            }
            return copy;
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

    private static final class Captured {
        final State state;
        final long observationTime;

        Captured(State state, long observationTime) {
            this.state = state;
            this.observationTime = observationTime;
        }
    }

    private final Clock clock;
    private final Object publicationMonitor = new Object();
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

        String[] currencyCopy = new String[currencies.length];
        double[] rateCopy = new double[rates.length];
        for (int i = 0; i < currencies.length; i++) {
            currencyCopy[i] = currencies[i];
        }
        for (int i = 0; i < rates.length; i++) {
            rateCopy[i] = rates[i];
        }

        if (currencyCopy.length == 0 || currencyCopy.length != rateCopy.length) {
            throw new IllegalArgumentException("batch arrays must be nonempty and have equal lengths");
        }
        if (ttl <= 0L) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        for (int i = 0; i < currencyCopy.length; i++) {
            String currency = currencyCopy[i];
            if (currency == null || currency.length() == 0) {
                throw new IllegalArgumentException("currency names must not be null or empty");
            }
            double rate = rateCopy[i];
            if (!(rate > 0.0) || Double.isNaN(rate) || Double.isInfinite(rate)) {
                throw new IllegalArgumentException("rates must be positive and finite");
            }
            for (int j = 0; j < i; j++) {
                if (currency.equals(currencyCopy[j])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
            }
        }

        synchronized (publicationMonitor) {
            State old = state;
            if (old.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("cache revision overflow");
            }

            long observationTime = clock.now();
            if (ttl > Long.MAX_VALUE - observationTime) {
                throw new IllegalArgumentException("expiration time overflow");
            }
            long expirationTime = observationTime + ttl;

            int additions = 0;
            for (int i = 0; i < currencyCopy.length; i++) {
                if (findCurrency(old, currencyCopy[i]) < 0) {
                    additions++;
                }
            }

            int newSize = old.currencies.length + additions;
            String[] newCurrencies = new String[newSize];
            double[] newRates = new double[newSize];
            long[] newExpirations = new long[newSize];

            int destination = 0;
            for (int i = 0; i < old.currencies.length; i++) {
                if (!contains(currencyCopy, old.currencies[i])) {
                    newCurrencies[destination] = old.currencies[i];
                    newRates[destination] = old.rates[i];
                    newExpirations[destination] = old.expirations[i];
                    destination++;
                }
            }

            for (int i = 0; i < currencyCopy.length; i++) {
                newCurrencies[destination] = currencyCopy[i];
                newRates[destination] = rateCopy[i];
                newExpirations[destination] = expirationTime;
                destination++;
            }

            state = new State(newCurrencies, newRates, newExpirations, old.revision + 1L);
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("amount must be finite and nonnegative");
        }

        State capturedState;
        long observationTime;
        double fromRate;
        double toRate;
        long revision;

        synchronized (publicationMonitor) {
            capturedState = state;
            observationTime = clock.now();
            int fromIndex = findCurrency(capturedState, from);
            int toIndex = findCurrency(capturedState, to);

            if (fromIndex < 0 || toIndex < 0
                    || capturedState.expirations[fromIndex] <= observationTime
                    || capturedState.expirations[toIndex] <= observationTime) {
                throw new IllegalStateException("missing or expired currency rate");
            }

            fromRate = capturedState.rates[fromIndex];
            toRate = capturedState.rates[toIndex];
            revision = capturedState.revision;
        }

        double value = amount / fromRate * toRate;
        return new Conversion(value, revision, observationTime);
    }

    public int prune() {
        synchronized (publicationMonitor) {
            State old = state;
            long observationTime = clock.now();

            int removed = 0;
            for (int i = 0; i < old.currencies.length; i++) {
                if (old.expirations[i] <= observationTime) {
                    removed++;
                }
            }
            if (removed == 0) {
                return 0;
            }
            if (old.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("cache revision overflow");
            }

            int newSize = old.currencies.length - removed;
            String[] newCurrencies = new String[newSize];
            double[] newRates = new double[newSize];
            long[] newExpirations = new long[newSize];

            int destination = 0;
            for (int i = 0; i < old.currencies.length; i++) {
                if (old.expirations[i] > observationTime) {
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
        Captured captured;
        synchronized (publicationMonitor) {
            captured = new Captured(state, clock.now());
        }

        State capturedState = captured.state;
        RateEntry[] entries = new RateEntry[capturedState.currencies.length];
        for (int i = 0; i < entries.length; i++) {
            entries[i] = new RateEntry(
                    capturedState.currencies[i],
                    capturedState.rates[i],
                    capturedState.expirations[i]);
        }
        return new Snapshot(capturedState.revision, captured.observationTime, entries);
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency name must not be null or empty");
        }
    }

    private static int findCurrency(State state, String currency) {
        for (int i = 0; i < state.currencies.length; i++) {
            if (state.currencies[i].equals(currency)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean contains(String[] currencies, String currency) {
        for (int i = 0; i < currencies.length; i++) {
            if (currencies[i].equals(currency)) {
                return true;
            }
        }
        return false;
    }
}
