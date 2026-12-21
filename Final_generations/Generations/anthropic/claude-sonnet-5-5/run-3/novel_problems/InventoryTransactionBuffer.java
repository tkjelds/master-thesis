@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    public static final class Snapshot {
        private final long[] committed;
        private final long[] projected;
        private final boolean staged;
        private final String owner;
        private final long generation;
        private final long[] delta;
        private final String[] tags;

        private Snapshot(long[] committed, long[] projected, boolean staged,
                         String owner, long generation, long[] delta, String[] tags) {
            this.committed = committed;
            this.projected = projected;
            this.staged = staged;
            this.owner = owner;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
        }

        public long[] committed() { return committed.clone(); }
        public long[] projected() { return projected.clone(); }
        public boolean hasStaged() { return staged; }
        /** Owner of the staged operation, or null if none. */
        public String stagedOwner() { return owner; }
        /** Generation of the staged operation, or 0 if none. */
        public long stagedGeneration() { return generation; }
        /** Copy of staged delta (all zeros if none). */
        public long[] stagedDelta() { return delta.clone(); }
        /** Copy of staged tags (empty if none). */
        public String[] stagedTags() { return tags.clone(); }
    }

    private final Object lock = new Object();
    private final int products;
    private final long[] committed;

    private boolean hasStaged = false;
    private String stagedOwner = null;
    private long stagedGeneration = 0L;
    private long[] stagedDelta = null;
    private String[] stagedTags = null;
    private long lastGeneration = 0L;

    public InventoryTransactionBuffer(long[] initial) {
        if (initial == null) {
            throw new IllegalArgumentException("initial is null");
        }
        if (initial.length == 0) {
            throw new IllegalArgumentException("initial is empty");
        }
        long[] copy = initial.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] < 0) {
                throw new IllegalArgumentException("negative quantity at " + i);
            }
        }
        this.committed = copy;
        this.products = copy.length;
    }

    private static void checkOwner(String ownerId) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("invalid owner");
        }
    }

    private static String[] checkAndCopyTags(String[] tags, String what) {
        if (tags == null) {
            throw new IllegalArgumentException(what + " is null");
        }
        String[] copy = tags.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null || copy[i].isEmpty()) {
                throw new IllegalArgumentException(what + " contains null/empty tag");
            }
        }
        return copy;
    }

    private static String[] dedupe(String[] in) {
        String[] tmp = new String[in.length];
        int n = 0;
        for (int i = 0; i < in.length; i++) {
            boolean dup = false;
            for (int j = 0; j < n; j++) {
                if (tmp[j].equals(in[i])) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                tmp[n++] = in[i];
            }
        }
        String[] out = new String[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    private static boolean contains(String[] set, String tag) {
        for (int i = 0; i < set.length; i++) {
            if (set[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || delta == null || tags == null) {
            throw new IllegalArgumentException("null argument");
        }
        checkOwner(ownerId);
        if (delta.length != products) {
            throw new IllegalArgumentException("delta length mismatch");
        }
        long[] deltaCopy = delta.clone();
        String[] tagCopy = dedupe(checkAndCopyTags(tags, "tags"));

        synchronized (lock) {
            for (int i = 0; i < products; i++) {
                long c = committed[i];
                long d = deltaCopy[i];
                if (d < 0) {
                    if (c + d < 0) {
                        throw new IllegalArgumentException("projected quantity below zero at " + i);
                    }
                } else if (c > Long.MAX_VALUE - d) {
                    throw new IllegalArgumentException("projected quantity overflow at " + i);
                }
            }
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("generation counter exhausted");
            }
            long gen = ++lastGeneration;
            hasStaged = true;
            stagedOwner = ownerId;
            stagedGeneration = gen;
            stagedDelta = deltaCopy;
            stagedTags = tagCopy;
            return gen;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        checkOwner(ownerId);
        if (generation <= 0) {
            throw new IllegalArgumentException("nonpositive generation");
        }
        String[] req = checkAndCopyTags(required, "required");
        String[] forb = checkAndCopyTags(forbidden, "forbidden");

        synchronized (lock) {
            if (!hasStaged || stagedGeneration != generation || !stagedOwner.equals(ownerId)) {
                return false;
            }
            for (int i = 0; i < req.length; i++) {
                if (!contains(stagedTags, req[i])) {
                    return false;
                }
            }
            for (int i = 0; i < forb.length; i++) {
                if (contains(stagedTags, forb[i])) {
                    return false;
                }
            }
            for (int i = 0; i < products; i++) {
                committed[i] += stagedDelta[i];
            }
            clearSlot();
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        checkOwner(ownerId);
        if (generation <= 0) {
            throw new IllegalArgumentException("nonpositive generation");
        }
        synchronized (lock) {
            if (!hasStaged || stagedGeneration != generation || !stagedOwner.equals(ownerId)) {
                return false;
            }
            clearSlot();
            return true;
        }
    }

    // must be called while holding lock
    private void clearSlot() {
        hasStaged = false;
        stagedOwner = null;
        stagedGeneration = 0L;
        stagedDelta = null;
        stagedTags = null;
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] c = committed.clone();
            long[] p = committed.clone();
            long[] d = new long[products];
            String[] t = new String[0];
            if (hasStaged) {
                for (int i = 0; i < products; i++) {
                    d[i] = stagedDelta[i];
                    p[i] = c[i] + d[i];
                }
                t = stagedTags.clone();
            }
            return new Snapshot(c, p, hasStaged, stagedOwner, stagedGeneration, d, t);
        }
    }
}
