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

        public long getTP() { return tp; }
        public long getFP() { return fp; }
        public long getFN() { return fn; }
        public long getTN() { return tn; }
        public double getF1() { return f1; }
        public double getEffectiveTtl() { return effectiveTtl; }
        public long getStoredEntryCount() { return storedEntryCount; }
    }

    private static final int STRIPE_COUNT = 64;
    private static final int INITIAL_BUCKETS = 16;
    private static final int MAX_BUCKETS = 1 << 26;

    private static final class Entry {
        final String key;
        final int hash;
        final String credential;
        final byte[] payload;
        final long depositTime;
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
        Entry[] buckets = new Entry[INITIAL_BUCKETS];
        long size;
    }

    /*
     * The digit arrays represent nonnegative integers in base 2^16,
     * least significant digit first.
     */
    private static final class TtlState {
        final long baseTtl;
        final boolean noObservations;
        final boolean zeroNumerator;
        final int[] numerator;
        final int[] denominator;
        final double f1;
        final double effectiveTtl;

        TtlState(long baseTtl, long tp, long fp, long fn) {
            this.baseTtl = baseTtl;
            this.noObservations = tp == 0 && fp == 0 && fn == 0;
            this.zeroNumerator = tp == 0;
            this.numerator = new int[5];
            this.denominator = new int[5];

            addLong(numerator, tp);
            addLong(numerator, tp);
            for (int i = 0; i < numerator.length; i++) {
                denominator[i] = numerator[i];
            }
            addLong(denominator, fp);
            addLong(denominator, fn);

            if (noObservations) {
                f1 = 1.0;
            } else {
                double n = 2.0 * (double) tp;
                f1 = n / (n + (double) fp + (double) fn);
            }
            effectiveTtl = (double) baseTtl * f1;
        }

        boolean isAlive(long depositTime, long now) {
            long age = now - depositTime;
            if (noObservations) {
                return age < baseTtl;
            }
            if (zeroNumerator) {
                return false;
            }

            // Compare age * denominator with baseTtl * numerator exactly.
            int[] left = multiply(age, denominator);
            int[] right = multiply(baseTtl, numerator);
            for (int i = left.length - 1; i >= 0; i--) {
                if (left[i] != right[i]) {
                    return left[i] < right[i];
                }
            }
            return false;
        }

        private static void addLong(int[] digits, long value) {
            long carry = 0;
            for (int i = 0; i < digits.length; i++) {
                long sum = (long) digits[i] + (value & 0xffffL) + carry;
                digits[i] = (int) (sum & 0xffffL);
                carry = sum >>> 16;
                value >>>= 16;
            }
        }

        private static int[] multiply(long value, int[] digits) {
            int[] product = new int[9];
            for (int i = 0; i < 4; i++) {
                long part = (value >>> (16 * i)) & 0xffffL;
                long carry = 0;
                for (int j = 0; j < digits.length; j++) {
                    long sum = (long) product[i + j]
                            + part * (long) digits[j] + carry;
                    product[i + j] = (int) (sum & 0xffffL);
                    carry = sum >>> 16;
                }
                product[i + digits.length] = (int) carry;
            }
            return product;
        }
    }

    private final long baseTtl;
    private final Clock clock;
    private final Stripe[] stripes;
    private final Object metricsLock = new Object();

    // Accessed only under metricsLock.
    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private TtlState ttlState;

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
        this.ttlState = new TtlState(baseTtl, 0, 0, 0);
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (credential == null) {
            throw new NullPointerException("credential");
        }
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (credential.length() == 0) {
            throw new IllegalArgumentException("deposit credential must not be empty");
        }

        byte[] copy = payload.clone();
        int hash = spread(key.hashCode());
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

        synchronized (stripe) {
            long now = clock.now();
            int index = bucketIndex(hash, stripe.buckets.length);
            Entry previous = null;
            Entry current = stripe.buckets[index];
            while (current != null) {
                if (current.hash == hash && current.key.equals(key)) {
                    Entry replacement = new Entry(
                            key, hash, credential, copy, now, current.next);
                    if (previous == null) {
                        stripe.buckets[index] = replacement;
                    } else {
                        previous.next = replacement;
                    }
                    return;
                }
                previous = current;
                current = current.next;
            }

            if (stripe.buckets.length < MAX_BUCKETS
                    && stripe.size >= (long) stripe.buckets.length * 3 / 4) {
                grow(stripe);
                index = bucketIndex(hash, stripe.buckets.length);
            }
            Entry entry = new Entry(key, hash, credential, copy, now,
                                    stripe.buckets[index]);
            stripe.buckets[index] = entry;
            stripe.size++;
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (credential == null) {
            throw new NullPointerException("credential");
        }

        int hash = spread(key.hashCode());
        Stripe stripe = stripes[hash & (STRIPE_COUNT - 1)];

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

                boolean alive = entry != null
                        && ttlState.isAlive(entry.depositTime, now);
                boolean matches = alive && entry.credential.equals(credential);

                long nextTp = tp;
                long nextFp = fp;
                long nextFn = fn;
                long nextTn = tn;

                if (alive) {
                    if (matches) {
                        if (nextTp == Long.MAX_VALUE) {
                            throw new IllegalStateException("TP counter exhausted");
                        }
                        nextTp++;
                    } else {
                        if (nextFn == Long.MAX_VALUE) {
                            throw new IllegalStateException("FN counter exhausted");
                        }
                        nextFn++;
                    }
                } else if (credential.length() != 0) {
                    if (nextFp == Long.MAX_VALUE) {
                        throw new IllegalStateException("FP counter exhausted");
                    }
                    nextFp++;
                } else {
                    if (nextTn == Long.MAX_VALUE) {
                        throw new IllegalStateException("TN counter exhausted");
                    }
                    nextTn++;
                }

                TtlState nextState =
                        new TtlState(baseTtl, nextTp, nextFp, nextFn);

                // An entry expired under the old TTL cannot be resurrected.
                boolean stillAlive = alive
                        && nextState.isAlive(entry.depositTime, now);
                byte[] result = matches && stillAlive ? entry.payload.clone() : null;

                tp = nextTp;
                fp = nextFp;
                fn = nextFn;
                tn = nextTn;
                ttlState = nextState;

                if (entry != null && !stillAlive) {
                    if (previous == null) {
                        stripe.buckets[index] = entry.next;
                    } else {
                        previous.next = entry.next;
                    }
                    stripe.size--;
                }
                return result;
            }
        }
    }

    public void cleanup() {
        cleanupWithLocks(0);
    }

    public Metrics snapshotMetrics() {
        return snapshotWithLocks(0);
    }

    private void cleanupWithLocks(int stripeIndex) {
        if (stripeIndex < stripes.length) {
            synchronized (stripes[stripeIndex]) {
                cleanupWithLocks(stripeIndex + 1);
            }
            return;
        }

        synchronized (metricsLock) {
            long now = clock.now();
            TtlState state = ttlState;
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                for (int b = 0; b < stripe.buckets.length; b++) {
                    Entry previous = null;
                    Entry entry = stripe.buckets[b];
                    while (entry != null) {
                        Entry next = entry.next;
                        if (!state.isAlive(entry.depositTime, now)) {
                            if (previous == null) {
                                stripe.buckets[b] = next;
                            } else {
                                previous.next = next;
                            }
                            stripe.size--;
                        } else {
                            previous = entry;
                        }
                        entry = next;
                    }
                }
            }
        }
    }

    private Metrics snapshotWithLocks(int stripeIndex) {
        if (stripeIndex < stripes.length) {
            synchronized (stripes[stripeIndex]) {
                return snapshotWithLocks(stripeIndex + 1);
            }
        }

        synchronized (metricsLock) {
            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                count += stripes[i].size;
            }
            return new Metrics(tp, fp, fn, tn, ttlState.f1,
                               ttlState.effectiveTtl, count);
        }
    }

    private static int spread(int hash) {
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        hash ^= hash >>> 15;
        hash *= 0x846ca68b;
        return hash ^ (hash >>> 16);
    }

    private static int bucketIndex(int hash, int bucketCount) {
        return (hash >>> 6) & (bucketCount - 1);
    }

    private static void grow(Stripe stripe) {
        Entry[] oldBuckets = stripe.buckets;
        Entry[] newBuckets = new Entry[oldBuckets.length * 2];
        for (int i = 0; i < oldBuckets.length; i++) {
            Entry entry = oldBuckets[i];
            while (entry != null) {
                Entry next = entry.next;
                int index = bucketIndex(entry.hash, newBuckets.length);
                entry.next = newBuckets[index];
                newBuckets[index] = entry;
                entry = next;
            }
        }
        stripe.buckets = newBuckets;
    }
}
