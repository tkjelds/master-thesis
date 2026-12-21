@TemporalForexCache.ThreadSafe
public final class TemporalForexCache {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public record Conversion(double value, long revision, long observationTime) {}

    public record SnapshotEntry(String currency, double rate, long expiration) {}

    public record Snapshot(SnapshotEntry[] entries, long revision, long observationTime) {
        public Snapshot {
            entries = entries.clone();
        }

        @Override
        public SnapshotEntry[] entries() {
            return entries.clone();
        }
    }

    private static final int STRIPE_COUNT = 64;
    private static final long MAX_LONG = 0x7fffffffffffffffL;
    private static final double MAX_DOUBLE = 0x1.fffffffffffffp1023;

    private static final class Entry {
        final String currency;
        final double rate;
        long expiration;
        Entry next;

        Entry(String currency, double rate) {
            this.currency = currency;
            this.rate = rate;
        }
    }

    private static final class Stripe {
        Entry head;
    }

    private interface LockedOperation<T> {
        T run();
    }

    private static final class CapturedConversion {
        final double fromRate;
        final double toRate;
        final long fromExpiration;
        final long toExpiration;
        final long revision;
        final long time;

        CapturedConversion(Entry from, Entry to, long revision, long time) {
            this.fromRate = from.rate;
            this.toRate = to.rate;
            this.fromExpiration = from.expiration;
            this.toExpiration = to.expiration;
            this.revision = revision;
            this.time = time;
        }
    }

    private final Clock clock;
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private final int[] allStripes = new int[STRIPE_COUNT];
    private final Object revisionLock = new Object();
    private long revision;

