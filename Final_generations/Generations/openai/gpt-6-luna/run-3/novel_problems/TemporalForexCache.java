@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {
    }

    public record RateEntry(String currency, double rate, long expiration) {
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

    private static final class Rate {
        final String currency;
        final double value;
        final long expiration;

        Rate(String currency, double value, long expiration) {
            this.currency = currency;
            this.value = value;
            this.expiration = expiration;
        }
    }

    private static final class State {
        final Rate[] rates;
        final long revision;

        State(Rate[] rates, long revision) {
            this.rates = rates;
            this.revision = revision;
        }
    }

    private final Clock clock;
    private final Object commitMonitor = new Object();
    private volatile State state = new State(new Rate[0], 0L);

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
    }

    public void updateRate(String currency, double rate, long ttl) {
        updateRatesBatch(new String[]{currency}, new double[]{rate}, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("batch arrays must not be null");
        }

        int count = currencies.length;
        if (count == 0 || rates.length != count) {
            throw new IllegalArgumentException("batch arrays must be nonempty and have equal lengths");
        }

        String[] copiedCurrencies = new String[count];
        double[] copiedRates = new double[count];
        for (int i = 0; i < count; i++) {
            copiedCurrencies[i] = currencies[i];
            copiedRates[i] = rates[i];
        }

        if (ttl <= 0) {
            throw new IllegalArgumentException("ttl must be positive");
        }

        for (int i = 0; i < count; i++) {
            validateCurrency(copiedCurrencies[i]);
            validateRate(copiedRates[i]);
            for (int j = 0; j < i; j++) {
                if (copiedCurrencies[i].equals(copiedCurrencies[j])) {
                    throw new IllegalArgumentException("duplicate currency in batch");
                }
            }
        }

        synchronized (commitMonitor) {
            State current = state;
            long observationTime = clock.now();
            if (ttl > Long.MAX_VALUE - observationTime) {
                throw new ArithmeticException("expiration overflow");
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }

            long expiration = observationTime + ttl;
            int missing = 0;
            for (int i = 0; i < count; i++) {
                if (findRate(current.rates, copiedCurrencies[i]) < 0) {
                    missing++;
                }
            }

            Rate[] replacement = new Rate[current.rates.length + missing];
            int next = 0;
            for (Rate oldRate : current.rates) {
                int batchIndex = findCurrency(copiedCurrencies, oldRate.currency);
                if (batchIndex >= 0) {
                    replacement[next++] = new Rate(
                            copiedCurrencies[batchIndex],
                            copiedRates[batchIndex],
                            expiration);
                } else {
                    replacement[next++] = oldRate;
                }
            }

            for (int i = 0; i < count; i++) {
                if (findRate(current.rates, copiedCurrencies[i]) < 0) {
                    replacement[next++] = new Rate(
                            copiedCurrencies[i],
                            copiedRates[i],
                            expiration);
                }
            }

            state = new State(replacement, current.revision + 1L);
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (!Double.isFinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("amount must be finite and nonnegative");
        }

        final double fromRate;
        final double toRate;
        final long revision;
        final long observationTime;

        synchronized (commitMonitor) {
            State captured = state;
            observationTime = clock.now();

            int fromIndex = findRate(captured.rates, from);
            int toIndex = findRate(captured.rates, to);
            if (fromIndex < 0 || toIndex < 0
                    || captured.rates[fromIndex].expiration <= observationTime
                    || captured.rates[toIndex].expiration <= observationTime) {
                throw new IllegalStateException("missing or expired currency rate");
            }

            fromRate = captured.rates[fromIndex].value;
            toRate = captured.rates[toIndex].value;
            revision = captured.revision;
        }

        return new Conversion(amount / fromRate * toRate, revision, observationTime);
    }

    public int prune() {
        synchronized (commitMonitor) {
            State current = state;
            long observationTime = clock.now();

            int retained = 0;
            for (Rate rate : current.rates) {
                if (rate.expiration > observationTime) {
                    retained++;
                }
            }

            int removed = current.rates.length - retained;
            if (removed == 0) {
                return 0;
            }
            if (current.revision == Long.MAX_VALUE) {
                throw new ArithmeticException("revision overflow");
            }

            Rate[] replacement = new Rate[retained];
            int next = 0;
            for (Rate rate : current.rates) {
                if (rate.expiration > observationTime) {
                    replacement[next++] = rate;
                }
            }

            state = new State(replacement, current.revision + 1L);
            return removed;
        }
    }

    public Snapshot snapshot() {
        final State captured;
        final long observationTime;

        synchronized (commitMonitor) {
            captured = state;
            observationTime = clock.now();
        }

        RateEntry[] entries = new RateEntry[captured.rates.length];
        for (int i = 0; i < captured.rates.length; i++) {
            Rate rate = captured.rates[i];
            entries[i] = new RateEntry(rate.currency, rate.value, rate.expiration);
        }
        return new Snapshot(entries, captured.revision, observationTime);
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.length() == 0) {
            throw new IllegalArgumentException("currency must not be null or empty");
        }
    }

    private static void validateRate(double rate) {
        if (!Double.isFinite(rate) || rate <= 0.0) {
            throw new IllegalArgumentException("rate must be finite and positive");
        }
    }

    private static int findRate(Rate[] rates, String currency) {
        for (int i = 0; i < rates.length; i++) {
            if (rates[i].currency.equals(currency)) {
                return i;
            }
        }
        return -1;
    }

    private static int findCurrency(String[] currencies, String currency) {
        for (int i = 0; i < currencies.length; i++) {
            if (currencies[i].equals(currency)) {
                return i;
            }
        }
        return -1;
    }
}
