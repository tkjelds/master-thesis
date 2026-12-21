@TemporalForexCache.ThreadSafe
public class TemporalForexCache {
    @interface ThreadSafe {}

    private final Clock clock;
    private final double[] rates;
    private final long[] expirations;
    private long revision;
    private long observationTime;

    public TemporalForexCache(Clock clock, int capacity) {
        this.clock = clock;
        this.rates = new double[capacity];
        this.expirations = new long[capacity];
        this.revision = 0;
        this.observationTime = clock.now();
    }

    public void updateRate(String currency, double rate, long ttl) {
        validateCurrency(currency);
        ensureValidRate(rate);
        ensureValidTTL(ttl);

        synchronized (this) {
            int index = getIndex(currency);
            rates[index] = rate;
            expirations[index] = clock.now() + ttl;
            updateRevision();
        }
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        validateCurrencies(currencies);
        ensureValidRates(rates);
        ensureValidTTL(ttl);

        synchronized (this) {
            for (int i = 0; i < currencies.length; i++) {
                int index = getIndex(currencies[i]);
                this.rates[index] = rates[i];
                this.expirations[index] = clock.now() + ttl;
            }
            updateRevision();
        }
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        ensureValidAmount(amount);

        double fromRate = getValidRate(from);
        double toRate = getValidRate(to);

        return new Conversion(amount / fromRate * toRate, revision, observationTime);
    }

    public int prune() {
        long now = clock.now();
        synchronized (this) {
            int removedCount = 0;
            for (int i = 0; i < rates.length; i++) {
                if (expirations[i] <= now) {
                    rates[i] = 1.0; // Reset to default rate
                    expirations[i] = Long.MAX_VALUE;
                    removedCount++;
                }
            }
            if (removedCount > 0) {
                updateRevision();
            }
            return removedCount;
        }
    }

    public Entries snapshot() {
        synchronized (this) {
            return new Entries(rates, expirations, revision, observationTime);
        }
    }

    private int getIndex(String currency) {
        // Simple hashing function for demonstration purposes
        return Math.abs(currency.hashCode()) % rates.length;
    }

    private void validateCurrency(String currency) {
        if (currency == null || currency.isEmpty()) {
            throw new IllegalArgumentException("Currency cannot be null or empty");
        }
    }

    private void validateCurrencies(String[] currencies) {
        if (currencies == null || currencies.length == 0) {
            throw new IllegalArgumentException("Currencies cannot be null or empty");
        }
        for (String currency : currencies) {
            validateCurrency(currency);
        }
    }

    private void ensureValidRate(double rate) {
        if (!Double.isFinite(rate) || rate <= 0.0) {
            throw new IllegalArgumentException("Rate must be a positive finite number");
        }
    }

    private void ensureValidRates(double[] rates) {
        if (rates == null || rates.length == 0) {
            throw new IllegalArgumentException("Rates cannot be null or empty");
        }
        for (double rate : rates) {
            ensureValidRate(rate);
        }
    }

    private void ensureValidTTL(long ttl) {
        if (ttl <= 0) {
            throw new IllegalArgumentException("TTL must be positive");
        }
    }

    private void ensureValidAmount(double amount) {
        if (!Double.isFinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("Amount must be a nonnegative finite number");
        }
    }

    private double getValidRate(String currency) {
        int index = getIndex(currency);
        if (expirations[index] <= clock.now()) {
            throw new IllegalStateException("Rate for currency " + currency + " has expired");
        }
        return rates[index];
    }

    private void updateRevision() {
        observationTime = clock.now();
        revision++;
    }

    public static class Conversion {
        private final double value;
        private final long revision;
        private final long observationTime;

        public Conversion(double value, long revision, long observationTime) {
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

    public static class Entries {
        private final double[] rates;
        private final long[] expirations;
        private final long revision;
        private final long observationTime;

        public Entries(double[] rates, long[] expirations, long revision, long observationTime) {
            this.rates = rates.clone();
            this.expirations = expirations.clone();
            this.revision = revision;
            this.observationTime = observationTime;
        }

        public double[] getRates() {
            return rates.clone();
        }

        public long[] getExpirations() {
            return expirations.clone();
        }

        public long getRevision() {
            return revision;
        }

        public long getObservationTime() {
            return observationTime;
        }
    }
}
