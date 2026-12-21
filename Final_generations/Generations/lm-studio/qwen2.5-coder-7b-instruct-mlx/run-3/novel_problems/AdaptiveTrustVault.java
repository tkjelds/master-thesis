@AdaptiveTrustVault.ThreadSafe
public class AdaptiveTrustVault {
    @interface ThreadSafe {}

    private final long baseTTL;
    private final Clock clock;
    private final Object lock = new Object();
    private volatile long tp, fp, fn, tn;
    private volatile double f1 = 1.0;
    private final Entry[] entries;

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0 || clock == null) {
            throw new IllegalArgumentException("Invalid base TTL or clock");
        }
        this.baseTTL = baseTTL;
        this.clock = clock;
        entries = new Entry[1024]; // Initial capacity
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) {
            throw new IllegalArgumentException("Null input not allowed");
        }
        synchronized (lock) {
            int hash = Math.abs(key.hashCode()) % entries.length;
            Entry e = new Entry(credential, payload, clock.now());
            entries[hash] = e;
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) {
            throw new IllegalArgumentException("Null input not allowed");
        }
        synchronized (lock) {
            int hash = Math.abs(key.hashCode()) % entries.length;
            Entry e = entries[hash];
            if (e == null) {
                fn++;
                return null;
            }
            long captureTime = clock.now();
            if (captureTime - e.depositTime >= calculateTTL()) {
                removeEntry(hash);
                fn++;
                return null;
            }
            if (!e.credential.equals(credential)) {
                fp++;
                return null;
            }
            tn++;
            removeEntry(hash);
            return e.payload.clone();
        }
    }

    public void cleanup() {
        long captures = clock.now();
        synchronized (lock) {
            for (int i = 0; i < entries.length; i++) {
                Entry e = entries[i];
                if (e != null && (captures - e.depositTime >= calculateTTL())) {
                    removeEntry(i);
                }
            }
        }
    }

    public Metrics snapshotMetrics() {
        return new Metrics(tp, fp, fn, tn, f1, calculateTTL(), countEntries());
    }

    private double calculateTTL() {
        long now = clock.now();
        return baseTTL * f1;
    }

    private void removeEntry(int index) {
        entries[index] = null;
        tp++;
    }

    private int countEntries() {
        int count = 0;
        for (Entry e : entries) {
            if (e != null) {
                count++;
            }
        }
        return count;
    }

    private static class Entry {
        final String credential;
        final byte[] payload;
        final long depositTime;

        Entry(String credential, byte[] payload, long depositTime) {
            this.credential = credential;
            this.payload = payload.clone();
            this.depositTime = depositTime;
        }
    }

    public static class Metrics {
        private final long tp, fp, fn, tn;
        private final double f1, ttl, count;

        Metrics(long tp, long fp, long fn, long tn, double f1, double ttl, int count) {
            this.tp = tp;
            this.fp = fp;
            this.fn = fn;
            this.tn = tn;
            this.f1 = f1;
            this.ttl = ttl;
            this.count = count;
        }

        public long getTp() { return tp; }
        public long getFp() { return fp; }
        public long getFn() { return fn; }
        public long getTn() { return tn; }
        public double getF1() { return f1; }
        public double getTtl() { return ttl; }
        public int getCount() { return count; }
    }

    public interface Clock {
        long now();
    }
}
