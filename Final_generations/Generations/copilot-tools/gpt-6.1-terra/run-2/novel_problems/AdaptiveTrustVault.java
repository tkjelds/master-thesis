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
    private static final int DIGIT_BITS = 15;
    private static final int DIGIT_MASK = (1 << DIGIT_BITS) - 1;

    private static final class Entry {
        final String key;
        String credential;
        byte[] payload;
        long depositTime;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositTime, Entry next) {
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
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (credential == null) {
            throw new NullPointerException("credential");
        }
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (credential.isEmpty()) {
            throw new IllegalArgumentException("credential must not be empty");
        }

        byte[] copy = payload.clone();
        Stripe stripe = stripeFor(key);
        synchronized (stripe) {
            Entry entry = stripe.head;
            while (entry != null && !entry.key.equals(key)) {
                entry = entry.next;
            }
            if (entry == null && stripe.count == Long.MAX_VALUE) {
                throw new ArithmeticException("entry count exhausted");
            }
            long now = clock.now();
            if (entry == null) {
                stripe.head = new Entry(key, credential, copy, now, stripe.head);
                stripe.count++;
            } else {
                entry.credential = credential;
                entry.payload = copy;
                entry.depositTime = now;
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (credential == null) {
            throw new NullPointerException("credential");
        }

        Stripe stripe = stripeFor(key);
        synchronized (stripe) {
            Entry previous = null;
            Entry entry = stripe.head;
            while (entry != null && !entry.key.equals(key)) {
                previous = entry;
                entry = entry.next;
            }

            synchronized (metricsLock) {
                long now = clock.now();
                boolean alive = entry != null && isAlive(entry, now);
                boolean matches = alive && entry.credential.equals(credential);

                if (alive) {
                    if (matches) {
                        if (tp == Long.MAX_VALUE) {
                            throw new ArithmeticException("TP counter exhausted");
                        }
                    } else if (fn == Long.MAX_VALUE) {
                        throw new ArithmeticException("FN counter exhausted");
                    }
                } else if (credential.isEmpty()) {
                    if (tn == Long.MAX_VALUE) {
                        throw new ArithmeticException("TN counter exhausted");
                    }
                } else if (fp == Long.MAX_VALUE) {
                    throw new ArithmeticException("FP counter exhausted");
                }

                if (!alive && entry != null) {
                    remove(stripe, previous, entry);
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

                if (alive) {
                    if (!isAlive(entry, now)) {
                        remove(stripe, previous, entry);
                        return null;
                    }
                    if (matches) {
                        return entry.payload.clone();
                    }
                }
                return null;
            }
        }
    }

    public void cleanup() {
        withAllStripesForCleanup(0);
    }

    public Metrics snapshotMetrics() {
        return withAllStripesForSnapshot(0);
    }

    private Stripe stripeFor(String key) {
        int hash = key.hashCode();
        hash ^= hash >>> 16;
        return stripes[hash & (STRIPE_COUNT - 1)];
    }

    private void withAllStripesForCleanup(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                withAllStripesForCleanup(index + 1);
            }
            return;
        }

        synchronized (metricsLock) {
            long now = clock.now();
            for (int i = 0; i < stripes.length; i++) {
                Stripe stripe = stripes[i];
                Entry previous = null;
                Entry entry = stripe.head;
                while (entry != null) {
                    Entry next = entry.next;
                    if (!isAlive(entry, now)) {
                        remove(stripe, previous, entry);
                    } else {
                        previous = entry;
                    }
                    entry = next;
                }
            }
        }
    }

    private Metrics withAllStripesForSnapshot(int index) {
        if (index < stripes.length) {
            synchronized (stripes[index]) {
                return withAllStripesForSnapshot(index + 1);
            }
        }

        synchronized (metricsLock) {
            long count = 0;
            for (int i = 0; i < stripes.length; i++) {
                if (Long.MAX_VALUE - count < stripes[i].count) {
                    throw new ArithmeticException("entry count exhausted");
                }
                count += stripes[i].count;
            }
            double score = f1();
            return new Metrics(tp, fp, fn, tn, score, baseTTL * score, count);
        }
    }

    private static void remove(Stripe stripe, Entry previous, Entry entry) {
        if (previous == null) {
            stripe.head = entry.next;
        } else {
            previous.next = entry.next;
        }
        stripe.count--;
    }

    private double f1() {
        if (tp == 0 && fp == 0 && fn == 0) {
            return 1.0;
        }
        double numerator = 2.0 * tp;
        return numerator / (numerator + (double) fp + (double) fn);
    }

    private boolean isAlive(Entry entry, long now) {
        long age = now - entry.depositTime;
        if (age >= baseTTL) {
            return false;
        }
        if (fp == 0 && fn == 0) {
            return true;
        }
        if (tp == 0) {
            return false;
        }

        // Compare age * (2*TP + FP + FN) with baseTTL * 2*TP exactly.
        int[] denominator = new int[5];
        int[] numerator = new int[5];
        addDigits(numerator, tp);
        addDigits(numerator, tp);
        addDigits(denominator, tp);
        addDigits(denominator, tp);
        addDigits(denominator, fp);
        addDigits(denominator, fn);

        long[] left = multiply(digits(age), denominator);
        long[] right = multiply(digits(baseTTL), numerator);
        for (int i = left.length - 1; i >= 0; i--) {
            if (left[i] != right[i]) {
                return left[i] < right[i];
            }
        }
        return false;
    }

    private static int[] digits(long value) {
        int[] result = new int[5];
        for (int i = 0; i < result.length; i++) {
            result[i] = (int) (value & DIGIT_MASK);
            value >>>= DIGIT_BITS;
        }
        return result;
    }

    private static void addDigits(int[] target, long value) {
        long carry = 0;
        for (int i = 0; i < target.length; i++) {
            long sum = target[i] + (value & DIGIT_MASK) + carry;
            target[i] = (int) (sum & DIGIT_MASK);
            carry = sum >>> DIGIT_BITS;
            value >>>= DIGIT_BITS;
        }
    }

    private static long[] multiply(int[] a, int[] b) {
        long[] result = new long[10];
        for (int i = 0; i < a.length; i++) {
            for (int j = 0; j < b.length; j++) {
                result[i + j] += (long) a[i] * b[j];
            }
        }
        for (int i = 0; i < result.length - 1; i++) {
            result[i + 1] += result[i] >>> DIGIT_BITS;
            result[i] &= DIGIT_MASK;
        }
        return result;
    }
}
