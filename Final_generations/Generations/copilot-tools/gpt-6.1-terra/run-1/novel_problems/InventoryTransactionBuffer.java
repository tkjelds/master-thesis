@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object writeLock = new Object();
    private final int productCount;
    private volatile State state;

    private static final class State {
        final long[] committed;
        final long[] projected;
        final String ownerId;
        final long generation;
        final String[] tags;
        final long lastGeneration;

        State(long[] committed, long[] projected, String ownerId,
              long generation, String[] tags, long lastGeneration) {
            this.committed = committed;
            this.projected = projected;
            this.ownerId = ownerId;
            this.generation = generation;
            this.tags = tags;
            this.lastGeneration = lastGeneration;
        }
    }

    public static final class Snapshot {
        public final long[] committed;
        public final long[] projected;
        public final String ownerId;
        public final long generation;
        public final String[] tags;

        private Snapshot(State state) {
            committed = state.committed.clone();
            projected = state.projected.clone();
            ownerId = state.ownerId;
            generation = state.generation;
            tags = state.tags == null ? new String[0] : state.tags.clone();
        }
    }

    public InventoryTransactionBuffer(long[] committed) {
        if (committed == null || committed.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }
        long[] copy = committed.clone();
        for (long quantity : copy) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Committed quantities must be nonnegative");
            }
        }
        productCount = copy.length;
        state = new State(copy, copy, null, 0, null, 0);
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null || delta.length != productCount) {
            throw new IllegalArgumentException("Invalid delta length");
        }
        long[] deltaCopy = delta.clone();
        String[] tagCopy = copyTagsAsSet(tags);

        synchronized (writeLock) {
            State current = state;
            if (current.lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter exhausted");
            }

            long[] projected = new long[productCount];
            for (int i = 0; i < productCount; i++) {
                long quantity = current.committed[i];
                long change = deltaCopy[i];
                if (change >= 0) {
                    if (change > Long.MAX_VALUE - quantity) {
                        throw new IllegalArgumentException("Projected quantity overflows");
                    }
                } else if (change < -quantity) {
                    throw new IllegalArgumentException("Projected quantity is negative");
                }
                projected[i] = quantity + change;
            }

            long generation = current.lastGeneration + 1;
            state = new State(current.committed, projected, ownerId,
                    generation, tagCopy, generation);
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation,
                          String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyValidatedTags(required);
        String[] forbiddenCopy = copyValidatedTags(forbidden);

        State observed = state;
        if (!matches(observed, ownerId, generation)) {
            return false;
        }
        for (String tag : requiredCopy) {
            if (!contains(observed.tags, tag)) {
                return false;
            }
        }
        for (String tag : forbiddenCopy) {
            if (contains(observed.tags, tag)) {
                return false;
            }
        }

        synchronized (writeLock) {
            if (state != observed) {
                return false;
            }
            state = new State(observed.projected, observed.projected,
                    null, 0, null, observed.lastGeneration);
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

        synchronized (writeLock) {
            if (state != observed) {
                return false;
            }
            state = new State(observed.committed, observed.committed,
                    null, 0, null, observed.lastGeneration);
            return true;
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
    }

    private static boolean matches(State state, String ownerId, long generation) {
        return state.generation == generation && ownerId.equals(state.ownerId);
    }

    private static void validateOwner(String ownerId) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Owner ID must be nonempty");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static String[] copyValidatedTags(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Tags must not be null");
        }
        String[] copy = tags.clone();
        for (String tag : copy) {
            if (tag == null || tag.isEmpty()) {
                throw new IllegalArgumentException("Tags must be nonempty");
            }
        }
        return copy;
    }

    private static String[] copyTagsAsSet(String[] tags) {
        String[] copy = copyValidatedTags(tags);
        int size = 0;
        for (String tag : copy) {
            boolean found = false;
            for (int i = 0; i < size; i++) {
                if (copy[i].equals(tag)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                copy[size++] = tag;
            }
        }
        if (size == copy.length) {
            return copy;
        }
        String[] unique = new String[size];
        for (int i = 0; i < size; i++) {
            unique[i] = copy[i];
        }
        return unique;
    }

    private static boolean contains(String[] tags, String target) {
        for (String tag : tags) {
            if (tag.equals(target)) {
                return true;
            }
        }
        return false;
    }
}
