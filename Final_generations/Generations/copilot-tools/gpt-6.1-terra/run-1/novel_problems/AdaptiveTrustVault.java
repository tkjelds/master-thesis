@AdaptiveTrustVault.ThreadSafe
public final class AdaptiveTrustVault {
    @interface ThreadSafe {}

    public interface Clock {
        long now();
    }

    public static final class Metrics {
        public final long truePositives;
        public final long falsePositives;
        public final long falseNegatives;
        public final long trueNegatives;
        public final double f1;
        public final double effectiveTTL;
        public final long storedEntryCount;

        private Metrics(long tp, long fp, long fn, long tn,
                        double f1, double ttl, long count) {
            this.truePositives = tp;
            this.falsePositives = fp;
            this.falseNegatives = fn;
            this.trueNegatives = tn;
            this.f1 = f1;
            this.effectiveTTL = ttl;
            this.storedEntryCount = count;
        }
    }

    private static final int SHARD_COUNT = 64;

    private static final class Entry {
        final String key;
        final String credential;
        final byte[] payload;
        final long depositedAt;
        Entry next;

        Entry(String key, String credential, byte[] payload, long depositedAt,
              Entry next) {
            this.key = key;
            this.credential = credential;
            this.payload = payload;
            this.depositedAt = depositedAt;
            this.next = next;
        }
    }

    private static final class Shard {
        Entry head;
        long count;
    }

    // Five base-2^16 digits hold 2*TP + FP + FN without overflow.
    private static final class Ratio {
        final int[] numerator;
        final int[] denominator;
        final double f1;
        final double ttl;

        Ratio(long tp, long fp, long fn, long baseTTL) {
            numerator = new int[5];
            denominator = new int[5];
            if (tp == 0 && fp == 0 && fn == 0) {
                numerator[0] = 1;
                denominator[0] = 1;
                f1 = 1.0;
            } else {
                int[] tpDigits = digits(tp);
                add(numerator, tpDigits, tpDigits);
                add(denominator, numerator, digits(fp));
                add(denominator, denominator, digits(fn));
                double twiceTP = 2.0 * tp;
                f1 = twiceTP / (twiceTP + (double) fp + (double) fn);
            }
            ttl = baseTTL * f1;
        }
    }

