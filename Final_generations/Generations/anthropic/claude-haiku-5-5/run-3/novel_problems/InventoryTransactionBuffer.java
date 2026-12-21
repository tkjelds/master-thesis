@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    /**
     * Immutable, detached view of the buffer state at a single linearization point.
     * All arrays are copied on construction and on every accessor call.
     */
    public static final class Snapshot {
        private final long[] committed;
        private final long[] projected;
        private final boolean staged;
        private final String owner;
        private final long generation;
        private final String[] tags;
        private final long[] delta;

        private Snapshot(long[] committed, long[] projected, boolean staged,
                         String owner, long generation, String[] tags, long[] delta) {
            this.committed = committed;
            this.projected = projected;
            this.staged = staged;
            this.owner = owner;
            this.generation = generation;
            this.tags = tags;
            this.delta = delta;
        }

        public long[] getCommitted() {
            return committed.clone();
        }

        public long[] getProjected() {
            return projected.clone();
        }

        public boolean isStaged() {
            return staged;
        }

        /** Returns null when nothing is staged. */
        public String getOwner() {
            return owner;
        }

        /** Returns 0 when nothing has ever been staged. */
        public long getGeneration() {
            return generation;
        }

        /** Returns null when nothing is staged. */
        public String[] getTags() {
            return tags == null ? null : tags.clone();
        }

        /** Returns null when nothing is staged. */
        public long[] getDelta() {
            return delta == null ? null : delta.clone();
        }
    }

    // Single monitor guarding the committed quantities and the one staging slot.
    private final Object monitor = new Object();

    private final int products;
    private final long[] committed;

    private boolean staged;
    private String stagedOwner;
    private long stagedGeneration;
    private long[] stagedDelta;
    private String[] stagedTags;

    // Next generation to issue. Generations are positive, strictly increasing, never reused.
    // Issuing stops when the counter reaches Long.MAX_VALUE (exhausted).
    private long nextGeneration = 1L;

    /**
     * Creates a buffer with the given nonnegative committed quantities (copied).
     *
     * @throws IllegalArgumentException if initial is null, empty, or contains a negative value
     */
    public InventoryTransactionBuffer(long[] initialCommitted) {
        if (initialCommitted == null || initialCommitted.length == 0) {
            throw new IllegalArgumentException("initial committed quantities must be nonempty");
        }
        for (long q : initialCommitted) {
            if (q < 0L) {
                throw new IllegalArgumentException("committed quantities must be nonnegative");
            }
        }
        this.products = initialCommitted.length;
        this.committed = initialCommitted.clone();
    }

    /**
     * Stages a delta, atomically replacing any previously staged operation.
     *
     * @return a unique, positive, monotonically increasing generation
     * @throws IllegalArgumentException on invalid owner, delta, tags, or projected range violation
     * @throws IllegalStateException if the generation counter is exhausted
     */
    public long stage(String ownerId, long[] delta, String[] tags) {
        checkOwner(ownerId);
        if (delta == null) {
            throw new IllegalArgumentException("delta must not be null");
        }
        if (delta.length != products) {
            throw new IllegalArgumentException("delta length must equal product count");
        }
        checkTags(tags);

        final long[] deltaCopy = delta.clone();
        final String[] tagCopy = tags.clone();

        synchronized (monitor) {
            // committed cannot change while a slot is occupied by another owner's op,
            // and this check runs under the same monitor as the replacement below.
            for (int i = 0; i < products; i++) {
                long c = committed[i];
                long d = deltaCopy[i];
                if (d < 0L) {
                    if (c + d < 0L) {
                        throw new IllegalArgumentException("projected quantity below zero at index " + i);
                    }
                } else {
                    if (c > Long.MAX_VALUE - d) {
                        throw new IllegalArgumentException("projected quantity above Long.MAX_VALUE at index " + i);
                    }
                }
            }
            if (nextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("generation counter exhausted");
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
     * Commits the staged operation if owner and generation match and tag constraints hold.
     *
     * @return true if the delta was applied and the slot cleared; false without mutation otherwise
     * @throws IllegalArgumentException on invalid owner, generation, or constraint arrays
     */
    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        checkOwner(ownerId);
        checkGeneration(generation);
        checkConstraintArray(required, "required");
        checkConstraintArray(forbidden, "forbidden");

        synchronized (monitor) {
            if (!staged || generation != stagedGeneration || !stagedOwner.equals(ownerId)) {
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
            for (int i = 0; i < products; i++) {
                committed[i] += stagedDelta[i];
            }
            clearSlot();
            return true;
        }
    }

    /**
     * Clears the staging slot only if owner and generation match.
     *
     * @return true if the matching slot was cleared
     * @throws IllegalArgumentException on invalid owner or generation
     */
    public boolean discard(String ownerId, long generation) {
        checkOwner(ownerId);
        checkGeneration(generation);

        synchronized (monitor) {
            if (!staged || generation != stagedGeneration || !stagedOwner.equals(ownerId)) {
                return false;
            }
            clearSlot();
            return true;
        }
    }

    /**
     * Returns a coherent, fully detached snapshot of committed, projected, and staging state.
     */
    public Snapshot snapshot() {
        synchronized (monitor) {
            long[] committedCopy = committed.clone();
            long[] projectedCopy = committed.clone();
            long[] deltaCopy = null;
            String[] tagsCopy = null;
            if (staged) {
                for (int i = 0; i < products; i++) {
                    projectedCopy[i] = committed[i] + stagedDelta[i];
                }
                deltaCopy = stagedDelta.clone();
                tagsCopy = stagedTags.clone();
            }
            return new Snapshot(committedCopy, projectedCopy, staged,
                    staged ? stagedOwner : null,
                    stagedGeneration,
                    tagsCopy,
                    deltaCopy);
        }
    }

    // Must be called while holding monitor.
    private void clearSlot() {
        staged = false;
        stagedOwner = null;
        stagedDelta = null;
        stagedTags = null;
    }

    private static void checkOwner(String ownerId) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("owner ID must be nonnull and nonempty");
        }
    }

    private static void checkGeneration(long generation) {
        if (generation <= 0L) {
            throw new IllegalArgumentException("generation must be positive");
        }
    }

    private static void checkTags(String[] tags) {
        if (tags == null || tags.length == 0) {
            throw new IllegalArgumentException("tags must be nonnull and nonempty");
        }
        for (String t : tags) {
            if (t == null || t.isEmpty()) {
                throw new IllegalArgumentException("tags must not contain null or empty values");
            }
        }
    }

    private static void checkConstraintArray(String[] constraints, String name) {
        if (constraints == null) {
            throw new IllegalArgumentException(name + " must not be null");
        }
        for (String c : constraints) {
            if (c == null || c.isEmpty()) {
                throw new IllegalArgumentException(name + " must not contain null or empty values");
            }
        }
    }

    // Exact, case-sensitive membership test.
    private static boolean contains(String[] values, String target) {
        for (String v : values) {
            if (v.equals(target)) {
                return true;
            }
        }
        return false;
    }
}
