@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private final long[] committedQuantities;

    private long lastGeneration;
    private StagedOperation stagedOperation;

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
        public final long[] committedQuantities;
        public final long[] projectedQuantities;
        public final String stagedOwnerId;
        public final long stagedGeneration;
        public final long[] stagedDelta;
        public final String[] stagedTags;

        private Snapshot(long[] committedQuantities,
                         long[] projectedQuantities,
                         String stagedOwnerId,
                         long stagedGeneration,
                         long[] stagedDelta,
                         String[] stagedTags) {
            this.committedQuantities = committedQuantities;
            this.projectedQuantities = projectedQuantities;
            this.stagedOwnerId = stagedOwnerId;
            this.stagedGeneration = stagedGeneration;
            this.stagedDelta = stagedDelta;
            this.stagedTags = stagedTags;
        }

        public long[] getCommittedQuantities() {
            return copy(committedQuantities);
        }

        public long[] getProjectedQuantities() {
            return copy(projectedQuantities);
        }

        public long[] getStagedDelta() {
            return stagedDelta == null ? null : copy(stagedDelta);
        }

        public String[] getStagedTags() {
            return stagedTags == null ? null : copy(stagedTags);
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

    public InventoryTransactionBuffer(long[] initialCommittedQuantities) {
        if (initialCommittedQuantities == null || initialCommittedQuantities.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }

        this.committedQuantities = new long[initialCommittedQuantities.length];
        for (int i = 0; i < initialCommittedQuantities.length; i++) {
            long quantity = initialCommittedQuantities[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Committed quantities must be nonnegative");
            }
            this.committedQuantities[i] = quantity;
        }
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null || tags == null) {
            throw new IllegalArgumentException("Delta and tags must not be null");
        }

        long[] deltaCopy = copy(delta);
        String[] tagsCopy = copyAndValidateTags(tags);

        synchronized (lock) {
            if (deltaCopy.length != committedQuantities.length) {
                throw new IllegalArgumentException("Delta length must match the product count");
            }
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter exhausted");
            }

            for (int i = 0; i < committedQuantities.length; i++) {
                if (!isValidProjectedQuantity(committedQuantities[i], deltaCopy[i])) {
                    throw new IllegalArgumentException("Projected quantity is out of range");
                }
            }

            long generation = lastGeneration + 1;
            stagedOperation = new StagedOperation(ownerId, generation, deltaCopy, tagsCopy);
            lastGeneration = generation;
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyAndValidateTags(required);
        String[] forbiddenCopy = copyAndValidateTags(forbidden);

        synchronized (lock) {
            StagedOperation operation = stagedOperation;
            if (operation == null
                    || operation.generation != generation
                    || !operation.ownerId.equals(ownerId)) {
                return false;
            }

            for (int i = 0; i < requiredCopy.length; i++) {
                if (!contains(operation.tags, requiredCopy[i])) {
                    return false;
                }
            }
            for (int i = 0; i < forbiddenCopy.length; i++) {
                if (contains(operation.tags, forbiddenCopy[i])) {
                    return false;
                }
            }

            for (int i = 0; i < committedQuantities.length; i++) {
                committedQuantities[i] += operation.delta[i];
            }
            stagedOperation = null;
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        validateOwner(ownerId);
        validateGeneration(generation);

        synchronized (lock) {
            StagedOperation operation = stagedOperation;
            if (operation == null
                    || operation.generation != generation
                    || !operation.ownerId.equals(ownerId)) {
                return false;
            }
            stagedOperation = null;
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] committedCopy = copy(committedQuantities);
            long[] projectedCopy = copy(committedQuantities);
            StagedOperation operation = stagedOperation;

            if (operation != null) {
                for (int i = 0; i < projectedCopy.length; i++) {
                    projectedCopy[i] += operation.delta[i];
                }
                return new Snapshot(
                        committedCopy,
                        projectedCopy,
                        operation.ownerId,
                        operation.generation,
                        copy(operation.delta),
                        copy(operation.tags));
            }

            return new Snapshot(committedCopy, projectedCopy, null, 0L, null, null);
        }
    }

    private static void validateOwner(String ownerId) {
        if (ownerId == null || ownerId.length() == 0) {
            throw new IllegalArgumentException("Owner ID must be nonempty");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static String[] copyAndValidateTags(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Tag array must not be null");
        }

        String[] result = new String[tags.length];
        for (int i = 0; i < tags.length; i++) {
            String tag = tags[i];
            if (tag == null || tag.length() == 0) {
                throw new IllegalArgumentException("Tags must be nonempty");
            }
            result[i] = tag;
        }
        return result;
    }

    private static boolean contains(String[] tags, String sought) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(sought)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidProjectedQuantity(long committed, long delta) {
        if (delta > 0) {
            return committed <= Long.MAX_VALUE - delta;
        }
        if (delta < 0) {
            if (delta == Long.MIN_VALUE) {
                return committed > 0;
            }
            return committed >= -delta;
        }
        return true;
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