    private final long baseTTL;
    private final Clock clock;
    private final Object metricsLock = new Object();
    private final Shard[] shards = new Shard[SHARD_COUNT];
    private long tp;
    private long fp;
    private long fn;
    private long tn;
    private Ratio ratio;

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0) {
            throw new IllegalArgumentException("baseTTL must be positive");
        }
        if (clock == null) {
            throw new NullPointerException("clock");
        }
        this.baseTTL = baseTTL;
        this.clock = clock;
        for (int i = 0; i < shards.length; i++) {
            shards[i] = new Shard();
        }
        ratio = new Ratio(0, 0, 0, baseTTL);
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new NullPointerException();
        }
        if (credential.isEmpty()) {
            throw new IllegalArgumentException("deposit credential must not be empty");
        }
        byte[] copy = payload.clone();
        Shard shard = shardFor(key);
        synchronized (shard) {
            long now = clock.now();
            Entry previous = null;
            Entry entry = shard.head;
            while (entry != null && !entry.key.equals(key)) {
                previous = entry;
                entry = entry.next;
            }
            if (entry == null) {
                if (shard.count == Long.MAX_VALUE) {
                    throw new IllegalStateException("entry count exhausted");
                }
                shard.head = new Entry(key, credential, copy, now, shard.head);
                shard.count++;
            } else {
                Entry replacement = new Entry(key, credential, copy, now, entry.next);
                if (previous == null) {
                    shard.head = replacement;
                } else {
                    previous.next = replacement;
                }
            }
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new NullPointerException();
        }
        Shard shard = shardFor(key);
        synchronized (metricsLock) {
            synchronized (shard) {
                long now = clock.now();
                Entry previous = null;
                Entry entry = shard.head;
                while (entry != null && !entry.key.equals(key)) {
                    previous = entry;
                    entry = entry.next;
                }
                boolean alive = entry != null && isAlive(entry, now, ratio);
                boolean matches = alive && entry.credential.equals(credential);
                long nextTP = tp;
                long nextFP = fp;
                long nextFN = fn;
                long nextTN = tn;
                if (matches) {
                    nextTP = increment(tp);
                } else if (alive) {
                    nextFN = increment(fn);
                } else if (!credential.isEmpty()) {
                    nextFP = increment(fp);
                } else {
                    nextTN = increment(tn);
                }
                Ratio nextRatio = new Ratio(nextTP, nextFP, nextFN, baseTTL);
                tp = nextTP;
                fp = nextFP;
                fn = nextFN;
                tn = nextTN;
                ratio = nextRatio;

                boolean stillAlive = alive && isAlive(entry, now, nextRatio);
                if (entry != null && !stillAlive) {
                    if (previous == null) {
                        shard.head = entry.next;
                    } else {
                        previous.next = entry.next;
                    }
                    shard.count--;
                }
                return matches && stillAlive ? entry.payload.clone() : null;
            }
        }
    }

    public void cleanup() {
        synchronized (metricsLock) {
            cleanupWithLocks(0);
        }
    }

    private void cleanupWithLocks(int index) {
        if (index < shards.length) {
            synchronized (shards[index]) {
                cleanupWithLocks(index + 1);
            }
            return;
        }
        long now = clock.now();
        Ratio current = ratio;
        for (int i = 0; i < shards.length; i++) {
            Shard shard = shards[i];
            Entry previous = null;
            Entry entry = shard.head;
            while (entry != null) {
                Entry next = entry.next;
                if (!isAlive(entry, now, current)) {
                    if (previous == null) {
                        shard.head = next;
                    } else {
                        previous.next = next;
                    }
                    shard.count--;
                } else {
                    previous = entry;
                }
                entry = next;
            }
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (metricsLock) {
            return snapshotWithLocks(0);
        }
    }

    private Metrics snapshotWithLocks(int index) {
        if (index < shards.length) {
            synchronized (shards[index]) {
                return snapshotWithLocks(index + 1);
            }
        }
        long count = 0;
        for (int i = 0; i < shards.length; i++) {
            if (Long.MAX_VALUE - count < shards[i].count) {
                throw new IllegalStateException("entry count exhausted");
            }
            count += shards[i].count;
        }
        return new Metrics(tp, fp, fn, tn, ratio.f1, ratio.ttl, count);
    }

    private Shard shardFor(String key) {
        return shards[key.hashCode() & (SHARD_COUNT - 1)];
    }

    private static long increment(long value) {
        if (value == Long.MAX_VALUE) {
            throw new IllegalStateException("metric counter exhausted");
        }
        return value + 1;
    }

    private boolean isAlive(Entry entry, long now, Ratio current) {
        long age = now - entry.depositedAt;
        // Compare age * denominator with baseTTL * numerator exactly.
        int[] left = multiply(age, current.denominator);
        int[] right = multiply(baseTTL, current.numerator);
        for (int i = left.length - 1; i >= 0; i--) {
            if (left[i] != right[i]) {
                return left[i] < right[i];
            }
        }
        return false;
    }

    private static int[] digits(long value) {
        int[] result = new int[5];
        for (int i = 0; i < 4; i++) {
            result[i] = (int) (value & 0xffffL);
            value >>>= 16;
        }
        return result;
    }

    private static void add(int[] result, int[] a, int[] b) {
        int carry = 0;
        for (int i = 0; i < result.length; i++) {
            int sum = a[i] + b[i] + carry;
            result[i] = sum & 0xffff;
            carry = sum >>> 16;
        }
    }

    private static int[] multiply(long value, int[] digits) {
        int[] result = new int[9];
        for (int i = 0; i < 4; i++) {
            long word = value & 0xffffL;
            value >>>= 16;
            long carry = 0;
            for (int j = 0; j < digits.length; j++) {
                long product = result[i + j] + word * digits[j] + carry;
                result[i + j] = (int) (product & 0xffffL);
                carry = product >>> 16;
            }
            result[i + digits.length] = (int) carry;
        }
        return result;
    }
}
