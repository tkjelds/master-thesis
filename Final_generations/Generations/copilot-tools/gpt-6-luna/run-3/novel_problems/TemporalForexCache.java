@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {}

    public record Entry(String currency, double rate, long expiration) {}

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

    private final Clock clock;
    private final Object commitMonitor = new Object();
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

        String[] currencyCopy = currencies.clone();
        double[] rateCopy = rates.clone();

        if (currencyCopy.length == 0 || currencyCopy.length != rateCopy.length) {
            throw new IllegalArgumentException("batch arrays must be nonempty and have equal lengths");
        }
        if (ttl <= 0L) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        for (int i = 0; i < currencyCopy.length; i++) {
            validateCurrency(currencyCopy[i]);
            validateRate(rateCopy[i]);
            for (int j = 0; j < i; j++) {
                if (currencyCopy[i].equals(currencyCopy[j])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
            }
        }

        synchronized (commitMonitor) {
            long observationTime = clock.now();
            if (ttl > Long.MAX_VALUE - observationTime) {
                throw new ArithmeticException("expiration overflow");
            }

            State current = state;
            if (current.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }

            long expiration = observationTime + ttl;
            int newCount = current.currencies.length;
            for (String currency : currencyCopy) {
                if (findIndex(current.currencies, currency) < 0) {
                    newCount++;
                }
            }

            String[] nextCurrencies = new String[newCount];
            double[] nextRates = new double[newCount];
            long[] nextExpirations = new long[newCount];

            int position = 0;
            for (int i = 0; i < current.currencies.length; i++) {
                int batchIndex = findIndex(currencyCopy, current.currencies[i]);
                nextCurrencies[position] = current.currencies[i];
                if (batchIndex >= 0) {
                    nextRates[position] = rateCopy[batchIndex];
                    nextExpirations[position] = expiration;
                } else {
                    nextRates[position] = current.rates[i];
                    nextExpirations[position] = current.expirations[i];
                }
                position++;
            }

            for (int i = 0; i < currencyCopy.length; i++) {
                if (findIndex(current.currencies, currencyCopy[i]) < 0) {
                    nextCurrencies[position] = currencyCopy[i];
                    nextRates[position] = rateCopy[i];
                    nextExpirations[position] = expiration;
                    position++;
                }
            }

            state = new State(nextCurrencies, nextRates, nextExpirations, current.revision + 1L);
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (!isFinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("amount must be finite and nonnegative");
        }

        double fromRate;
        double toRate;
        long revision;
        long observationTime;

        synchronized (commitMonitor) {
            State captured = state;
            observationTime = clock.now();
            int fromIndex = findIndex(captured.currencies, from);
            int toIndex = findIndex(captured.currencies, to);

            if (fromIndex < 0 || captured.expirations[fromIndex] <= observationTime) {
                throw new IllegalStateException("missing or expired rate: " + from);
            }
            if (toIndex < 0 || captured.expirations[toIndex] <= observationTime) {
                throw new IllegalStateException("missing or expired rate: " + to);
            }

            fromRate = captured.rates[fromIndex];
            toRate = captured.rates[toIndex];
            revision = captured.revision;
        }

        return new Conversion(amount / fromRate * toRate, revision, observationTime);
    }

    public int prune() {
        synchronized (commitMonitor) {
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
                throw new ArithmeticException("revision overflow");
            }

            int kept = current.currencies.length - removed;
            String[] nextCurrencies = new String[kept];
            double[] nextRates = new double[kept];
            long[] nextExpirations = new long[kept];

            int position = 0;
            for (int i = 0; i < current.currencies.length; i++) {
                if (current.expirations[i] > observationTime) {
                    nextCurrencies[position] = current.currencies[i];
                    nextRates[position] = current.rates[i];
                    nextExpirations[position] = current.expirations[i];
                    position++;
                }
            }

            state = new State(nextCurrencies, nextRates, nextExpirations, current.revision + 1L);
            return removed;
        }
    }

    public Snapshot snapshot() {
        synchronized (commitMonitor) {
            State captured = state;
            long observationTime = clock.now();
            Entry[] entries = new Entry[captured.currencies.length];
            for (int i = 0; i < entries.length; i++) {
                entries[i] = new Entry(captured.currencies[i], captured.rates[i], captured.expirations[i]);
            }
            return new Snapshot(entries, captured.revision, observationTime);
        }
    }

    private static int findIndex(String[] currencies, String currency) {
        for (int i = 0; i < currencies.length; i++) {
            if (currencies[i].equals(currency)) {
                return i;
            }
        }
        return -1;
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.isEmpty()) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static void validateRate(double rate) {
        if (!isFinite(rate) || rate <= 0.0) {
            throw new IllegalArgumentException("rate must be finite and positive");
        }
    }

    private static boolean isFinite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }
}
