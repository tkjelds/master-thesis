@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    private final Object lock = new Object();
    private final int productCount;
    private final long[] committed;

    private long nextGeneration = 1L;

    private boolean staged;
    private String stagedOwner;
    private long stagedGeneration;
    private long[] stagedDelta;
    private String[] stagedTags;

    public InventoryTransactionBuffer(long[] initialQuantities) {
        if (initialQuantities == null || initialQuantities.length == 0) {
            throw new IllegalArgumentException("initial quantities must be a nonempty array");
        }
        for (int i = 0; i < initialQuantities.length; i++) {
            if (initialQuantities[i] < 0L) {
                throw new IllegalArgumentException("negative committed quantity at index " + i);
            }
        }
        this.productCount = initialQuantities.length;
        this.committed = initialQuantities.clone();
    }

    /**
     * Stages a delta, replacing any previously staged operation.
     * Never blocks beyond the monitor; returns a fresh positive generation.
     * Throws IllegalArgumentException for invalid inputs and IllegalStateException
     * if the generation counter is exhausted.
     */
    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null) {
            throw new IllegalArgumentException("delta must not be null");
        }
        if (delta.length != productCount) {
            throw new IllegalArgumentException("delta length must equal product count");
        }
        String[] tagCopy = copyDistinctTags(tags, true);
        long[] deltaCopy = delta.clone();

        synchronized (lock) {
            if (nextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("generation counter exhausted");
            }
            for (int i = 0; i < productCount; i++) {
                long base = committed[i];
                long d = deltaCopy[i];
                if (d > 0L) {
                    if (base > Long.MAX_VALUE - d) {
                        throw new IllegalArgumentException("projected quantity above Long.MAX_VALUE at index " + i);
                    }
                } else if (d < 0L) {
                    if (base + d < 0L) {
                        throw new IllegalArgumentException("projected quantity below zero at index " + i);
                    }
                }
            }
            long gen = nextGeneration++;
            staged = true;
            stagedOwner = ownerId;
            stagedGeneration = gen;
            stagedDelta = deltaCopy;
            stagedTags = tagCopy;
            return gen;
        }
    }

    /**
     * Commits the staged operation if owner, generation and tag constraints match.
     * Returns false without mutation otherwise.
     */
    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyConstraints(required);
        String[] forbiddenCopy = copyConstraints(forbidden);

        synchronized (lock) {
            if (!staged || stagedGeneration != generation || !stagedOwner.equals(ownerId)) {
                return false;
            }
            for (int i = 0; i < requiredCopy.length; i++) {
                if (!hasTag(stagedTags, requiredCopy[i])) {
                    return false;
                }
            }
            for (int i = 0; i < forbiddenCopy.length; i++) {
                if (hasTag(stagedTags, forbiddenCopy[i])) {
                    return false;
                }
            }
            for (int i = 0; i < productCount; i++) {
                committed[i] += stagedDelta[i];
            }
            clearStaging();
            return true;
        }
    }

    /**
     * Clears the staging slot only if owner and generation match.
     */
    public boolean discard(String ownerId, long generation) {
        validateOwner(ownerId);
        validateGeneration(generation);
        synchronized (lock) {
            if (!staged || stagedGeneration != generation || !stagedOwner.equals(ownerId)) {
                return false;
            }
            clearStaging();
            return true;
        }
    }

    /**
     * Returns a coherent, fully detached snapshot of committed, projected and staging state.
     */
    public Snapshot snapshot() {
        synchronized (lock) {
            long[] committedCopy = committed.clone();
            long[] projectedCopy = committed.clone();
            if (staged) {
                for (int i = 0; i < productCount; i++) {
                    projectedCopy[i] += stagedDelta[i];
                }
                return new Snapshot(committedCopy, projectedCopy, true, stagedOwner,
                        stagedGeneration, stagedDelta.clone(), stagedTags.clone());
            }
            return new Snapshot(committedCopy, projectedCopy, false, null,
                    0L, new long[productCount], new String[0]);
        }
    }

    // ----- helpers (called with validation outside lock, or while holding lock) -----

    private void clearStaging() {
        staged = false;
        stagedOwner = null;
        stagedGeneration = 0L;
        stagedDelta = null;
        stagedTags = null;
    }

    private static void validateOwner(String ownerId) {
        if (ownerId == null || ownerId.length() == 0) {
            throw new IllegalArgumentException("owner id must be nonnull and nonempty");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0L) {
            throw new IllegalArgumentException("generation must be positive");
        }
    }

    private static String[] copyConstraints(String[] constraints) {
        if (constraints == null) {
            throw new IllegalArgumentException("constraint array must not be null");
        }
        String[] copy = new String[constraints.length];
        for (int i = 0; i < constraints.length; i++) {
            String s = constraints[i];
            if (s == null || s.length() == 0) {
                throw new IllegalArgumentException("constraint tags must be nonnull and nonempty");
            }
            copy[i] = s;
        }
        return copy;
    }

    private static String[] copyDistinctTags(String[] tags, boolean requireNonEmpty) {
        if (tags == null || tags.length == 0) {
            throw new IllegalArgumentException("tags must be nonnull and nonempty");
        }
        String[] temp = new String[tags.length];
        int count = 0;
        for (int i = 0; i < tags.length; i++) {
            String s = tags[i];
            if (s == null || s.length() == 0) {
                throw new IllegalArgumentException("tags must be nonnull and nonempty");
            }
            boolean dup = false;
            for (int j = 0; j < count; j++) {
                if (temp[j].equals(s)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                temp[count++] = s;
            }
        }
        String[] result = new String[count];
        for (int i = 0; i < count; i++) {
            result[i] = temp[i];
        }
        return result;
    }

    private static boolean hasTag(String[] tags, String tag) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Immutable-by-contract detached view of the buffer state.
     * All array accessors return fresh copies.
     */
    public static final class Snapshot {
        private final long[] committedQuantities;
        private final long[] projectedQuantities;
        private final boolean staged;
        private final String stagedOwnerId;
        private final long stagedGeneration;
        private final long[] stagedDelta;
        private final String[] stagedTags;

        private Snapshot(long[] committedQuantities, long[] projectedQuantities, boolean staged,
                         String stagedOwnerId, long stagedGeneration, long[] stagedDelta,
                         String[] stagedTags) {
            this.committedQuantities = committedQuantities;
            this.projectedQuantities = projectedQuantities;
            this.staged = staged;
            this.stagedOwnerId = stagedOwnerId;
            this.stagedGeneration = stagedGeneration;
            this.stagedDelta = stagedDelta;
            this.stagedTags = stagedTags;
        }

        public long[] getCommittedQuantities() {
            return committedQuantities.clone();
        }

        public long[] getProjectedQuantities() {
            return projectedQuantities.clone();
        }

        public boolean isStaged() {
            return staged;
        }

        public String getStagedOwnerId() {
            return stagedOwnerId;
        }

        public long getStagedGeneration() {
            return stagedGeneration;
        }

        public long[] getStagedDelta() {
            return stagedDelta.clone();
        }

        public String[] getStagedTags() {
            return stagedTags.clone();
        }
    }
}
