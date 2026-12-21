@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object lock = new Object();
    private volatile State state;
    private long lastGeneration;

    private static final class State {
        final long[] committed;
        final Slot slot;

        State(long[] committed, Slot slot) {
            this.committed = committed;
            this.slot = slot;
        }
    }

    private static final class Slot {
        final String ownerId;
        final long generation;
        final long[] delta;
        final long[] projected;
        final String[] tags;

        Slot(String ownerId, long generation, long[] delta,
             long[] projected, String[] tags) {
            this.ownerId = ownerId;
            this.generation = generation;
            this.delta = delta;
            this.projected = projected;
            this.tags = tags;
        }
    }

    public static final class Snapshot {
        public final long[] committed;
        public final long[] projected;
        public final String ownerId;
        public final long generation;
        public final long[] delta;
        public final String[] tags;

        private Snapshot(State state) {
            committed = state.committed.clone();
            if (state.slot == null) {
                projected = state.committed.clone();
                ownerId = null;
                generation = 0;
                delta = null;
                tags = null;
            } else {
                projected = state.slot.projected.clone();
                ownerId = state.slot.ownerId;
                generation = state.slot.generation;
                delta = state.slot.delta.clone();
                tags = state.slot.tags.clone();
            }
        }
    }

    public InventoryTransactionBuffer(long[] committed) {
        if (committed == null || committed.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }
        long[] copy = committed.clone();
        for (long quantity : copy) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Negative committed quantity");
            }
        }
        state = new State(copy, null);
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null || delta.length != state.committed.length) {
            throw new IllegalArgumentException("Invalid delta length");
        }
        long[] deltaCopy = delta.clone();
        String[] tagCopy = copyTags(tags, false);

        synchronized (lock) {
            State current = state;
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter exhausted");
            }

            long[] projected = new long[current.committed.length];
            for (int i = 0; i < projected.length; i++) {
                long base = current.committed[i];
                long change = deltaCopy[i];
                if (change < -base || change > Long.MAX_VALUE - base) {
                    throw new IllegalArgumentException("Projected quantity out of range");
                }
                projected[i] = base + change;
            }

            long generation = lastGeneration + 1;
            Slot slot = new Slot(ownerId, generation, deltaCopy, projected, tagCopy);
            State replacement = new State(current.committed, slot);
            lastGeneration = generation;
            state = replacement;
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation,
                          String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyTags(required, true);
        String[] forbiddenCopy = copyTags(forbidden, true);

        State observed = state;
        Slot slot = observed.slot;
        if (!matches(slot, ownerId, generation)) {
            return false;
        }
        for (String tag : requiredCopy) {
            if (!contains(slot.tags, tag)) {
                return false;
            }
        }
        for (String tag : forbiddenCopy) {
            if (contains(slot.tags, tag)) {
                return false;
            }
        }

        synchronized (lock) {
            if (state != observed) {
                return false;
            }
            state = new State(slot.projected, null);
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        validateOwner(ownerId);
        validateGeneration(generation);

        State observed = state;
        if (!matches(observed.slot, ownerId, generation)) {
            return false;
        }
        synchronized (lock) {
            if (state != observed) {
                return false;
            }
            state = new State(observed.committed, null);
            return true;
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
    }

    private static void validateOwner(String ownerId) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Invalid owner ID");
        }
    }

    private static void validateGeneration(long generation) {
        if (generation <= 0) {
            throw new IllegalArgumentException("Generation must be positive");
        }
    }

    private static String[] copyTags(String[] tags, boolean allowEmpty) {
        if (tags == null || (!allowEmpty && tags.length == 0)) {
            throw new IllegalArgumentException("Invalid tags");
        }
        String[] copy = tags.clone();
        int count = 0;
        for (String tag : copy) {
            if (tag == null || tag.isEmpty()) {
                throw new IllegalArgumentException("Invalid tag");
            }
            boolean duplicate = false;
            for (int i = 0; i < count; i++) {
                if (copy[i].equals(tag)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                copy[count++] = tag;
            }
        }
        if (count == copy.length) {
            return copy;
        }
        String[] unique = new String[count];
        for (int i = 0; i < count; i++) {
            unique[i] = copy[i];
        }
        return unique;
    }

    private static boolean contains(String[] tags, String wanted) {
        for (String tag : tags) {
            if (tag.equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(Slot slot, String ownerId, long generation) {
        return slot != null && slot.generation == generation
                && slot.ownerId.equals(ownerId);
    }
}
