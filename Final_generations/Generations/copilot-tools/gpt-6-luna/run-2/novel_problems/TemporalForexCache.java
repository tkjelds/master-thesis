@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {
    }

    public static final class RateEntry {
        private final String currency;
        private final double rate;
        private final long expiration;

        private RateEntry(String currency, double rate, long expiration) {
            this.currency = currency;
            this.rate = rate;
            this.expiration = expiration;
        }

        public String currency() {
            return currency;
        }

        public double rate() {
            return rate;
        }

        public long expiration() {
            return expiration;
        }
    }

    public static final class Snapshot {
        private final RateEntry[] entries;
        private final long revision;
        private final long observationTime;

        private Snapshot(RateEntry[] entries, long revision, long observationTime) {
            this.entries = entries;
            this.revision = revision;
            this.observationTime = observationTime;
        }

        public RateEntry[] entries() {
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
        private final String[] currencies;
        private final double[] rates;
        private final long[] expirations;
        private final long revision;

        private State(String[] currencies, double[] rates, long[] expirations, long revision) {
            this.currencies = currencies;
            this.rates = rates;
            this.expirations = expirations;
            this.revision = revision;
        }
    }

    private final Clock clock;
    private final Object monitor = new Object();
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
            throw new IllegalArgumentException("batch arrays must be nonempty and have matching lengths");
        }
        if (ttl <= 0L) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        String[] copiedCurrencies = new String[currencies.length];
        double[] copiedRates = new double[rates.length];

        for (int i = 0; i < currencies.length; i++) {
            copiedCurrencies[i] = currencies[i];
            copiedRates[i] = rates[i];

            String currency = copiedCurrencies[i];
            double rate = copiedRates[i];
            if (currency == null || currency.length() == 0) {
                throw new IllegalArgumentException("currency names must not be null or empty");
            }
            if (Double.isNaN(rate) || Double.isInfinite(rate) || rate <= 0.0) {
                throw new IllegalArgumentException("rates must be positive and finite");
            }
            for (int j = 0; j < i; j++) {
                if (currency.equals(copiedCurrencies[j])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
            }
        }

        synchronized (monitor) {
            long observationTime = clock.now();
            if (observationTime > Long.MAX_VALUE - ttl) {
                throw new IllegalStateException("expiration overflow");
            }

            State current = state;
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }
            long expiration = observationTime + ttl;

            int newCurrencyCount = 0;
            for (String currency : copiedCurrencies) {
                if (findCurrency(current, currency) < 0) {
                    newCurrencyCount++;
                }
            }
            if (current.currencies.length > Integer.MAX_VALUE - newCurrencyCount) {
                throw new IllegalStateException("too many currencies");
            }

            int size = current.currencies.length + newCurrencyCount;
            String[] nextCurrencies = new String[size];
            double[] nextRates = new double[size];
            long[] nextExpirations = new long[size];

            System.arraycopy(current.currencies, 0, nextCurrencies, 0, current.currencies.length);
            System.arraycopy(current.rates, 0, nextRates, 0, current.rates.length);
            System.arraycopy(current.expirations, 0, nextExpirations, 0, current.expirations.length);

            int nextIndex = current.currencies.length;
            for (int i = 0; i < copiedCurrencies.length; i++) {
                int index = findCurrency(current, copiedCurrencies[i]);
                if (index < 0) {
                    index = nextIndex++;
                    nextCurrencies[index] = copiedCurrencies[i];
                }
                nextRates[index] = copiedRates[i];
                nextExpirations[index] = expiration;
            }

            state = new State(nextCurrencies, nextRates, nextExpirations, current.revision + 1L);
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("amount must be nonnegative and finite");
        }

        double fromRate;
        double toRate;
        long revision;
        long observationTime;

        synchronized (monitor) {
            State current = state;
            observationTime = clock.now();
            int fromIndex = findCurrency(current, from);
            int toIndex = findCurrency(current, to);

            if (fromIndex < 0 || current.expirations[fromIndex] <= observationTime
                    || toIndex < 0 || current.expirations[toIndex] <= observationTime) {
                throw new IllegalStateException("missing or expired rate");
            }

            fromRate = current.rates[fromIndex];
            toRate = current.rates[toIndex];
            revision = current.revision;
        }

        return new Conversion(amount / fromRate * toRate, revision, observationTime);
    }

    public int prune() {
        synchronized (monitor) {
            State current = state;
            long observationTime = clock.now();

            int removed = 0;
            for (long expiration : current.expirations) {
                if (expiration <= observationTime) {
                    removed++;
                }
            }
            if (removed == 0) {
                return 0;
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new IllegalStateException("revision overflow");
            }

            int size = current.currencies.length - removed;
            String[] nextCurrencies = new String[size];
            double[] nextRates = new double[size];
            long[] nextExpirations = new long[size];
            int nextIndex = 0;

            for (int i = 0; i < current.currencies.length; i++) {
                if (current.expirations[i] > observationTime) {
                    nextCurrencies[nextIndex] = current.currencies[i];
                    nextRates[nextIndex] = current.rates[i];
                    nextExpirations[nextIndex] = current.expirations[i];
                    nextIndex++;
                }
            }

            state = new State(nextCurrencies, nextRates, nextExpirations, current.revision + 1L);
            return removed;
        }
    }

    public Snapshot snapshot() {
        State current;
        long observationTime;
        synchronized (monitor) {
            current = state;
            observationTime = clock.now();
        }

        RateEntry[] entries = new RateEntry[current.currencies.length];
        for (int i = 0; i < entries.length; i++) {
            entries[i] = new RateEntry(current.currencies[i], current.rates[i], current.expirations[i]);
        }
        return new Snapshot(entries, current.revision, observationTime);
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
}
