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

    private static final class Entry {
        final String key;
        final String credential;
        final byte[] payload;
        final long depositTime;
        Entry next;

        Entry(String key, String credential, byte[] payload,
              long depositTime, Entry next) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
            this.next = next;
        }
    }

    private static final class Stripe {
        Entry head;
        long count;
    }

    private final long baseTtl;
    private final Clock clock;
    private final Stripe[] stripes;
    private final Object metricsLock = new Object();

    // Accessed only while holding metricsLock.
    private long tp;
    private long fp;
    private long fn;
    private long tn;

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
        for (int i = 0; i < STRIPE_COUNT; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        requireNonNull(key, "key");
        requireNonNull(credential, "credential");
        requireNonNull(payload, "payload");
        if (credential.length() == 0) {
            throw new IllegalArgumentException("deposit credential must not be empty");
        }

        byte[] retainedPayload = payload.clone();
        Stripe stripe = stripeFor(key);

        synchronized (stripe) {
            Entry previous = null;
            Entry current = stripe.head;
            while (current != null && !current.key.equals(key)) {
                previous = current;
                current = current.next;
            }

            if (current == null && stripe.count == Long.MAX_VALUE) {
                throw new IllegalStateException("stored-entry count exhausted");
            }

            long now = clock.now();
            Entry replacement = new Entry(
                    key, credential, retainedPayload, now,
                    current == null ? stripe.head : current.next);

            if (current == null) {
                stripe.head = replacement;
                stripe.count++;
            } else if (previous == null) {
                stripe.head = replacement;
            } else {
                previous.next = replacement;
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        requireNonNull(key, "key");
        requireNonNull(credential, "credential");

        Stripe stripe = stripeFor(key);
        synchronized (stripe) {
            Entry previous = null;
            Entry current = stripe.head;
            while (current != null && !current.key.equals(key)) {
                previous = current;
                current = current.next;
            }

            synchronized (metricsLock) {
                long now = clock.now();
                boolean alive = current != null && isAlive(current, now);
                boolean matches = alive && current.credential.equals(credential);

                // Check the selected counter before changing any state.
                if (alive) {
                    if (matches) {
                        ensureCounterAvailable(tp);
                    } else {
                        ensureCounterAvailable(fn);
                    }
                } else if (credential.length() != 0) {
                    ensureCounterAvailable(fp);
                } else {
                    ensureCounterAvailable(tn);
                }

                if (current != null && !alive) {
                    unlink(stripe, previous, current);
                    current = null;
                }

                if (alive) {
                    if (matches) {
                        tp++;
                    } else {
                        fn++;
                    }
                } else if (credential.length() != 0) {
                    fp++;
                } else {
                    tn++;
                }

                if (current != null && !isAlive(current, now)) {
                    unlink(stripe, previous, current);
                    current = null;
                }

                if (matches && current != null) {
                    return current.payload.clone();
                }
                return null;
            }
        }
    }

    public void cleanup() {
        withAllStripes(0, true);
    }

    public Metrics snapshotMetrics() {
        return withAllStripes(0, false);
    }

    /*
     * All multi-stripe operations acquire stripes in index order, then the
     * metrics lock. Single-stripe retrieval uses the same lock ordering.
     */
    private Metrics withAllStripes(int index, boolean clean) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return withAllStripes(index + 1, clean);
            }
        }

        synchronized (metricsLock) {
            if (clean) {
                long now = clock.now();
                for (int i = 0; i < stripes.length; i++) {
                    Stripe stripe = stripes[i];
                    Entry previous = null;
                    Entry current = stripe.head;
                    while (current != null) {
                        Entry next = current.next;
                        if (!isAlive(current, now)) {
                            unlink(stripe, previous, current);
                        } else {
                            previous = current;
                        }
                        current = next;
                    }
                }
                return null;
            }

            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                if (Long.MAX_VALUE - count < stripes[i].count) {
                    throw new IllegalStateException("stored-entry count exhausted");
                }
                count += stripes[i].count;
            }

            double numerator = 2.0 * tp;
            double denominator = numerator + (double) fp + (double) fn;
            double f1 = denominator == 0.0 ? 1.0 : numerator / denominator;
            return new Metrics(tp, fp, fn, tn, f1, baseTtl * f1, count);
        }
    }

    /*
     * Compare age against the exact rational TTL, avoiding both integer
     * overflow and rounding at the expiration boundary.
     */
    private boolean isAlive(Entry entry, long now) {
        long age = now - entry.depositTime;
        if (age >= baseTtl) {
            return false;
        }

        if (fp == 0 && fn == 0) {
            return true;
        }

        // age < baseTtl * 2*tp / (2*tp + fp + fn)
        // iff (baseTtl - age) * 2*tp > age * (fp + fn).
        // The shifted and summed values are unsigned 64-bit bit patterns.
        long twiceTp = tp << 1;
        long errors = fp + fn;
        return compareUnsignedProducts(baseTtl - age, twiceTp, age, errors) > 0;
    }

    private static int compareUnsignedProducts(long a, long b, long c, long d) {
        long[] left = multiplyUnsigned(a, b);
        long[] right = multiplyUnsigned(c, d);
        for (int i = left.length - 1; i >= 0; i--) {
            if (left[i] < right[i]) {
                return -1;
            }
            if (left[i] > right[i]) {
                return 1;
            }
        }
        return 0;
    }

    // Returns eight little-endian base-65536 digits of the unsigned product.
    private static long[] multiplyUnsigned(long a, long b) {
        long[] result = new long[8];
        for (int i = 0; i < 4; i++) {
            long ai = (a >>> (i * 16)) & 0xffffL;
            long carry = 0;
            for (int j = 0; j < 4; j++) {
                long bj = (b >>> (j * 16)) & 0xffffL;
                long value = result[i + j] + ai * bj + carry;
                result[i + j] = value & 0xffffL;
                carry = value >>> 16;
            }
            result[i + 4] = carry;
        }
        return result;
    }

    private Stripe stripeFor(String key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static void unlink(Stripe stripe, Entry previous, Entry current) {
        if (previous == null) {
            stripe.head = current.next;
        } else {
            previous.next = current.next;
        }
        stripe.count--;
    }

    private static void ensureCounterAvailable(long counter) {
        if (counter == Long.MAX_VALUE) {
            throw new IllegalStateException("retrieval counter exhausted");
        }
    }

    private static void requireNonNull(Object value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
    }
}
