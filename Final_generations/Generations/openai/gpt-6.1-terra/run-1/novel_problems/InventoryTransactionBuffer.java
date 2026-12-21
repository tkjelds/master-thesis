@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object publicationLock = new Object();
    private final int productCount;
    private volatile State state;

    private static final class State {
        final long[] committed;
        final long[] projected;
        final long[] delta;
        final String ownerId;
        final long generation;
        final String[] tags;
        final long lastGeneration;

        State(long[] committed, long[] projected, long[] delta,
              String ownerId, long generation, String[] tags,
              long lastGeneration) {
            this.committed = committed;
            this.projected = projected;
            this.delta = delta;
            this.ownerId = ownerId;
            this.generation = generation;
            this.tags = tags;
            this.lastGeneration = lastGeneration;
        }
    }

    public static final class Snapshot {
        public final long[] committedQuantities;
        public final long[] projectedQuantities;
        public final boolean hasStagedOperation;
        public final String ownerId;
        public final long generation;
        public final long[] stagedDelta;
        public final String[] tags;

        private Snapshot(State state) {
            committedQuantities = copyLongs(state.committed);
            projectedQuantities = copyLongs(state.projected);
            hasStagedOperation = state.ownerId != null;
            ownerId = state.ownerId;
            generation = state.generation;
            stagedDelta = state.delta == null ? null : copyLongs(state.delta);
            tags = state.tags == null ? new String[0] : copyStrings(state.tags);
        }
    }

    public InventoryTransactionBuffer(long[] committedQuantities) {
        if (committedQuantities == null || committedQuantities.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }

        long[] committed = copyLongs(committedQuantities);
        for (int i = 0; i < committed.length; i++) {
            if (committed[i] < 0) {
                throw new IllegalArgumentException("Negative committed quantity");
            }
        }

        productCount = committed.length;
        state = new State(committed, committed, null, null, 0, null, 0);
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null || delta.length != productCount) {
            throw new IllegalArgumentException("Invalid delta length");
        }
        if (tags == null || tags.length == 0) {
            throw new IllegalArgumentException("Tags must be nonempty");
        }

        long[] deltaCopy = copyLongs(delta);
        String[] tagSet = copyTagSet(tags);

        for (;;) {
            State observed = state;
            if (observed.lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter exhausted");
            }

            long[] projected = new long[productCount];
            for (int i = 0; i < productCount; i++) {
                long committed = observed.committed[i];
                long change = deltaCopy[i];
                if (change > 0 && committed > Long.MAX_VALUE - change) {
                    throw new IllegalArgumentException("Projected quantity overflow");
                }
                if (change < 0 && change < -committed) {
                    throw new IllegalArgumentException("Negative projected quantity");
                }
                projected[i] = committed + change;
            }

            long generation = observed.lastGeneration + 1;
            State replacement = new State(
                observed.committed, projected, deltaCopy, ownerId,
                generation, tagSet, generation
            );

            synchronized (publicationLock) {
                if (state == observed) {
                    state = replacement;
                    return generation;
                }
            }
            // A conflicting publication occurred; recompute against its state.
        }
    }

    public boolean commit(String ownerId, long generation,
                          String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyConstraints(required);
        String[] forbiddenCopy = copyConstraints(forbidden);

        for (;;) {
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

            State replacement = new State(
                observed.projected, observed.projected, null, null, 0, null,
                observed.lastGeneration
            );

            synchronized (publicationLock) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public boolean discard(String ownerId, long generation) {
        validateOwner(ownerId);
        validateGeneration(generation);

        for (;;) {
            State observed = state;
            if (!matches(observed, ownerId, generation)) {
                return false;
            }

            State replacement = new State(
                observed.committed, observed.committed, null, null, 0, null,
                observed.lastGeneration
            );

            synchronized (publicationLock) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
    }

    private static boolean matches(State state, String ownerId, long generation) {
        return state.ownerId != null
            && state.generation == generation
            && state.ownerId.equals(ownerId);
    }

    private static void validateOwner(String ownerId) {
        if (ownerId == null || ownerId.length() == 0) {
            throw new IllegalArgumentException("Invalid owner ID");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static String[] copyConstraints(String[] constraints) {
        if (constraints == null) {
            throw new IllegalArgumentException("Null constraints");
        }
        return copyTagSet(constraints);
    }

    private static String[] copyTagSet(String[] values) {
        String[] unique = new String[values.length];
        int count = 0;

        for (int i = 0; i < values.length; i++) {
            String value = values[i];
            if (value == null || value.length() == 0) {
                throw new IllegalArgumentException("Invalid tag");
            }

            boolean found = false;
            for (int j = 0; j < count; j++) {
                if (unique[j].equals(value)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                unique[count++] = value;
            }
        }

        String[] result = new String[count];
        for (int i = 0; i < count; i++) {
            result[i] = unique[i];
        }
        return result;
    }

    private static boolean contains(String[] values, String target) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static long[] copyLongs(long[] source) {
        long[] copy = new long[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }

    private static String[] copyStrings(String[] source) {
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i];
        }
        return copy;
    }
}
