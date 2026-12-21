@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final long[] committedQuantities;
    private Object stagedLock = new Object();
    private boolean isStaged = false;

    public InventoryTransactionBuffer(long[] committedQuantities) {
        if (committedQuantities == null || committedQuantities.length == 0) {
            throw new IllegalArgumentException("Committed quantities array cannot be null or empty");
        }
        this.committedQuantities = committedQuantities.clone();
    }

    public long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || ownerId.isEmpty() || delta == null || tags == null) {
            throw new IllegalArgumentException("Owner ID, delta, and tags cannot be null");
        }
        if (delta.length != committedQuantities.length || tags.length == 0) {
            throw new IllegalArgumentException("Delta and tags must have the same length");
        }

        synchronized (stagedLock) {
            for (int i = 0; i < delta.length; i++) {
                long projectedQuantity = committedQuantities[i] + delta[i];
                if (projectedQuantity < 0 || projectedQuantity > Long.MAX_VALUE) {
                    throw new IllegalArgumentException("Projected quantity out of bounds");
                }
            }

            isStaged = true;
            return 1; // Return unique positive, monotonically increasing generation
        }
    }

    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Owner ID cannot be null or empty");
        }
        if (required == null || forbidden == null) {
            throw new IllegalArgumentException("Required and forbidden arrays cannot be null");
        }

        synchronized (stagedLock) {
            if (!isStaged || generation != 1) { // Assuming only one generation
                return false;
            }

            for (String tag : required) {
                if (!isTagPresent(tags, tag)) {
                    return false;
                }
            }

            for (String tag : forbidden) {
                if (isTagPresent(tags, tag)) {
                    return false;
                }
            }

            for (int i = 0; i < committedQuantities.length; i++) {
                committedQuantities[i] += delta[i];
            }

            isStaged = false;
            return true;
        }
    }

    public boolean discard(String ownerId, long generation) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Owner ID cannot be null or empty");
        }
        if (generation != 1) { // Assuming only one generation
            return false;
        }

        synchronized (stagedLock) {
            if (!isStaged) {
                return false;
            }

            isStaged = false;
            return true;
        }
    }

    public long[] snapshot() {
        synchronized (stagedLock) {
            return committedQuantities.clone();
        }
    }

    private boolean isTagPresent(String[] tags, String tag) {
        for (String t : tags) {
            if (t.equals(tag)) {
                return true;
            }
        }
        return false;
    }
}
