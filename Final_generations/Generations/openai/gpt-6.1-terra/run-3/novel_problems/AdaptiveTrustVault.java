@AdaptiveTrustVault.ThreadSafe
public final class AdaptiveTrustVault {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public static final class Metrics {
        public final long tp;
        public final long fp;
        public final long fn;
        public final long tn;
        public final double f1;
        public final double effectiveTtl;
        public final long storedEntryCount;

        private Metrics(long tp, long fp, long fn, long tn,
                        double f1, double effectiveTtl, long storedEntryCount) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTtl = effectiveTtl;
            this.storedEntryCount = storedEntryCount;
        }
    }

    private static final int STRIPE_COUNT = 64;
    private static final int MAX_BUCKETS = 1 << 26;

    private final long baseTtl;
    private final Clock clock;
    private final Stripe[] stripes;
    private final Object metricsLock = new Object();

    // Protected by metricsLock.
    private long tp;
    private long fp;
    private long fn;
    private long tn;

    private static final class Entry {
        final String key;
        final int hash;
        String credential;
        byte[] payload;
        long depositTime;
        Entry next;

        Entry(String key, int hash, String credential, byte[] payload,
              long depositTime, Entry next) {
            this.key = key;
            this.hash = hash;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
            this.next = next;
        }
    }

    private static final class Stripe {
        Entry[] buckets = new Entry[16];
        int size;
    }

    public AdaptiveTrustVault(long baseTtl, Clock clock) {
        if (baseTtl <= 0) {
            throw new IllegalArgumentException("baseTtl must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTtl = baseTtl;
        this.clock = clock;
        this.stripes = new Stripe[STRIPE_COUNT];
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new NullPointerException("key, credential, and payload must be non-null");
        }
        if (credential.isEmpty()) {
            throw new IllegalArgumentException("deposit credential must not be empty");
        }

        byte[] copy = payload.clone();
        int hash = hash(key);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            int index = bucketIndex(hash, stripe.buckets.length);
            Entry existing = find(stripe.buckets[index], key, hash);
            if (existing != null) {
                long now = clock.now();
                existing.credential = credential;
                existing.payload = copy;
                existing.depositTime = now;
                return;
            }

            if (stripe.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("stripe capacity exhausted");
            }

            long now = clock.now();
            Entry entry = new Entry(key, hash, credential, copy, now, null);
            if (stripe.buckets.length < MAX_BUCKETS
                    && (long) stripe.size + 1 > (long) stripe.buckets.length * 3 / 4) {
                resize(stripe);
                index = bucketIndex(hash, stripe.buckets.length);
            }
            entry.next = stripe.buckets[index];
            stripe.buckets[index] = entry;
            stripe.size++;
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new NullPointerException("key and credential must be non-null");
        }

        int hash = hash(key);
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];
        byte[] selected = null;

        synchronized (stripe) {
            synchronized (metricsLock) {
                long now = clock.now();
                int index = bucketIndex(hash, stripe.buckets.length);
                Entry previous = null;
                Entry entry = stripe.buckets[index];
                while (entry != null
                        && (entry.hash != hash || !entry.key.equals(key))) {
                    previous = entry;
                    entry = entry.next;
                }

                boolean alive = entry != null && isAlive(entry, now);
                boolean matches = alive && entry.credential.equals(credential);

                // Check the selected counter before changing either metrics or entries.
                if (alive) {
                    if (matches) {
                        requireAvailable(tp);
                    } else {
                        requireAvailable(fn);
                    }
                } else if (credential.isEmpty()) {
                    requireAvailable(tn);
                } else {
                    requireAvailable(fp);
                }

                if (entry != null && !alive) {
                    unlink(stripe, index, previous, entry);
                    entry = null;
                }

                if (alive) {
                    if (matches) {
                        tp++;
                    } else {
                        fn++;
                    }
                } else if (credential.isEmpty()) {
                    tn++;
                } else {
                    fp++;
                }

                if (entry != null) {
                    if (!isAlive(entry, now)) {
                        unlink(stripe, index, previous, entry);
                    } else if (matches) {
                        selected = entry.payload;
                    }
                }
            }
        }

        // Retained payload arrays are never modified, so copying can happen
        // after releasing the locks.
        return selected == null ? null : selected.clone();
    }

    public void cleanup() {
        cleanupWithLocks(0);
    }

    public Metrics snapshotMetrics() {
        return snapshotWithLocks(0);
    }

    private void cleanupWithLocks(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                cleanupWithLocks(index + 1);
            }
            return;
        }

        synchronized (metricsLock) {
            long now = clock.now();
            for (int s = 0; s < stripes.length; s++) {
                Stripe stripe = stripes[s];
                for (int i = 0; i < stripe.buckets.length; i++) {
                    Entry previous = null;
                    Entry entry = stripe.buckets[i];
                    while (entry != null) {
                        Entry next = entry.next;
                        if (!isAlive(entry, now)) {
                            unlink(stripe, i, previous, entry);
                        } else {
                            previous = entry;
                        }
                        entry = next;
                    }
                }
            }
        }
    }

    private Metrics snapshotWithLocks(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return snapshotWithLocks(index + 1);
            }
        }

        synchronized (metricsLock) {
            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                count += stripes[i].size;
            }
            double numerator = 2.0 * (double) tp;
            double denominator = numerator + (double) fp + (double) fn;
            double f1 = denominator == 0.0 ? 1.0 : numerator / denominator;
            return new Metrics(tp, fp, fn, tn, f1, (double) baseTtl * f1, count);
        }
    }

    /*
     * Compare age with the mathematical TTL exactly. Floating-point rounding
     * must not turn an age just below a large TTL into an expired entry.
     * All metric reads here occur under metricsLock.
     */
    private boolean isAlive(Entry entry, long now) {
        long age = now - entry.depositTime;
        if (age >= baseTtl) {
            return false;
        }
        if (fp == 0 && fn == 0) {
            return true; // F1 is 1, including the zero-denominator case.
        }
        if (tp == 0) {
            return false;
        }

        // age < baseTtl * 2*tp / (2*tp + fp + fn)
        // iff 2*tp*(baseTtl-age) > age*fp + age*fn.
        Wide left = multiply(tp, baseTtl - age);
        left = add(left, left);
        Wide right = add(multiply(age, fp), multiply(age, fn));
        return compare(left, right) > 0;
    }

    private static final class Wide {
        final long high;
        final long low;

        Wide(long high, long low) {
            this.high = high;
            this.low = low;
        }
    }

    // Both inputs are nonnegative signed longs.
    private static Wide multiply(long a, long b) {
        long mask = 0xffffffffL;
        long a0 = a & mask;
        long a1 = a >>> 32;
        long b0 = b & mask;
        long b1 = b >>> 32;

        long t = a0 * b0;
        long lowWord = t & mask;
        long carry = t >>> 32;

        t = a1 * b0 + carry;
        long middle = t & mask;
        long high = t >>> 32;

        t = a0 * b1 + middle;
        high += a1 * b1 + (t >>> 32);
        long low = (t << 32) | lowWord;
        return new Wide(high, low);
    }

    private static Wide add(Wide a, Wide b) {
        long low = a.low + b.low;
        long carry = unsignedCompare(low, a.low) < 0 ? 1 : 0;
        return new Wide(a.high + b.high + carry, low);
    }

    private static int compare(Wide a, Wide b) {
        int highComparison = unsignedCompare(a.high, b.high);
        return highComparison != 0 ? highComparison : unsignedCompare(a.low, b.low);
    }

    private static int unsignedCompare(long a, long b) {
        long x = a ^ Long.MIN_VALUE;
        long y = b ^ Long.MIN_VALUE;
        return x < y ? -1 : (x == y ? 0 : 1);
    }

    private static void requireAvailable(long counter) {
        if (counter == Long.MAX_VALUE) {
            throw new IllegalStateException("metric counter exhausted");
        }
    }

    private static int hash(String key) {
        int h = key.hashCode();
        return h ^ (h >>> 16);
    }

    private static int bucketIndex(int hash, int length) {
        return (hash >>> 6) & (length - 1);
    }

    private static Entry find(Entry entry, String key, int hash) {
        while (entry != null) {
            if (entry.hash == hash && entry.key.equals(key)) {
                return entry;
            }
            entry = entry.next;
        }
        return null;
    }

    private static void unlink(Stripe stripe, int index, Entry previous, Entry entry) {
        if (previous == null) {
            stripe.buckets[index] = entry.next;
        } else {
            previous.next = entry.next;
        }
        stripe.size--;
    }

    private static void resize(Stripe stripe) {
        Entry[] replacement = new Entry[stripe.buckets.length * 2];
        for (int i = 0; i < stripe.buckets.length; i++) {
            Entry entry = stripe.buckets[i];
            while (entry != null) {
                Entry next = entry.next;
                int index = bucketIndex(entry.hash, replacement.length);
                entry.next = replacement[index];
                replacement[index] = entry;
                entry = next;
            }
        }
        stripe.buckets = replacement;
    }
}
