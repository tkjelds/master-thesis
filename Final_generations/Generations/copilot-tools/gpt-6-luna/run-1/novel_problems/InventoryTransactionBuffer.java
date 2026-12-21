@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private final long[] committed;
    private StagedOperation staged;
    private long nextGeneration = 1L;
    private boolean generationsExhausted;

    public InventoryTransactionBuffer(long[] initialCommitted) {
        if (initialCommitted == null || initialCommitted.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }

        committed = copy(initialCommitted);
        for (long quantity : committed) {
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

        long[] copiedDelta = copy(delta);
        String[] copiedTags = copyAndValidateTags(tags);

        synchronized (lock) {
            if (copiedDelta.length != committed.length) {
                throw new IllegalArgumentException("Delta length must match the product count");
            }

            for (int i = 0; i < committed.length; i++) {
                if (!isValidProjectedQuantity(committed[i], copiedDelta[i])) {
                    throw new IllegalArgumentException("Projected quantity is out of range");
                }
            }

            if (generationsExhausted) {
                throw new IllegalStateException("Generation counter is exhausted");
            }

            long generation = nextGeneration;
            StagedOperation replacement =
                    new StagedOperation(ownerId, generation, copiedDelta, copiedTags);
            staged = replacement;

            if (generation == Long.MAX_VALUE) {
                generationsExhausted = true;
            } else {
                nextGeneration = generation + 1L;
            }
            return generation;
        }
    }

    public boolean commit(
            String ownerId, long generation, String[] required, String[] forbidden) {
        validateOwnerId(ownerId);
        validateGeneration(generation);
        String[] copiedRequired = copyAndValidateTags(required);
        String[] copiedForbidden = copyAndValidateTags(forbidden);

        synchronized (lock) {
            if (staged == null
                    || !staged.ownerId.equals(ownerId)
                    || staged.generation != generation) {
                return false;
            }

            for (String requiredTag : copiedRequired) {
                if (!contains(staged.tags, requiredTag)) {
                    return false;
                }
            }
            for (String forbiddenTag : copiedForbidden) {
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
                    || !staged.ownerId.equals(ownerId)
                    || staged.generation != generation) {
                return false;
            }
            staged = null;
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] committedCopy = copy(committed);
            long[] projectedCopy = copy(committed);
            String ownerId = null;
            long generation = 0L;
            long[] delta = null;
            String[] tags = null;

            if (staged != null) {
                ownerId = staged.ownerId;
                generation = staged.generation;
                delta = staged.delta;
                tags = staged.tags;
                for (int i = 0; i < projectedCopy.length; i++) {
                    projectedCopy[i] += staged.delta[i];
                }
            }

            return new Snapshot(
                    committedCopy, projectedCopy, ownerId, generation, delta, tags);
        }
    }

    private static void validateOwnerId(String ownerId) {
        if (ownerId == null || ownerId.length() == 0) {
            throw new IllegalArgumentException("Owner ID must not be null or empty");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0L) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static String[] copyAndValidateTags(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Tags must not be null");
        }

        String[] result = copy(tags);
        for (String tag : result) {
            if (tag == null || tag.length() == 0) {
                throw new IllegalArgumentException("Tags must not be null or empty");
            }
        }
        return result;
    }

    private static boolean contains(String[] tags, String value) {
        for (String tag : tags) {
            if (tag.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidProjectedQuantity(long quantity, long delta) {
        if (delta < 0L) {
            return delta != Long.MIN_VALUE && quantity >= -delta;
        }
        return quantity <= Long.MAX_VALUE - delta;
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
        private final long[] committedQuantities;
        private final long[] projectedQuantities;
        private final String stagedOwnerId;
        private final long stagedGeneration;
        private final long[] stagedDelta;
        private final String[] stagedTags;

        private Snapshot(
                long[] committedQuantities,
                long[] projectedQuantities,
                String stagedOwnerId,
                long stagedGeneration,
                long[] stagedDelta,
                String[] stagedTags) {
            this.committedQuantities = copy(committedQuantities);
            this.projectedQuantities = copy(projectedQuantities);
            this.stagedOwnerId = stagedOwnerId;
            this.stagedGeneration = stagedGeneration;
            this.stagedDelta = stagedDelta == null ? null : copy(stagedDelta);
            this.stagedTags = stagedTags == null ? null : copy(stagedTags);
        }

        public long[] getCommittedQuantities() {
            return copy(committedQuantities);
        }

        public long[] getProjectedQuantities() {
            return copy(projectedQuantities);
        }

        public boolean hasStagedOperation() {
            return stagedOwnerId != null;
        }

        public String getStagedOwnerId() {
            return stagedOwnerId;
        }

        public long getStagedGeneration() {
            return stagedGeneration;
        }

        public long[] getStagedDelta() {
            return stagedDelta == null ? null : copy(stagedDelta);
        }

        public String[] getStagedTags() {
            return stagedTags == null ? null : copy(stagedTags);
        }
    }
}
