@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    public static final class Snapshot {
        private final long[] committed;
        private final long[] projected;
        private final boolean staged;
        private final String owner;
        private final long generation;
        private final String[] tags;
        private final long[] delta;

        private Snapshot(long[] committed, long[] projected, boolean staged,
                         String owner, long generation, String[] tags, long[] delta) {
            this.committed = committed;
            this.projected = projected;
            this.staged = staged;
            this.owner = owner;
            this.generation = generation;
            this.tags = tags;
            this.delta = delta;
        }

        public long[] committed() {
            return committed.clone();
        }

        public long[] projected() {
            return projected.clone();
        }

        public boolean hasStaged() {
            return staged;
        }

        /** Owner of staged operation, or null if none. */
        public String stagedOwner() {
            return owner;
        }

        /** Generation of staged operation, or 0 if none. */
        public long stagedGeneration() {
            return generation;
        }

        public String[] stagedTags() {
            return tags.clone();
        }

        public long[] stagedDelta() {
            return delta.clone();
        }
    }

    private static final String[] NO_TAGS = new String[0];

    private final Object lock = new Object();
    private final int size;
    private final long[] committed; // guarded by lock

    // staging slot, guarded by lock
    private boolean hasStaged = false;
    private String stagedOwner = null;
    private long stagedGeneration = 0;
    private long[] stagedDelta = null;
    private String[] stagedTags = null;

    private long lastGeneration = 0; // guarded by lock

    public InventoryTransactionBuffer(long[] initial) {
        if (initial == null || initial.length == 0) {
            throw new IllegalArgumentException("initial quantities must be nonempty");
        }
        long[] copy = initial.clone();
        for (long v : copy) {
            if (v < 0) {
                throw new IllegalArgumentException("negative quantity");
            }
        }
        this.committed = copy;
        this.size = copy.length;
    }

    private static String[] copyTags(String[] tags, boolean allowEmptyArray, String what) {
        if (tags == null) {
            throw new IllegalArgumentException(what + " is null");
        }
        if (tags.length == 0 && !allowEmptyArray) {
            throw new IllegalArgumentException(what + " is empty");
        }
        String[] copy = tags.clone();
        for (String t : copy) {
            if (t == null || t.isEmpty()) {
                throw new IllegalArgumentException(what + " contains null or empty tag");
            }
        }
        return copy;
    }

    private static boolean containsTag(String[] tags, String t) {
        for (String s : tags) {
            if (s.equals(t)) {
                return true;
            }
        }
        return false;
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("invalid owner");
        }
        if (delta == null) {
            throw new IllegalArgumentException("delta is null");
        }
        if (delta.length != size) {
            throw new IllegalArgumentException("delta length mismatch");
        }
        String[] tagCopy = copyTags(tags, false, "tags");
        long[] deltaCopy = delta.clone();

        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                long c = committed[i];
                long d = deltaCopy[i];
                if (d >= 0) {
                    if (c > Long.MAX_VALUE - d) {
                        throw new IllegalArgumentException("projected quantity overflow at " + i);
                    }
                } else {
                    if (c + d < 0) {
                        throw new IllegalArgumentException("projected quantity negative at " + i);
                    }
                }
            }
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("generation counter exhausted");
            }
            long gen = ++lastGeneration;
            hasStaged = true;
            stagedOwner = ownerId;
            stagedGeneration = gen;
            stagedDelta = deltaCopy;
            stagedTags = tagCopy;
            return gen;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("invalid owner");
        }
        if (generation <= 0) {
            throw new IllegalArgumentException("nonpositive generation");
        }
        String[] req = copyTags(required, true, "required");
        String[] forb = copyTags(forbidden, true, "forbidden");

        synchronized (lock) {
            if (!hasStaged || stagedGeneration != generation || !stagedOwner.equals(ownerId)) {
                return false;
            }
            for (String r : req) {
                if (!containsTag(stagedTags, r)) {
                    return false;
                }
            }
            for (String f : forb) {
                if (containsTag(stagedTags, f)) {
                    return false;
                }
            }
            for (int i = 0; i < size; i++) {
                committed[i] += stagedDelta[i];
            }
            clearSlot();
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("invalid owner");
        }
        if (generation <= 0) {
            throw new IllegalArgumentException("nonpositive generation");
        }
        synchronized (lock) {
            if (!hasStaged || stagedGeneration != generation || !stagedOwner.equals(ownerId)) {
                return false;
            }
            clearSlot();
            return true;
        }
    }

    // must hold lock
    private void clearSlot() {
        hasStaged = false;
        stagedOwner = null;
        stagedGeneration = 0;
        stagedDelta = null;
        stagedTags = null;
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] c = committed.clone();
            long[] p = committed.clone();
            if (hasStaged) {
                for (int i = 0; i < size; i++) {
                    p[i] += stagedDelta[i];
                }
                return new Snapshot(c, p, true, stagedOwner, stagedGeneration,
                        stagedTags.clone(), stagedDelta.clone());
            }
            return new Snapshot(c, p, false, null, 0, NO_TAGS, new long[size]);
        }
    }
}
