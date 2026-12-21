@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object writeLock = new Object();
    private final int productCount;
    private volatile State state;
    private long lastGeneration;

    private static final class State {
        final long[] committed;
        final String ownerId;
        final long generation;
        final long[] delta;
        final String[] tags;

        State(long[] committed, String ownerId, long generation,
              long[] delta, String[] tags) {
            this.committed = committed;
            this.ownerId = ownerId;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
        }
    }

    public static final class Snapshot {
        private final long[] committedQuantities;
        private final long[] projectedQuantities;
        private final String ownerId;
        private final long generation;
        private final long[] delta;
        private final String[] tags;

        private Snapshot(State state) {
            committedQuantities = state.committed.clone();
            projectedQuantities = state.committed.clone();
            ownerId = state.ownerId;
            generation = state.generation;

            if (state.delta == null) {
                delta = null;
                tags = null;
            } else {
                delta = state.delta.clone();
                tags = state.tags.clone();
                for (int i = 0; i < projectedQuantities.length; i++) {
                    projectedQuantities[i] += state.delta[i];
                }
            }
        }

        public long[] getCommittedQuantities() {
            return committedQuantities.clone();
        }

        public long[] getProjectedQuantities() {
            return projectedQuantities.clone();
        }

        public boolean hasStagedOperation() {
            return ownerId != null;
        }

        // Returns null when the staging slot is empty.
        public String getOwnerId() {
            return ownerId;
        }

        // Returns zero when the staging slot is empty.
        public long getGeneration() {
            return generation;
        }

        // Returns null when the staging slot is empty.
        public long[] getDelta() {
            return delta == null ? null : delta.clone();
        }

        // Returns null when the staging slot is empty.
        public String[] getTags() {
            return tags == null ? null : tags.clone();
        }
    }

    public InventoryTransactionBuffer(long[] committedQuantities) {
        if (committedQuantities == null || committedQuantities.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }

        long[] copy = committedQuantities.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] < 0) {
                throw new IllegalArgumentException("Negative committed quantity");
            }
        }

        productCount = copy.length;
        state = new State(copy, null, 0, null, null);
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null || delta.length != productCount) {
            throw new IllegalArgumentException("Invalid delta length");
        }

        long[] deltaCopy = delta.clone();
        String[] tagCopy = copyTagsAsSet(tags);

        State observed = state;
        validateProjection(observed.committed, deltaCopy);

        synchronized (writeLock) {
            State current = state;
            if (current != observed) {
                validateProjection(current.committed, deltaCopy);
            }
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter exhausted");
            }

            long generation = lastGeneration + 1;
            State replacement = new State(
                    current.committed, ownerId, generation, deltaCopy, tagCopy);
            lastGeneration = generation;
            state = replacement;
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation,
                          String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyAndValidateTags(required);
        String[] forbiddenCopy = copyAndValidateTags(forbidden);

        State observed = state;
        if (!matches(observed, ownerId, generation)) {
            return false;
        }

        for (int i = 0; i < requiredCopy.length; i++) {
            if (!contains(observed.tags, requiredCopy[i])) {
                return false;
            }
        }
        for (int i = 0; i < forbiddenCopy.length; i++) {
            if (contains(observed.tags, forbiddenCopy[i])) {
                return false;
            }
        }

        long[] committed = observed.committed.clone();
        for (int i = 0; i < committed.length; i++) {
            committed[i] += observed.delta[i];
        }
        State replacement = new State(committed, null, 0, null, null);

        synchronized (writeLock) {
            if (state != observed) {
                return false;
            }
            state = replacement;
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        validateOwner(ownerId);
        validateGeneration(generation);

        State observed = state;
        if (!matches(observed, ownerId, generation)) {
            return false;
        }
        State replacement = new State(observed.committed, null, 0, null, null);

        synchronized (writeLock) {
            if (state != observed) {
                return false;
            }
            state = replacement;
            return true;
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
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
            throw new IllegalArgumentException("Tags must not be null");
        }
        String[] copy = tags.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] == null || copy[i].length() == 0) {
                throw new IllegalArgumentException("Tags must be nonempty");
            }
        }
        return copy;
    }

    private static String[] copyTagsAsSet(String[] tags) {
        String[] copy = copyAndValidateTags(tags);
        String[] unique = new String[copy.length];
        int count = 0;

        for (int i = 0; i < copy.length; i++) {
            boolean found = false;
            for (int j = 0; j < count; j++) {
                if (unique[j].equals(copy[i])) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                unique[count++] = copy[i];
            }
        }

        String[] result = new String[count];
        for (int i = 0; i < count; i++) {
            result[i] = unique[i];
        }
        return result;
    }

    private static boolean contains(String[] tags, String tag) {
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(State state, String ownerId, long generation) {
        return state.ownerId != null
                && state.generation == generation
                && state.ownerId.equals(ownerId);
    }

    private static void validateProjection(long[] committed, long[] delta) {
        for (int i = 0; i < committed.length; i++) {
            long base = committed[i];
            long change = delta[i];
            if (change < -base || change > Long.MAX_VALUE - base) {
                throw new IllegalArgumentException("Projected quantity out of range");
            }
        }
    }
}
