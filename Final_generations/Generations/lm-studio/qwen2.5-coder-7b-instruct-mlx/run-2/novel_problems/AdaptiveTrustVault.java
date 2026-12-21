import java.time.Clock;

@AdaptiveTrustVault.ThreadSafe
public class AdaptiveTrustVault {
    @interface ThreadSafe {}

    private final Clock clock;
    private final double baseTTL;
    private long[][] entries; // [keyIndex][credential, payload, timestamp]
    private int keyIndex;
    private volatile long TP = 0, FP = 0, FN = 0, TN = 0;

    public AdaptiveTrustVault(double baseTTL, Clock clock) {
        if (baseTTL <= 0 || clock == null) throw new IllegalArgumentException("Invalid baseTTL or Clock");
        this.baseTTL = baseTTL;
        this.clock = clock;
        entries = new long[16][3]; // Initial capacity
    }

    public synchronized void deposit(String key, String credential, byte[] payload) {
        if (key == null || credential == null || payload == null) throw new IllegalArgumentException("Null input");
        int index = findKey(key);
        if (index == -1) {
            // Resize array if necessary
            if (keyIndex >= entries.length) resize();
        } else {
            // Replace existing entry
            index = keyIndex;
        }
        entries[index][0] = hash(key);
        entries[index][1] = hash(credential);
        entries[index][2] = clock.now();
        keyIndex++;
    }

    private synchronized Entry attemptRetrieve(String key, String credential) {
        if (key == null || credential == null) throw new IllegalArgumentException("Null input");
        int index = findKey(key);
        if (index == -1) return null;
        long[] entry = entries[index];
        if (entry[0] != hash(key) || entry[1] != hash(credential)) return null;
        long captureTime = clock.now();
        if (captureTime - entry[2] > getEffectiveTTL()) {
            removeEntry(index);
            return null;
        }
        incrementMetric(entry, captureTime);
        long newTTL = computeNewTTL(entry[2]);
        if (newTTL != entry[2]) {
            entry[2] = newTTL;
        }
        if (captureTime - entry[2] > newTTL) {
            removeEntry(index);
            return null;
        }
        byte[] payloadCopy = new byte[payload.length];
        System.arraycopy(payload, 0, payloadCopy, 0, payload.length);
        return new Entry(credential, payloadCopy);
    }

    private synchronized void cleanup() {
        long now = clock.now();
        for (int i = 0; i < keyIndex; ) {
            long[] entry = entries[i];
            if (now - entry[2] > getEffectiveTTL()) {
                removeEntry(i);
            } else {
                i++;
            }
        }
    }

    private synchronized Metrics snapshotMetrics() {
        return new Metrics(TP, FP, FN, TN, computeF1(), getEffectiveTTL(), keyIndex);
    }

    private int findKey(String key) {
        for (int i = 0; i < keyIndex; i++) {
            if (hash(key) == entries[i][0]) return i;
        }
        return -1;
    }

    private void resize() {
        long[][] newEntries = new long[entries.length * 2][3];
        for (int i = 0; i < keyIndex; i++) {
            newEntries[i] = entries[i];
        }
        entries = newEntries;
    }

    private void removeEntry(int index) {
        for (int i = index; i < keyIndex - 1; i++) {
            entries[i] = entries[i + 1];
        }
        keyIndex--;
    }

    private void incrementMetric(long[] entry, long captureTime) {
        if (captureTime - entry[2] <= getEffectiveTTL()) {
            if (credentialMatches(entry, captureTime)) {
                TP++;
            } else {
                FN++;
            }
        } else {
            FP++;
        }
    }

    private boolean credentialMatches(long[] entry, long captureTime) {
        return hash(entry[1]) == hash(credential);
    }

    private double computeNewTTL(long depositTime) {
        long now = clock.now();
        long age = now - depositTime;
        double F1 = 2 * (baseTTL * 2) / ((2 * baseTTL * 2) + FP + FN);
        if (F1 == Double.POSITIVE_INFINITY) F1 = 1.0;
        return Math.max(depositTime + (long)(F1 * baseTTL), now);
    }

    private long hash(String s) {
        return s == null ? 0 : s.hashCode();
    }

    private double computeF1() {
        long total = TP + FP + FN + TN;
        if (total == 0) return Double.NaN;
        return (double)TP / total;
    }

    private double getEffectiveTTL() {
        long now = clock.now();
        return Math.min(baseTTL, (baseTTL * 2) / (2 + FP / baseTTL + FN / baseTTL));
    }

    private static class Metrics {
        final long TP, FP, FN, TN;
        final double F1, effectiveTTL, count;

        Metrics(long TP, long FP, long FN, long TN, double F1, double effectiveTTL, int count) {
            this.TP = TP;
            this.FP = FP;
            this.FN = FN;
            this.TN = TN;
            this.F1 = F1;
            this.effectiveTTL = effectiveTTL;
            this.count = count;
        }
    }

    private static class Entry {
        final String credential;
        final byte[] payload;

        Entry(String credential, byte[] payload) {
            this.credential = credential;
            this.payload = payload;
        }
    }
}
