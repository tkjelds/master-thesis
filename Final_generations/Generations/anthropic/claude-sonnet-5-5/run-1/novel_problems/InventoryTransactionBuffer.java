@InventoryTransactionBuffer.ThreadSafe
public final class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    // Immutable staged operation; arrays never escape.
    private static final class Slot {
        final String owner;
        final long generation;
        final long[] delta;
        final String[] tags;

        Slot(String owner, long generation, long[] delta, String[] tags) {
            this.owner = owner;
            this.generation = generation;
            this.delta = delta;
            this.tags = tags;
        }
    }

    public static final class Snapshot {
        private final long[] committed;
        private final long[] projected;
        private final boolean staged;
        private final String owner;
        private final long generation;
        private final String[] tags;

        Snapshot(long[] committed, long[] projected, boolean staged, String owner,
                 long generation, String[] tags) {
            this.committed = committed;
            this.projected = projected;
            this.staged = staged;
            this.owner = owner;
            this.generation = generation;
            this.tags = tags;
        }

        public long[] committed() { return committed.clone(); }
        public long[] projected() { return projected.clone(); }
        public boolean hasStaged() { return staged; }
        public String stagedOwner() { return owner; }
        public long stagedGeneration() { return generation; }
        public String[] stagedTags() { return tags.clone(); }
    }

    private final Object lock = new Object();
    private final long[] committed;
    private Slot slot;               // guarded by lock
    private long lastGeneration;     // guarded by lock; 0 = none issued

    public InventoryTransactionBuffer(long[] initial) {
        if (initial == null || initial.length == 0) {
            throw new IllegalArgumentException("initial must be nonempty");
        }
        long[] copy = initial.clone();
        for (long v : copy) {
            if (v < 0) throw new IllegalArgumentException("negative quantity");
        }
        this.committed = copy;
        this.slot = null;
        this.lastGeneration = 0;
    }

    private static String[] copyTags(String[] in, String what) {
        if (in == null) throw new IllegalArgumentException(what + " is null");
        String[] tmp = new String[in.length];
        int n = 0;
        for (String s : in) {
            if (s == null || s.isEmpty()) {
                throw new IllegalArgumentException(what + " contains null/empty tag");
            }
            boolean dup = false;
            for (int i = 0; i < n; i++) {
                if (tmp[i].equals(s)) { dup = true; break; }
            }
            if (!dup) tmp[n++] = s;
        }
        String[] out = new String[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    private static boolean contains(String[] arr, String s) {
        for (String t : arr) {
            if (t.equals(s)) return true;
        }
        return false;
    }

    private static void checkOwner(String ownerId) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("invalid owner");
        }
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        checkOwner(ownerId);
        if (delta == null || delta.length != committed.length) {
            throw new IllegalArgumentException("invalid delta");
        }
        long[] d = delta.clone();
        String[] t = copyTags(tags, "tags");
        synchronized (lock) {
            for (int i = 0; i < d.length; i++) {
                long c = committed[i];
                long x = d[i];
                if (x > 0) {
                    if (c > Long.MAX_VALUE - x) {
                        throw new IllegalArgumentException("quantity overflow at " + i);
                    }
                } else if (x < 0) {
                    if (c + x < 0) {
                        throw new IllegalArgumentException("quantity below zero at " + i);
                    }
                }
            }
            if (lastGeneration == Long.MAX_VALUE) {
                throw new IllegalStateException("generation counter exhausted");
            }
            long gen = ++lastGeneration;
            slot = new Slot(ownerId, gen, d, t);
            return gen;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        checkOwner(ownerId);
        if (generation <= 0) throw new IllegalArgumentException("generation must be positive");
        String[] req = copyTags(required, "required");
        String[] forb = copyTags(forbidden, "forbidden");
        synchronized (lock) {
            Slot s = slot;
            if (s == null || s.generation != generation || !s.owner.equals(ownerId)) {
                return false;
            }
            for (String r : req) {
                if (!contains(s.tags, r)) return false;
            }
            for (String f : forb) {
                if (contains(s.tags, f)) return false;
            }
            for (int i = 0; i < committed.length; i++) {
                committed[i] += s.delta[i];
            }
            slot = null;
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        checkOwner(ownerId);
        if (generation <= 0) throw new IllegalArgumentException("generation must be positive");
        synchronized (lock) {
            Slot s = slot;
            if (s == null || s.generation != generation || !s.owner.equals(ownerId)) {
                return false;
            }
            slot = null;
            return true;
        }
    }

    public Snapshot snapshot() {
        synchronized (lock) {
            long[] c = committed.clone();
            long[] p = committed.clone();
            Slot s = slot;
            if (s == null) {
                return new Snapshot(c, p, false, null, 0L, new String[0]);
            }
            for (int i = 0; i < p.length; i++) {
                p[i] += s.delta[i];
            }
            return new Snapshot(c, p, true, s.owner, s.generation, s.tags.clone());
        }
    }
}
