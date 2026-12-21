@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final Object writeLock = new Object();
    private volatile State state;
    private long lastGeneration;

    private static final class Slot {
        final String ownerId;
        final long generation;
        final long[] delta;
        final String[] tags;

        Slot(String ownerId, long generation, long[] delta, String[] tags) {
            this.ownerId = ownerId;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
        }
    }

    private static final class State {
        final long[] committed;
        final long[] projected;
        final Slot slot;

        State(long[] committed, long[] projected, Slot slot) {
            this.committed = committed;
            this.projected = projected;
            this.slot = slot;
        }
    }

    public static final class Snapshot {
        public final long[] committedQuantities;
        public final long[] projectedQuantities;
        public final boolean hasStagedOperation;
        public final String ownerId;
        public final long generation;
        public final long[] delta;
        public final String[] tags;

        private Snapshot(State state) {
            committedQuantities = state.committed.clone();
            projectedQuantities = state.projected.clone();
            Slot slot = state.slot;
            hasStagedOperation = slot != null;
            ownerId = slot == null ? null : slot.ownerId;
            generation = slot == null ? 0 : slot.generation;
            delta = slot == null ? null : slot.delta.clone();
            tags = slot == null ? null : slot.tags.clone();
        }
    }

    public InventoryTransactionBuffer(long[] committedQuantities) {
        if (committedQuantities == null || committedQuantities.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be nonempty");
        }
        long[] copy = committedQuantities.clone();
        for (long quantity : copy) {
            if (quantity < 0) {
                throw new IllegalArgumentException("Committed quantities must be nonnegative");
            }
        }
        state = new State(copy, copy, null);
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        validateOwner(ownerId);
        if (delta == null || delta.length != state.committed.length) {
            throw new IllegalArgumentException("Invalid delta length");
        }
        long[] deltaCopy = delta.clone();
        String[] tagSet = copyTagSet(tags);

        synchronized (writeLock) {
            State current = state;
            long[] projected = new long[current.committed.length];
            for (int i = 0; i < projected.length; i++) {
                long quantity = current.committed[i];
                long change = deltaCopy[i];
                if (change > 0 && quantity > Long.MAX_VALUE - change) {
                    throw new IllegalArgumentException("Projected quantity exceeds Long.MAX_VALUE");
                }
                long result = quantity + change;
                if (result < 0) {
                    throw new IllegalArgumentException("Projected quantity is negative");
                }
                projected[i] = result;
            }
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("Generation counter exhausted");
            }
            long generation = lastGeneration + 1;
            Slot slot = new Slot(ownerId, generation, deltaCopy, tagSet);
            State next = new State(current.committed, projected, slot);
            lastGeneration = generation;
            state = next;
            return generation;
        }
    }

    public boolean commit(String ownerId, long generation,
                          String[] required, String[] forbidden) {
        validateOwner(ownerId);
        validateGeneration(generation);
        String[] requiredCopy = copyTags(required);
        String[] forbiddenCopy = copyTags(forbidden);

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

        synchronized (writeLock) {
            State current = state;
            if (current.slot != slot) {
                return false;
            }
            state = new State(current.projected, current.projected, null);
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        validateOwner(ownerId);
        validateGeneration(generation);

        Slot slot = state.slot;
        if (!matches(slot, ownerId, generation)) {
            return false;
        }
        synchronized (writeLock) {
            State current = state;
            if (current.slot != slot) {
                return false;
            }
            state = new State(current.committed, current.committed, null);
            return true;
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(state);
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

    private static String[] copyTags(String[] tags) {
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

    private static String[] copyTagSet(String[] tags) {
        String[] copy = copyTags(tags);
        String[] unique = new String[copy.length];
        int count = 0;
        for (String tag : copy) {
            boolean found = false;
            for (int i = 0; i < count; i++) {
                if (unique[i].equals(tag)) {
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
        for (String candidate : tags) {
            if (candidate.equals(tag)) {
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
