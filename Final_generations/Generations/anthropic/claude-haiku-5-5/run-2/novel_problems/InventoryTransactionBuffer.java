import java.util.Arrays;

@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    private final Object lock = new Object();
    private final long[] committed;

    private boolean staged;
    private String stagedOwner;
    private long stagedGeneration;
    private long[] stagedDelta;
    private String[] stagedTags;

    private long nextGeneration = 1L;
    private boolean generationsExhausted;

    public InventoryTransactionBuffer(long[] initialCommitted) {
        if (initialCommitted == null) {
            throw new NullPointerException("initialCommitted");
        }
        if (initialCommitted.length == 0) {
            throw new IllegalArgumentException("at least one product is required");
        }
        for (long q : initialCommitted) {
            if (q < 0) {
                throw new IllegalArgumentException("committed quantities must be nonnegative");
            }
        }
        this.committed = initialCommitted.clone();
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || delta == null || tags == null) {
            throw new NullPointerException("null input");
        }
        validateOwner(ownerId);
        if (delta.length != committed.length) {
            throw new IllegalArgumentException("delta length must equal product count");
        }
        validateTags(tags, false);

        long[] deltaCopy = delta.clone();
        String[] tagCopy = distinctCopy(tags);

        synchronized (lock) {
            for (int i = 0; i < committed.length; i++) {
                long c = committed[i];
                long d = deltaCopy[i];
                if (d > 0 && c > Long.MAX_VALUE - d) {
                    throw new IllegalArgumentException("projected quantity exceeds Long.MAX_VALUE");
                }
                if (d < 0 && d < -c) {
                    throw new IllegalArgumentException("projected quantity below zero");
                }
            }
            long gen = allocateGeneration();
            staged = true;
            stagedOwner = ownerId;
            stagedGeneration = gen;
            stagedDelta = deltaCopy;
            stagedTags = tagCopy;
            return gen;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        if (ownerId == null) {
            throw new NullPointerException("ownerId");
        }
        validateOwner(ownerId);
        if (generation <= 0) {
            throw new IllegalArgumentException("generation must be positive");
        }
        if (required == null || forbidden == null) {
            throw new IllegalArgumentException("constraint arrays must not be null");
        }
        validateTags(required, true);
        validateTags(forbidden, true);

        synchronized (lock) {
            if (!staged || generation != stagedGeneration || !ownerId.equals(stagedOwner)) {
                return false;
            }
            for (String r : required) {
                if (!contains(stagedTags, r)) {
                    return false;
                }
            }
            for (String f : forbidden) {
                if (contains(stagedTags, f)) {
                    return false;
                }
            }
            for (int i = 0; i < committed.length; i++) {
                committed[i] += stagedDelta[i];
            }
            clearSlot();
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        if (ownerId == null) {
            throw new NullPointerException("ownerId");
        }
        validateOwner(ownerId);
        if (generation <= 0) {
            throw new IllegalArgumentException("generation must be positive");
        }
        synchronized (lock) {
            if (!staged || generation != stagedGeneration || !ownerId.equals(stagedOwner)) {
                return false;
            }
            clearSlot();
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] committedCopy = committed.clone();
            long[] projected = committed.clone();
            String[] tags = new String[0];
            String owner = null;
            long gen = 0L;
            if (staged) {
                for (int i = 0; i < projected.length; i++) {
                    projected[i] += stagedDelta[i];
                }
                tags = stagedTags.clone();
                owner = stagedOwner;
                gen = stagedGeneration;
            }
            return new Snapshot(committedCopy, projected, staged, owner, gen, tags);
        }
    }

    // Must be called while holding lock.
    private void clearSlot() {
        staged = false;
        stagedOwner = null;
        stagedGeneration = 0L;
        stagedDelta = null;
        stagedTags = null;
    }

    // Must be called while holding lock.
    private long allocateGeneration() {
        if (generationsExhausted) {
            throw new IllegalStateException("generation counter exhausted");
        }
        long g = nextGeneration;
        if (g == Long.MAX_VALUE) {
            generationsExhausted = true;
        } else {
            nextGeneration = g + 1;
        }
        return g;
    }

    private static void validateOwner(String ownerId) {
        if (ownerId.isEmpty()) {
            throw new IllegalArgumentException("ownerId must not be empty");
        }
    }

    private static void validateTags(String[] tags, boolean allowEmpty) {
        if (!allowEmpty && tags.length == 0) {
            throw new IllegalArgumentException("tags must not be empty");
        }
        for (String t : tags) {
            if (t == null || t.isEmpty()) {
                throw new IllegalArgumentException("tags must be nonnull and nonempty");
            }
        }
    }

    private static String[] distinctCopy(String[] tags) {
        String[] tmp = new String[tags.length];
        int n = 0;
        for (String t : tags) {
            if (!contains(tmp, t, n)) {
                tmp[n++] = t;
            }
        }
        return Arrays.copyOf(tmp, n);
    }

    private static boolean contains(String[] arr, String s) {
        return contains(arr, s, arr.length);
    }

    private static boolean contains(String[] arr, String s, int limit) {
        for (int i = 0; i < limit; i++) {
            if (arr[i].equals(s)) {
                return true;
            }
        }
        return false;
    }

    public static final class Snapshot {
        private final long[] committed;
        private final long[] projected;
        private final boolean hasStagedOperation;
        private final String stagedOwnerId;
        private final long stagedGeneration;
        private final String[] stagedTags;

        private Snapshot(long[] committed, long[] projected, boolean hasStagedOperation,
                         String stagedOwnerId, long stagedGeneration, String[] stagedTags) {
            this.committed = committed;
            this.projected = projected;
            this.hasStagedOperation = hasStagedOperation;
            this.stagedOwnerId = stagedOwnerId;
            this.stagedGeneration = stagedGeneration;
            this.stagedTags = stagedTags;
        }

        public long[] committedQuantities() {
            return committed.clone();
        }

        public long[] projectedQuantities() {
            return projected.clone();
        }

        public boolean hasStagedOperation() {
            return hasStagedOperation;
        }

        public String stagedOwnerId() {
            return stagedOwnerId;
        }

        public long stagedGeneration() {
            return stagedGeneration;
        }

        public String[] stagedTags() {
            return stagedTags.clone();
        }
    }
}
