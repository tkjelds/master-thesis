@AdaptiveTrustVault.ThreadSafe
public class AdaptiveTrustVault {
    @interface ThreadSafe {}

    private final long baseTTL;
    private final Clock clock;
    private volatile Metrics metrics = new Metrics();
    private final Object lock = new Object[0];

    public AdaptiveTrustVault(long baseTTL, Clock clock) {
        if (baseTTL <= 0 || clock == null) throw new IllegalArgumentException("Invalid input");
        this.baseTTL = baseTTL;
        this.clock = clock;
    }

    public void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) throw new IllegalArgumentException("Invalid input");
        byte[] copiedPayload = payload.clone();
        synchronized (lock) {
            metrics = new Metrics(); // Reset metrics on deposit
            entries.put(key, new Entry(credential, copiedPayload, clock.now()));
        }
    }

    public byte[] attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) throw new IllegalArgumentException("Invalid input");
        long now = clock.now();
        Entry entry;
        synchronized (lock) {
            entry = entries.get(key);
            if (entry == null || !credential.equals(entry.credential)) {
                return null;
            }
            if (now - entry.depositTime < metrics.effectiveTTL) {
                updateMetrics(now, 1);
                return entry.payload.clone(); // Return a copy
            }
        }
        updateMetrics(now, 0); // Increment FP
        return null;
    }

    public void cleanup() {
        long capturedTime = clock.now();
        synchronized (lock) {
            entries.entrySet().removeIf(entry -> entry.getValue().depositTime + metrics.effectiveTTL < capturedTime);
        }
    }

    public Metrics snapshotMetrics() {
        synchronized (lock) {
            return new Metrics(metrics);
        }
    }

    private void updateMetrics(long now, int value) {
        metrics = new Metrics(metrics);
        if (value == 0) {
            metrics.FP++;
        } else {
            metrics.TP++;
            long newTTL = calculateEffectiveTTL(metrics.TP, metrics.FN);
            if (newTTL != metrics.effectiveTTL) {
                metrics.effectiveTTL = newTTL;
            }
        }
    }

    private long calculateEffectiveTTL(long TP, long FN) {
        long denominator = 2 * metrics.TP + metrics.FN;
        return denominator == 0 ? 1 : baseTTL * (2 * metrics.TP / denominator);
    }

    private static class Metrics {
        long TP = 0, FP = 0, FN = 0, TN = 0;
        long effectiveTTL;

        Metrics() {
            this.effectiveTTL = baseTTL;
        }

        Metrics(Metrics other) {
            TP = other.TP;
            FP = other.FN;
            FN = other.FN;
            effectiveTTL = other.effectiveTTL;
        }
    }

    private static class Entry {
        final String credential;
        final byte[] payload;
        final long depositTime;

        Entry(String credential, byte[] payload, long depositTime) {
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
        }
    }

    private static class Clock {
        long now() {
            return System.nanoTime(); // Replace with actual clock implementation
        }
    }

    private static class Metrics {
        long TP = 0, FP = 0, FN = 0, TN = 0;
        long effectiveTTL;

        Metrics() {
            this.effectiveTTL = baseTTL;
        }

        Metrics(Metrics other) {
            TP = other.TP;
            FP = other.FN;
            FN = other.FN;
            effectiveTTL = other.effectiveTTL;
        }
    }

    private static class Entry {
        final String credential;
        final byte[] payload;
        final long depositTime;

        Entry(String credential, byte[] payload, long depositTime) {
            this.credential = credential;
            this.payload = payload;
            this.depositTime = depositTime;
        }
    }

    private static class Clock {
        long now() {
            return System.nanoTime(); // Replace with actual clock implementation
        }
    }
}
