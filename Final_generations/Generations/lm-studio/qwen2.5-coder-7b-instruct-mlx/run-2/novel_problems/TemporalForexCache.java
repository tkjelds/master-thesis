@TemporalForexCache.ThreadSafe
public class TemporalForexCache {
    @interface ThreadSafe {}

    private final Clock clock;
    private final Object lock = new Object();
    private Rate[] rates;
    private int revision;

    public TemporalForexCache(Clock clock) {
        this.clock = clock;
        this.rates = new Rate[256];
        for (int i = 0; i < rates.length; i++) {
            rates[i] = new Rate(0, 0);
        }
        this.revision = 0;
    }

    public void updateRate(String currency, double rate, long ttl) {
        synchronized (lock) {
            validateCurrency(currency);
            validateRate(rate);
            validateTtl(ttl);

            int index = currencyToIndex(currency);
            rates[index] = new Rate(rate, clock.now() + ttl);

            revision++;
        }
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        synchronized (lock) {
            validateRatesBatch(currencies, rates, ttl);

            for (int i = 0; i < currencies.length; i++) {
                int index = currencyToIndex(currencies[i]);
                this.rates[index] = new Rate(rates[i], clock.now() + ttl);
            }

            revision++;
        }
    }

    public Conversion convert(String from, String to, double amount) {
        synchronized (lock) {
            validateCurrency(from);
            validateCurrency(to);
            validateAmount(amount);

            Rate fromRate = getValidRate(from);
            Rate toRate = getValidRate(to);

            long observationTime = clock.now();
            double value = amount / fromRate.rate * toRate.rate;

            return new Conversion(value, revision, observationTime);
        }
    }

    public int prune() {
        synchronized (lock) {
            long now = clock.now();
            int removedCount = 0;

            for (int i = 0; i < rates.length; i++) {
                if (rates[i].expiry <= now) {
                    rates[i] = new Rate(0, 0);
                    removedCount++;
                }
            }

            if (removedCount > 0) {
                revision++;
            }

            return removedCount;
        }
    }

    public RatesSnapshot snapshot() {
        synchronized (lock) {
            return new RatesSnapshot(rates, revision, clock.now());
        }
    }

    private void validateCurrency(String currency) {
        if (currency == null || currency.isEmpty()) {
            throw new IllegalArgumentException("Currency cannot be null or empty");
        }
    }

    private void validateRate(double rate) {
        if (rate <= 0 || Double.isNaN(rate) || Double.isInfinite(rate)) {
            throw new IllegalArgumentException("Rate must be a positive finite number");
        }
    }

    private void validateTtl(long ttl) {
        if (ttl <= 0 || Long.MAX_VALUE - ttl < clock.now()) {
            throw new IllegalArgumentException("TTL must be positive and not cause overflow");
        }
    }

    private void validateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null || currencies.length != rates.length) {
            throw new IllegalArgumentException("Currencies and rates arrays must be non-null and of the same length");
        }
        for (String currency : currencies) {
            validateCurrency(currency);
        }
        for (double rate : rates) {
            validateRate(rate);
        }
        validateTtl(ttl);
    }

    private void validateAmount(double amount) {
        if (amount < 0 || Double.isNaN(amount) || Double.isInfinite(amount)) {
            throw new IllegalArgumentException("Amount must be non-negative and finite");
        }
    }

    private int currencyToIndex(String currency) {
        return Math.abs(currency.hashCode()) % rates.length;
    }

    private Rate getValidRate(String currency) {
        int index = currencyToIndex(currency);
        Rate rate = rates[index];
        if (rate.expiry <= clock.now()) {
            throw new IllegalStateException("Rate expired");
        }
        return rate;
    }

    private static class Rate {
        final double rate;
        final long expiry;

        Rate(double rate, long expiry) {
            this.rate = rate;
            this.expiry = expiry;
        }
    }

    public static class Conversion {
        final double value;
        final int revision;
        final long observationTime;

        Conversion(double value, int revision, long observationTime) {
            this.value = value;
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }

    public static class RatesSnapshot {
        final Rate[] rates;
        final int revision;
        final long observationTime;

        RatesSnapshot(Rate[] rates, int revision, long observationTime) {
            this.rates = rates.clone();
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }

    public interface Clock {
        long now();
    }
}