    public TemporalForexCache(Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.clock = clock;
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe();
            allStripes[i] = i;
        }
    }

    public void updateRate(String currency, double rate, long ttl) {
        updateRatesBatch(new String[] {currency}, new double[] {rate}, ttl);
    }

    public void updateRatesBatch(String[] currencies, double[] rates, long ttl) {
        if (currencies == null || rates == null) {
            throw new IllegalArgumentException("arrays must not be null");
        }
        String[] names = currencies.clone();
        double[] values = rates.clone();
        if (names.length == 0 || names.length != values.length || ttl <= 0) {
            throw new IllegalArgumentException("invalid batch or ttl");
        }

        int[] buckets = new int[names.length];
        int[] next = new int[names.length];
        boolean[] used = new boolean[STRIPE_COUNT];
        Entry[] prepared = new Entry[names.length];
        for (int i = 0; i < names.length; i++) {
            validateCurrency(names[i]);
            if (!(values[i] > 0.0 && values[i] <= MAX_DOUBLE)) {
                throw new IllegalArgumentException("invalid rate");
            }
            int bucket = (names[i].hashCode() & 0x7fffffff) % names.length;
            for (int j = buckets[bucket]; j != 0; j = next[j - 1]) {
                if (names[i].equals(names[j - 1])) {
                    throw new IllegalArgumentException("duplicate currency");
                }
            }
            next[i] = buckets[bucket];
            buckets[bucket] = i + 1;
            used[stripeIndex(names[i])] = true;
            prepared[i] = new Entry(names[i], values[i]);
        }

        int count = 0;
        for (boolean selected : used) {
            if (selected) {
                count++;
            }
        }
        int[] selected = new int[count];
        for (int i = 0, j = 0; i < STRIPE_COUNT; i++) {
            if (used[i]) {
                selected[j++] = i;
            }
        }

        withLocks(selected, 0, () -> {
            long expiration;
            synchronized (revisionLock) {
                long now = clock.now();
                if (ttl > MAX_LONG - now) {
                    throw new IllegalArgumentException("expiration overflow");
                }
                if (revision == MAX_LONG) {
                    throw new IllegalStateException("revision overflow");
                }
                expiration = now + ttl;
                revision++;
            }
            // The held stripes hide publication until the complete batch is installed.
            for (Entry entry : prepared) {
                entry.expiration = expiration;
                Stripe stripe = stripes[stripeIndex(entry.currency)];
                Entry previous = null;
                Entry current = stripe.head;
                while (current != null && !current.currency.equals(entry.currency)) {
                    previous = current;
                    current = current.next;
                }
                if (current != null) {
                    if (previous == null) {
                        stripe.head = current.next;
                    } else {
                        previous.next = current.next;
                    }
                }
                entry.next = stripe.head;
                stripe.head = entry;
            }
            return null;
        });
    }

    public Conversion convert(String from, String to, double amount) {
        validateCurrency(from);
        validateCurrency(to);
        if (!(amount >= 0.0 && amount <= MAX_DOUBLE)) {
            throw new IllegalArgumentException("invalid amount");
        }
        int first = stripeIndex(from);
        int second = stripeIndex(to);
        int[] selected = first == second
                ? new int[] {first}
                : first < second ? new int[] {first, second} : new int[] {second, first};
        CapturedConversion captured = withLocks(selected, 0, () -> {
            Entry fromEntry = find(stripes[first], from);
            Entry toEntry = find(stripes[second], to);
            long time;
            long capturedRevision;
            synchronized (revisionLock) {
                time = clock.now();
                capturedRevision = revision;
            }
            if (fromEntry == null || toEntry == null) {
                throw new IllegalStateException("missing rate");
            }
            return new CapturedConversion(fromEntry, toEntry, capturedRevision, time);
        });
        if (captured.fromExpiration <= captured.time || captured.toExpiration <= captured.time) {
            throw new IllegalStateException("expired rate");
        }
        double value = amount / captured.fromRate * captured.toRate;
        return new Conversion(value, captured.revision, captured.time);
    }

    public int prune() {
        return withLocks(allStripes, 0, () -> {
            long time;
            synchronized (revisionLock) {
                time = clock.now();
            }
            int count = 0;
            for (Stripe stripe : stripes) {
                for (Entry entry = stripe.head; entry != null; entry = entry.next) {
                    if (entry.expiration <= time) {
                        count++;
                    }
                }
            }
            if (count == 0) {
                return 0;
            }
            synchronized (revisionLock) {
                if (revision == MAX_LONG) {
                    throw new IllegalStateException("revision overflow");
                }
                revision++;
            }
            for (Stripe stripe : stripes) {
                Entry previous = null;
                Entry current = stripe.head;
                while (current != null) {
                    if (current.expiration <= time) {
                        if (previous == null) {
                            stripe.head = current.next;
                        } else {
                            previous.next = current.next;
                        }
                    } else {
                        previous = current;
                    }
                    current = current.next;
                }
            }
            return count;
        });
    }

    public Snapshot snapshot() {
        return withLocks(allStripes, 0, () -> {
            long time;
            long capturedRevision;
            synchronized (revisionLock) {
                time = clock.now();
                capturedRevision = revision;
            }
            int count = 0;
            for (Stripe stripe : stripes) {
                for (Entry entry = stripe.head; entry != null; entry = entry.next) {
                    count++;
                }
            }
            SnapshotEntry[] entries = new SnapshotEntry[count];
            int index = 0;
            for (Stripe stripe : stripes) {
                for (Entry entry = stripe.head; entry != null; entry = entry.next) {
                    entries[index++] = new SnapshotEntry(entry.currency, entry.rate, entry.expiration);
                }
            }
            return new Snapshot(entries, capturedRevision, time);
        });
    }

    private static void validateCurrency(String currency) {
        if (currency == null || currency.isEmpty()) {
            throw new IllegalArgumentException("invalid currency");
        }
    }

    private static int stripeIndex(String currency) {
        return currency.hashCode() & (STRIPE_COUNT - 1);
    }

    private static Entry find(Stripe stripe, String currency) {
        for (Entry entry = stripe.head; entry != null; entry = entry.next) {
            if (entry.currency.equals(currency)) {
                return entry;
            }
        }
        return null;
    }

    private <T> T withLocks(int[] selected, int index, LockedOperation<T> operation) {
        if (index == selected.length) {
            return operation.run();
        }
        synchronized (stripes[selected[index]]) {
            return withLocks(selected, index + 1, operation);
        }
    }
}
