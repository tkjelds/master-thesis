@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private long[] committed;
    private long nextGeneration;
    private StagedOperation staged;

    public InventoryTransactionBuffer(long[] initialQuantities) {
        if (initialQuantities == null || initialQuantities.length == 0) {
            throw new IllegalArgumentException("Quantities must be nonnull and nonempty");
        }

        long[] copy = initialQuantities.clone();
        for (long quantity : copy) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Quantities must be nonnegative");
            }
        }
        committed = copy;
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwnerId(ownerId);
        if (delta == null || tags == null) {
            throw new IllegalArgumentException("Delta and tags must be nonnull");
        }

        long[] deltaCopy = delta.clone();
        String[] tagsCopy = copyAndValidateTags(tags);
        if (deltaCopy.length != committed.length) {
            throw new IllegalArgumentException("Delta must have one quantity per product");
        }

        synchronized (lock) {
            if (nextGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter is exhausted");
            }
            if (!isProjectionValid(committed, deltaCopy)) {
                throw new IllegalArgumentException("Projected quantities are out of range");
            }

            long generation = ++nextGeneration;
            staged = new StagedOperation(ownerId, generation, deltaCopy, tagsCopy);
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        validateOwnerId(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyAndValidateTags(required);
        String[] forbiddenCopy = copyAndValidateTags(forbidden);

        synchronized (lock) {
            StagedOperation current = staged;
            if (current == null
                    || current.generation != generation
                    || !current.ownerId.equals(ownerId)) {
                return false;
            }

            for (String tag : requiredCopy) {
                if (!contains(current.tags, tag)) {
                    return false;
                }
            }
            for (String tag : forbiddenCopy) {
                if (contains(current.tags, tag)) {
                    return false;
                }
            }

            long[] updated = new long[committed.length];
            for (int i = 0; i < committed.length; i++) {
                long value = committed[i] + current.delta[i];
                if (value < 0 || (current.delta[i] > 0
                        && committed[i] > Long.MAX_VALUE - current.delta[i])) {
                    throw new IllegalStateException("Staged projection invariant violated");
                }
                updated[i] = value;
            }

            committed = updated;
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
            long[] committedCopy = committed.clone();
            long[] projectedCopy = committed.clone();
            long generation = 0;
            String ownerId = null;
            long[] deltaCopy = new long[0];
            String[] tagsCopy = new String[0];

            if (staged != null) {
                generation = staged.generation;
                ownerId = staged.ownerId;
                deltaCopy = staged.delta.clone();
                tagsCopy = staged.tags.clone();
                for (int i = 0; i < projectedCopy.length; i++) {
                    projectedCopy[i] += staged.delta[i];
                }
            }

            return new Snapshot(
                    committedCopy, projectedCopy, ownerId, generation, deltaCopy, tagsCopy);
        }
    }

    private static boolean isProjectionValid(long[] quantities, long[] delta) {
        for (int i = 0; i < quantities.length; i++) {
            if (delta[i] > 0 && quantities[i] > Long.MAX_VALUE - delta[i]) {
                return false;
            }
            if (delta[i] < -quantities[i]) {
                return false;
            }
        }
        return true;
    }

    private static String[] copyAndValidateTags(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Tags must be nonnull");
        }
        String[] copy = tags.clone();
        for (String tag : copy) {
            if (tag == null || tag.length() == 0) {
                throw new IllegalArgumentException("Tags must be nonnull and nonempty");
            }
        }
        return copy;
    }

    private static boolean contains(String[] tags, String candidate) {
        for (String tag : tags) {
            if (tag.equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static void validateOwnerId(String ownerId) {
        if (ownerId == null || ownerId.length() == 0) {
            throw new IllegalArgumentException("Owner ID must be nonnull and nonempty");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static final class StagedOperation {
        private final String ownerId;
        private final long generation;
        private final long[] delta;
        private final String[] tags;

        private StagedOperation(String ownerId, long generation, long[] delta, String[] tags) {
            this.ownerId = ownerId;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
        }
    }

    public static final class Snapshot {
        public final long[] committed;
        public final long[] projected;
        public final String stagingOwnerId;
        public final long stagingGeneration;
        public final long[] stagedDelta;
        public final String[] stagedTags;

        private Snapshot(
                long[] committed,
                long[] projected,
                String stagingOwnerId,
                long stagingGeneration,
                long[] stagedDelta,
                String[] stagedTags) {
            this.committed = committed;
            this.projected = projected;
            this.stagingOwnerId = stagingOwnerId;
            this.stagingGeneration = stagingGeneration;
            this.stagedDelta = stagedDelta;
            this.stagedTags = stagedTags;
        }
    }
}
