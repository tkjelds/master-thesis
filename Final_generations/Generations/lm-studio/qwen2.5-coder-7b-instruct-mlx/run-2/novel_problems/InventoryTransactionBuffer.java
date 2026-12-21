@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final long[] committed;
    private final Object lock = new Object();
    private boolean isStaged;
    private long generation;
    private String ownerId;
    private long[] delta;
    private String[] tags;

    public InventoryTransactionBuffer(long[] committed) {
        if (committed == null || committed.length == 0) {
            throw new IllegalArgumentException("Committed quantity array must be nonempty and nonnull");
        }
        this.committed = committed.clone();
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || ownerId.isEmpty() || delta == null || tags == null) {
            throw new IllegalArgumentException("Owner ID, delta, and tags must be nonnull and nonempty");
        }
        if (delta.length != committed.length || tags.length == 0) {
            throw new IllegalArgumentException("Delta length must match committed quantity array length and tags must be nonempty");
        }

        synchronized (lock) {
            if (isStaged) {
                return generation;
            }
            this.ownerId = ownerId.clone();
            this.delta = delta.clone();
            this.tags = tags.clone();
            isStaged = true;
            return generation++;
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        if (ownerId == null || ownerId.isEmpty() || required == null || forbidden == null) {
            throw new IllegalArgumentException("Owner ID, generation, required, and forbidden must be nonnull");
        }
        if (generation <= 0) {
            throw new IllegalArgumentException("Generation must be positive");
        }
        if (required.length == 0 && forbidden.length == 1) {
            throw new IllegalArgumentException("Cannot commit with empty required and single forbidden tag");
        }

        synchronized (lock) {
            if (!isStaged || !this.ownerId.equals(ownerId) || this.generation != generation) {
                return false;
            }
            for (String tag : required) {
                boolean found = false;
                for (String t : this.tags) {
                    if (t.equals(tag)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    return false;
                }
            }
            for (String tag : forbidden) {
                boolean found = false;
                for (String t : this.tags) {
                    if (t.equals(tag)) {
                        found = true;
                        break;
                    }
                }
                if (found) {
                    return false;
                }
            }
            for (int i = 0; i < committed.length; i++) {
                long newQuantity = committed[i] + delta[i];
                if (newQuantity < 0 || newQuantity > Long.MAX_VALUE) {
                    return false;
                }
            }
            for (int i = 0; i < committed.length; i++) {
                committed[i] += delta[i];
            }
            isStaged = false;
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        if (ownerId == null || ownerId.isEmpty() || generation <= 0) {
            throw new IllegalArgumentException("Owner ID and generation must be nonnull and positive");
        }

        synchronized (lock) {
            if (!isStaged || !this.ownerId.equals(ownerId) || this.generation != generation) {
                return false;
            }
            isStaged = false;
            return true;
        }
    }

    public long[] snapshot() {
        synchronized (lock) {
            return committed.clone();
        }
    }
}
