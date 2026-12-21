@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object publicationLock = new Object();
    private final int productCount;
    private volatile State state;

    // Accessed only while holding publicationLock.
    private long lastGeneration;

    private static final class StagedOperation {
        final String ownerId;
        final long generation;
        final long[] delta;
        final String[] tags;
        final long[] projected;

        StagedOperation(String ownerId, long generation, long[] delta,
                        String[] tags, long[] projected) {
            this.ownerId = ownerId;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
            this.projected = projected;
        }
    }

    private static final class State {
        final long[] committed;
        final StagedOperation staged;

        State(long[] committed, StagedOperation staged) {
            this.committed = committed;
            this.staged = staged;
        }
    }

    public static final class Snapshot {
        public final long[] committed;
        public final long[] projected;
        public final String ownerId;
        public final long generation;
        public final long[] delta;
        public final String[] tags;

        private Snapshot(long[] committed, long[] projected, String ownerId,
                         long generation, long[] delta, String[] tags) {
            this.committed = committed;
            this.projected = projected;
            this.ownerId = ownerId;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
        }
    }

    public InventoryTransactionBuffer(long[] committed) {
        if (committed == null || committed.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }

        long[] copy = new long[committed.length];
        for (int i = 0; i < committed.length; i++) {
            long quantity = committed[i];
            if (quantity < 0) {
                throw new IllegalArgumentException("Committed quantities must be nonnegative");
            }
            copy[i] = quantity;
        }

        productCount = copy.length;
        state = new State(copy, null);
        lastGeneration = 0;
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null || delta.length != productCount) {
            throw new IllegalArgumentException("Invalid delta length");
        }

        long[] deltaCopy = copyLongs(delta);
        String[] tagCopy = copyTagSet(tags);

        for (;;) {
            State observed = state;
            long[] projected = project(observed.committed, deltaCopy);

            synchronized (publicationLock) {
                if (state == observed) {
                    if (lastGeneration == Long.MAX_VALUE) {
                        throw new IllegalStateException("Generation counter exhausted");
                    }

                    long generation = lastGeneration + 1;
                    StagedOperation staged = new StagedOperation(
                            ownerId, generation, deltaCopy, tagCopy, projected);
                    State replacement = new State(observed.committed, staged);
                    lastGeneration = generation;
                    state = replacement;
                    return generation;
                }
            }
        }
    }

    public boolean commit(String ownerId, long generation,
                          String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyTagSet(required);
        String[] forbiddenCopy = copyTagSet(forbidden);

        for (;;) {
            State observed = state;
            StagedOperation staged = observed.staged;
            if (!matches(staged, ownerId, generation)) {
                return false;
            }

            for (int i = 0; i < requiredCopy.length; i++) {
                if (!contains(staged.tags, requiredCopy[i])) {
                    return false;
                }
            }
            for (int i = 0; i < forbiddenCopy.length; i++) {
                if (contains(staged.tags, forbiddenCopy[i])) {
                    return false;
                }
            }

            State replacement = new State(staged.projected, null);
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
            if (!matches(observed.staged, ownerId, generation)) {
                return false;
            }

            State replacement = new State(observed.committed, null);
            synchronized (publicationLock) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public Snapshot snapshot() {
        State observed = state;
        long[] committedCopy = copyLongs(observed.committed);
        StagedOperation staged = observed.staged;

        if (staged == null) {
            return new Snapshot(committedCopy, copyLongs(observed.committed),
                    null, 0, null, null);
        }

        return new Snapshot(committedCopy, copyLongs(staged.projected),
                staged.ownerId, staged.generation, copyLongs(staged.delta),
                copyStrings(staged.tags));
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

    private static boolean matches(StagedOperation staged, String ownerId,
                                   long generation) {
        return staged != null
                && staged.generation == generation
                && staged.ownerId.equals(ownerId);
    }

    private static long[] project(long[] committed, long[] delta) {
        long[] projected = new long[committed.length];
        for (int i = 0; i < committed.length; i++) {
            long base = committed[i];
            long change = delta[i];
            if ((change > 0 && base > Long.MAX_VALUE - change)
                    || (change < 0 && change < -base)) {
                throw new IllegalArgumentException("Projected quantity out of range");
            }
            projected[i] = base + change;
        }
        return projected;
    }

    private static String[] copyTagSet(String[] tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Tags must not be null");
        }

        String[] unique = new String[tags.length];
        int count = 0;
        for (int i = 0; i < tags.length; i++) {
            String tag = tags[i];
            if (tag == null || tag.length() == 0) {
                throw new IllegalArgumentException("Tags must be nonempty");
            }

            boolean found = false;
            for (int j = 0; j < count; j++) {
                if (unique[j].equals(tag)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                unique[count++] = tag;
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
