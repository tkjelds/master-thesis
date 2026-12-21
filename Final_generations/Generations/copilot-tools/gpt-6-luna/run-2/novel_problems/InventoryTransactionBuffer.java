@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private final long[] committed;
    private StagedOperation staged;
    private long lastGeneration;

    private static final class StagedOperation {
        final String ownerId;
        final long generation;
        final long[] delta;
        final String[] tags;

        StagedOperation(String ownerId, long generation, long[] delta, String[] tags) {
            this.ownerId = ownerId;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
        }
    }

    public static final class Snapshot {
        public final long[] committed;
        public final long[] projected;
        public final boolean hasStagedOperation;
        public final String stagedOwnerId;
        public final long stagedGeneration;
        public final long[] stagedDelta;
        public final String[] stagedTags;

        private Snapshot(long[] committed, long[] projected, StagedOperation staged) {
            this.committed = committed;
            this.projected = projected;
            this.hasStagedOperation = staged != null;
            this.stagedOwnerId = staged == null ? null : staged.ownerId;
            this.stagedGeneration = staged == null ? 0L : staged.generation;
            this.stagedDelta = staged == null ? null : copy(staged.delta);
            this.stagedTags = staged == null ? null : copy(staged.tags);
        }
    }

    public InventoryTransactionBuffer(long[] initialCommitted) {
        if (initialCommitted == null || initialCommitted.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }

        this.committed = copy(initialCommitted);
        for (long quantity : this.committed) {
            if (quantity < 0L) {
                throw new IllegalArgumentException("Committed quantities must be nonnegative");
            }
        }
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwnerId(ownerId);
        if (delta == null || tags == null) {
            throw new IllegalArgumentException("Delta and tags must not be null");
        }

        synchronized (lock) {
            if (delta.length != committed.length) {
                throw new IllegalArgumentException("Delta must have one quantity per product");
            }
            validateTags(tags);

            for (int i = 0; i < committed.length; i++) {
                long change = delta[i];
                if (change < 0L) {
                    if (change < -committed[i]) {
                        throw new IllegalArgumentException("Projected quantity cannot be negative");
                    }
                } else if (change > Long.MAX_VALUE - committed[i]) {
                    throw new IllegalArgumentException("Projected quantity exceeds Long.MAX_VALUE");
                }
            }

            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter is exhausted");
            }

            long generation = lastGeneration + 1L;
            staged = new StagedOperation(ownerId, generation, copy(delta), copy(tags));
            lastGeneration = generation;
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        validateOwnerId(ownerId);
        validateGeneration(generation);
        validateConstraintTags(required);
        validateConstraintTags(forbidden);

        synchronized (lock) {
            if (staged == null
                    || staged.generation != generation
                    || !staged.ownerId.equals(ownerId)) {
                return false;
            }

            for (String requiredTag : required) {
                if (!contains(staged.tags, requiredTag)) {
                    return false;
                }
            }
            for (String forbiddenTag : forbidden) {
                if (contains(staged.tags, forbiddenTag)) {
                    return false;
                }
            }

            for (int i = 0; i < committed.length; i++) {
                committed[i] += staged.delta[i];
            }
            staged = null;
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        validateOwnerId(ownerId);
        validateGeneration(generation);

        synchronized (lock) {
            if (staged == null
                    || staged.generation != generation
                    || !staged.ownerId.equals(ownerId)) {
                return false;
            }
            staged = null;
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] committedCopy = copy(committed);
            long[] projected = copy(committed);
            if (staged != null) {
                for (int i = 0; i < projected.length; i++) {
                    projected[i] += staged.delta[i];
                }
            }
            return new Snapshot(committedCopy, projected, staged);
        }
    }

    private static void validateOwnerId(String ownerId) {
        if (ownerId == null || ownerId.length() == 0) {
            throw new IllegalArgumentException("Owner ID must be nonempty");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0L) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static void validateTags(String[] tags) {
        for (String tag : tags) {
            if (tag == null || tag.length() == 0) {
                throw new IllegalArgumentException("Tags must be nonempty");
            }
        }
    }

    private static void validateConstraintTags(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Constraint arrays must not be null");
        }
        validateTags(tags);
    }

    private static boolean contains(String[] tags, String value) {
        for (String tag : tags) {
            if (tag.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static long[] copy(long[] source) {
        long[] result = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static String[] copy(String[] source) {
        String[] result = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }
}
