@TemporalForexCache.ThreadSafe
public class TemporalForexCache {
    @interface ThreadSafe {}

    private static final double EPSILON = 1e-9;
    private static long REVISION = 0;

    private final Clock clock;
    private volatile Rate[] rates;
    private volatile long revision;
    private volatile long observationTime;

    public TemporalForexCache(Clock clock) {
        this.clock = clock;
        this.rates = new Rate[256]; // Assuming a fixed capacity for simplicity
        this.revision = 0;
        this.observationTime = clock.now();
    }

    public void updateRate(String currency, double rate, long ttl) {
        if (currency == null || currency.isEmpty() || Double.isNaN(rate) || rate <= 0 || ttl <= 0) {
            throw new IllegalArgumentException();
        }
        synchronized (this) {
            if (rates[currency.hashCode() & 255] == null || rates[currency.hashCode() & 255].expiration <= clock.now()) {
                rates[currency.hashCode() & 255] = new Rate(rate, clock.now() + ttl);
                REVISION++;
            }
        }
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null || currencies.length != rates.length || ttl <= 0) {
            throw new IllegalArgumentException();
        }
        boolean valid = true;
        for (int i = 0; i < currencies.length && valid; i++) {
            if (currencies[i] == null || currencies[i].isEmpty() || Double.isNaN(rates[i]) || rates[i] <= 0) {
                valid = false;
            }
        }
        if (!valid) {
            throw new IllegalArgumentException();
        }
        Rate[] updatedRates = rates.clone();
        long updateTtl = clock.now() + ttl;
        for (int i = 0; i < currencies.length; i++) {
            updatedRates[currencies[i].hashCode() & 255] = new Rate(rates[i], updateTtl);
        }
        synchronized (this) {
            System.arraycopy(updatedRates, 0, rates, 0, updatedRates.length);
            REVISION++;
        }
    }

    public Conversion convert(String from, String to, double amount) {
        if (from == null || from.isEmpty() || to == null || to.isEmpty() || Double.isNaN(amount) || amount < 0) {
            throw new IllegalArgumentException();
        }
        long now = clock.now();
        synchronized (this) {
            Rate fromRate = rates[from.hashCode() & 255];
            Rate toRate = rates[to.hashCode() & 255];
            if (fromRate == null || toRate == null || fromRate.expiration <= now || toRate.expiration <= now) {
                throw new IllegalStateException();
            }
        }
        double value = amount / rates[from.hashCode() & 255].rate * rates[to.hashCode() & 255].rate;
        return new Conversion(value, REVISION, clock.now());
    }

    public int prune() {
        long now = clock.now();
        synchronized (this) {
            int removedCount = 0;
            for (int i = 0; i < rates.length; i++) {
                if (rates[i] != null && rates[i].expiration <= now) {
                    rates[i] = null;
                    removedCount++;
                }
            }
            if (removedCount > 0) {
                REVISION++;
            }
            return removedCount;
        }
    }

    public Conversion snapshot() {
        long now = clock.now();
        synchronized (this) {
            Rate[] snapshotRates = rates.clone();
            return new Conversion(0, REVISION, now);
        }
    }

    private static class Rate {
        final double rate;
        final long expiration;

        Rate(double rate, long expiration) {
            this.rate = rate;
            this.expiration = expiration;
        }
    }

    public static class Conversion {
        final double value;
        final long revision;
        final long observationTime;

        Conversion(double value, long revision, long observationTime) {
            this.value = value;
            this.revision = revision;
            this.observationTime = observationTime;
        }
    }
}
