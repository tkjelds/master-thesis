@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private long[] committed;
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
            this.committedQuantities = committedQuantities;
            this.projectedQuantities = projectedQuantities;
            this.stagedOwnerId = stagedOwnerId;
            this.stagedGeneration = stagedGeneration;
            this.stagedDelta = stagedDelta;
            this.stagedTags = stagedTags;
        }

        public long[] getCommittedQuantities() {
            return copyOf(committedQuantities);
        }

        public long[] getProjectedQuantities() {
            return copyOf(projectedQuantities);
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
            return stagedDelta == null ? null : copyOf(stagedDelta);
        }

        public String[] getStagedTags() {
            return stagedTags == null ? null : copyOf(stagedTags);
        }
    }

    public InventoryTransactionBuffer(long[] committedQuantities) {
        if (committedQuantities == null || committedQuantities.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }

        long[] copied = copyOf(committedQuantities);
        for (int i = 0; i < copied.length; i++) {
            if (copied[i] < 0) {
                throw new IllegalArgumentException("Committed quantities must be nonnegative");
            }
        }
        this.committed = copied;
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwnerId(ownerId);
        if (delta == null || tags == null) {
            throw new IllegalArgumentException("Delta and tags must not be null");
        }

        long[] copiedDelta = copyOf(delta);
        String[] copiedTags = copyOf(tags);
        validateTags(copiedTags);

        synchronized (lock) {
            if (copiedDelta.length != committed.length) {
                throw new IllegalArgumentException("Delta must have one entry per product");
            }
            if (!isValidProjection(committed, copiedDelta)) {
                throw new IllegalArgumentException("Projected quantities are out of range");
            }
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter is exhausted");
            }

            long generation = lastGeneration + 1;
            staged = new StagedOperation(ownerId, generation, copiedDelta, copiedTags);
            lastGeneration = generation;
            return generation;
        }
    }

    public boolean commit(
            String ownerId,
            long generation,
            String[] required,
            String[] forbidden) {
        validateOwnerId(ownerId);
        validateGeneration(generation);
        if (required == null || forbidden == null) {
            throw new IllegalArgumentException("Constraint arrays must not be null");
        }

        String[] copiedRequired = copyOf(required);
        String[] copiedForbidden = copyOf(forbidden);
        validateTags(copiedRequired);
        validateTags(copiedForbidden);

        synchronized (lock) {
            if (staged == null
                    || staged.generation != generation
                    || !staged.ownerId.equals(ownerId)) {
                return false;
            }

            for (int i = 0; i < copiedRequired.length; i++) {
                if (!contains(staged.tags, copiedRequired[i])) {
                    return false;
                }
            }
            for (int i = 0; i < copiedForbidden.length; i++) {
                if (contains(staged.tags, copiedForbidden[i])) {
                    return false;
                }
            }

            long[] newCommitted = new long[committed.length];
            for (int i = 0; i < committed.length; i++) {
                long quantity = committed[i];
                long change = staged.delta[i];

                if (!isValidAddition(quantity, change)) {
                    return false;
                }
                newCommitted[i] = quantity + change;
            }

            committed = newCommitted;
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
            long[] committedCopy = copyOf(committed);
            long[] projectedCopy = copyOf(committed);

            if (staged == null) {
                return new Snapshot(
                        committedCopy, projectedCopy, null, 0L, null, null);
            }

            for (int i = 0; i < projectedCopy.length; i++) {
                projectedCopy[i] += staged.delta[i];
            }

            return new Snapshot(
                    committedCopy,
                    projectedCopy,
                    staged.ownerId,
                    staged.generation,
                    copyOf(staged.delta),
                    copyOf(staged.tags));
        }
    }

    private static void validateOwnerId(String ownerId) {
        if (ownerId == null || ownerId.length() == 0) {
            throw new IllegalArgumentException("Owner ID must not be null or empty");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static void validateTags(String[] tags) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i] == null || tags[i].length() == 0) {
                throw new IllegalArgumentException("Tags must not be null or empty");
            }
        }
    }

    private static boolean contains(String[] values, String target) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidProjection(long[] quantities, long[] delta) {
        for (int i = 0; i < quantities.length; i++) {
            if (!isValidAddition(quantities[i], delta[i])) {
                return false;
            }
        }
        return true;
    }

    private static boolean isValidAddition(long quantity, long change) {
        if (change >= 0) {
            return quantity <= Long.MAX_VALUE - change;
        }
        if (change == Long.MIN_VALUE) {
            return false;
        }
        return quantity >= -change;
    }

    private static long[] copyOf(long[] source) {
        long[] result = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }

    private static String[] copyOf(String[] source) {
        String[] result = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            result[i] = source[i];
        }
        return result;
    }
}
