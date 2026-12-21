@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object stateLock = new Object();
    private final long[] committed;
    private long generationCounter;
    private StagedOperation staged;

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
        public final String ownerId;
        public final long generation;
        public final long[] delta;
        public final String[] tags;

        private Snapshot(long[] committedQuantities, long[] projectedQuantities,
                         StagedOperation staged) {
            this.committedQuantities = copyOf(committedQuantities);
            this.projectedQuantities = copyOf(projectedQuantities);
            if (staged == null) {
                this.ownerId = null;
                this.generation = 0L;
                this.delta = null;
                this.tags = null;
            } else {
                this.ownerId = staged.ownerId;
                this.generation = staged.generation;
                this.delta = copyOf(staged.delta);
                this.tags = copyOf(staged.tags);
            }
        }

        public boolean hasStagedOperation() {
            return generation != 0L;
        }

        public long[] getCommittedQuantities() {
            return copyOf(committedQuantities);
        }

        public long[] getProjectedQuantities() {
            return copyOf(projectedQuantities);
        }

        public String getOwnerId() {
            return ownerId;
        }

        public long getGeneration() {
            return generation;
        }

        public long[] getDelta() {
            return delta == null ? null : copyOf(delta);
        }

        public String[] getTags() {
            return tags == null ? null : copyOf(tags);
        }
    }

    public InventoryTransactionBuffer(long[] initialQuantities) {
        if (initialQuantities == null || initialQuantities.length == 0) {
            throw new IllegalArgumentException("Initial quantities must be nonempty");
        }

        this.committed = copyOf(initialQuantities);
        for (int i = 0; i < committed.length; i++) {
            if (committed[i] < 0L) {
                throw new IllegalArgumentException("Quantities must be nonnegative");
            }
        }
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwnerId(ownerId);
        if (delta == null || tags == null) {
            throw new IllegalArgumentException("Delta and tags must not be null");
        }
        if (delta.length != committed.length) {
            throw new IllegalArgumentException("Delta length must match product count");
        }

        long[] copiedDelta = copyOf(delta);
        String[] copiedTags = copyOf(tags);
        validateTags(copiedTags);

        synchronized (stateLock) {
            for (int i = 0; i < committed.length; i++) {
                long change = copiedDelta[i];
                if (change > 0L && change > Long.MAX_VALUE - committed[i]) {
                    throw new IllegalArgumentException("Projected quantity exceeds Long.MAX_VALUE");
                }
                if (change < 0L && change < -committed[i]) {
                    throw new IllegalArgumentException("Projected quantity is negative");
                }
            }

            if (generationCounter == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter exhausted");
            }

            long generation = ++generationCounter;
            staged = new StagedOperation(ownerId, generation, copiedDelta, copiedTags);
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation,
                          String[] required, String[] forbidden) {
        validateOwnerId(ownerId);
        validateGeneration(generation);
        if (required == null || forbidden == null) {
            throw new IllegalArgumentException("Constraint arrays must not be null");
        }

        String[] copiedRequired = copyOf(required);
        String[] copiedForbidden = copyOf(forbidden);
        validateTags(copiedRequired);
        validateTags(copiedForbidden);

        synchronized (stateLock) {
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

        synchronized (stateLock) {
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
        synchronized (stateLock) {
            long[] projected = copyOf(committed);
            if (staged != null) {
                for (int i = 0; i < projected.length; i++) {
                    projected[i] += staged.delta[i];
                }
            }
            return new Snapshot(committed, projected, staged);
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

    private static void validateTags(String[] tags) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i] == null || tags[i].length() == 0) {
                throw new IllegalArgumentException("Tags must not be null or empty");
            }
        }
    }

    private static boolean contains(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static long[] copyOf(long[] source) {
        long[] copy = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static String[] copyOf(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }
}
