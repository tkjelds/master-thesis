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
        public final double effectiveTTL;
        public final long storedEntryCount;

        private Metrics(long tp, long fp, long fn, long tn,
                        double f1, double effectiveTTL, long storedEntryCount) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.effectiveTTL = effectiveTTL;
            this.storedEntryCount = storedEntryCount;
        }
    }

    private static final int STRIPE_COUNT = 64;
    private static final int LIMB_MASK = 0xffff;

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

    private final long baseTTL;
    private final Clock clock;
    private final Stripe[] stripes = new Stripe[STRIPE_COUNT];
    private final Object metricsLock = new Object();

    private long tp;
    private long fp;
    private long fn;
    private long tn;

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0) {
            throw new IllegalArgumentException("baseTTL must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTTL = baseTTL;
        this.clock = clock;
        for (int i = 0; i < stripes.length; i++) {
            stripes[i] = new Stripe();
        }
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new NullPointerException("deposit arguments must not be null");
        }
        if (credential.isEmpty()) {
            throw new IllegalArgumentException("deposit credential must not be empty");
        }

        byte[] copy = payload.clone();
        Stripe stripe = stripeFor(key);
        synchronized (stripe) {
            Entry previous = null;
            Entry current = stripe.head;
            while (current != null && !current.key.equals(key)) {
                previous = current;
                current = current.next;
            }

            long now = clock.now();
            if (current == null) {
                stripe.head = new Entry(key, credential, copy, now, stripe.head);
                stripe.count++;
            } else {
                Entry replacement = new Entry(key, credential, copy, now, current.next);
                if (previous == null) {
                    stripe.head = replacement;
                } else {
                    previous.next = replacement;
                }
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new NullPointerException("retrieval arguments must not be null");
        }

        Stripe stripe = stripeFor(key);
        synchronized (metricsLock) {
            synchronized (stripe) {
                long now = clock.now();
                Entry previous = null;
                Entry entry = stripe.head;
                while (entry != null && !entry.key.equals(key)) {
                    previous = entry;
                    entry = entry.next;
                }

                boolean alive = entry != null && isAlive(entry, now);
                boolean matched = alive && entry.credential.equals(credential);

                if (matched) {
                    ensureAvailable(tp);
                    tp++;
                } else if (alive) {
                    ensureAvailable(fn);
                    fn++;
                } else if (!credential.isEmpty()) {
                    ensureAvailable(fp);
                    fp++;
                } else {
                    ensureAvailable(tn);
                    tn++;
                }

                boolean stillAlive = alive && isAlive(entry, now);
                if (entry != null && !stillAlive) {
                    if (previous == null) {
                        stripe.head = entry.next;
                    } else {
                        previous.next = entry.next;
                    }
                    stripe.count--;
                }

                return matched && stillAlive ? entry.payload.clone() : null;
            }
        }
    }

    public void cleanup() {
        synchronized (metricsLock) {
            withAllStripes(0, true);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return withAllStripes(0, false);
        }
    }

    private Stripe stripeFor(String key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private static void ensureAvailable(long counter) {
        if (counter == Long.MAX_VALUE) {
            throw new IllegalStateException("metric counter exhausted");
        }
    }

    private Metrics withAllStripes(int index, boolean clean) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return withAllStripes(index + 1, clean);
            }
        }

        if (clean) {
            long now = clock.now();
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                Entry previous = null;
                Entry entry = stripe.head;
                while (entry != null) {
                    if (!isAlive(entry, now)) {
                        if (previous == null) {
                            stripe.head = entry.next;
                        } else {
                            previous.next = entry.next;
                        }
                        stripe.count--;
                    } else {
                        previous = entry;
                    }
                    entry = entry.next;
                }
            }
            return null;
        }

        long count = 0;
        for (int i = 0; i < stripes.length; i++) {
            count += stripes[i].count;
        }
        double numerator = 2.0 * tp;
        double denominator = numerator + (double) fp + (double) fn;
        double f1 = denominator == 0.0 ? 1.0 : numerator / denominator;
        return new Metrics(tp, fp, fn, tn, f1, (double) baseTTL * f1, count);
    }

    private boolean isAlive(Entry entry, long now) {
        long age = now - entry.depositTime;
        if (tp == 0 && fp == 0 && fn == 0) {
            return age < baseTTL;
        }
        if (tp == 0) {
            return false;
        }

        // Compare age * (2*TP + FP + FN) with baseTTL * 2*TP exactly.
        int[] numerator = new int[5];
        addLong(numerator, tp);
        addLong(numerator, tp);

        int[] denominator = new int[5];
        addLong(denominator, tp);
        addLong(denominator, tp);
        addLong(denominator, fp);
        addLong(denominator, fn);

        int[] left = multiply(age, denominator);
        int[] right = multiply(baseTTL, numerator);
        for (int i = left.length - 1; i >= 0; i--) {
            if (left[i] != right[i]) {
                return left[i] < right[i];
            }
        }
        return false;
    }

    private static void addLong(int[] limbs, long value) {
        long carry = 0;
        for (int i = 0; i < limbs.length; i++) {
            long part = i < 4 ? (value >>> (i * 16)) & LIMB_MASK : 0;
            long sum = limbs[i] + part + carry;
            limbs[i] = (int) (sum & LIMB_MASK);
            carry = sum >>> 16;
        }
    }

    private static int[] multiply(long value, int[] limbs) {
        int[] result = new int[9];
        for (int i = 0; i < 4; i++) {
            long part = (value >>> (i * 16)) & LIMB_MASK;
            long carry = 0;
            for (int j = 0; j < limbs.length; j++) {
                long product = result[i + j] + part * limbs[j] + carry;
                result[i + j] = (int) (product & LIMB_MASK);
                carry = product >>> 16;
            }
            result[i + limbs.length] = (int) carry;
        }
        return result;
    }
}
