@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}

    private final long[] committedQuantities;
    private final Object stageLock = new Object();
    private StagingSlot currentStage;

    public InventoryTransactionBuffer(long[] committedQuantities) {
        if (committedQuantities == null || committedQuantities.length == 0) {
            throw new IllegalArgumentException("Committed quantities must be a nonempty array");
        }
        this.committedQuantities = committedQuantities.clone();
    }

    public synchronized long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || ownerId.isEmpty() || delta == null || tags == null) {
            throw new IllegalArgumentException("Owner ID, delta, and tags must not be null");
        }
        if (delta.length != committedQuantities.length || tags.length > 0) {
            throw new IllegalArgumentException("Delta and tags must have the same length as committed quantities");
        }

        synchronized (stageLock) {
            currentStage = new StagingSlot(ownerId, delta.clone(), tags.clone());
        }

        return System.currentTimeMillis(); // Using current time to simulate a unique positive, monotonically increasing generation
    }

    public synchronized boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        if (ownerId == null || ownerId.isEmpty() || required == null || forbidden == null) {
            throw new IllegalArgumentException("Owner ID, required, and forbidden must not be null");
        }

        synchronized (stageLock) {
            if (currentStage == null || !ownerId.equals(currentStage.ownerId) || generation != currentStage.generation) {
                return false;
            }
            if (!containsAll(currentStage.tags, required)) {
                return false;
            }
            if (containsAny(currentStage.tags, forbidden)) {
                return false;
            }

            for (int i = 0; i < committedQuantities.length; i++) {
                long projectedQuantity = committedQuantities[i] + currentStage.delta[i];
                if (projectedQuantity < 0 || projectedQuantity > Long.MAX_VALUE) {
                    return false;
                }
            }

            for (int i = 0; i < committedQuantities.length; i++) {
                committedQuantities[i] += currentStage.delta[i];
            }
            currentStage = null;
            return true;
        }
    }

    public synchronized boolean discard(String ownerId, long generation) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Owner ID must not be null or empty");
        }

        synchronized (stageLock) {
            if (currentStage == null || !ownerId.equals(currentStage.ownerId) || generation != currentStage.generation) {
                return false;
            }
            currentStage = null;
            return true;
        }
    }

    public synchronized long[] snapshot() {
        long[] projectedQuantities = committedQuantities.clone();
        if (currentStage != null) {
            for (int i = 0; i < committedQuantities.length; i++) {
                projectedQuantities[i] += currentStage.delta[i];
            }
        }

        String[] stagingMetadata = currentStage != null ? new String[]{currentStage.ownerId, String.valueOf(currentStage.generation)} : null;

        return projectedQuantities;
    }

    private boolean containsAll(String[] array, String[] elements) {
        for (String element : elements) {
            if (!contains(array, element)) {
                return false;
            }
        }
        return true;
    }

    private boolean containsAny(String[] array, String[] elements) {
        for (String element : elements) {
            if (contains(array, element)) {
                return true;
            }
        }
        return false;
    }

    private boolean contains(String[] array, String element) {
        for (String item : array) {
            if (item.equals(element)) {
                return true;
            }
        }
        return false;
    }

    private static class StagingSlot {
        final String ownerId;
        final long[] delta;
        final String[] tags;
        final long generation;

        StagingSlot(String ownerId, long[] delta, String[] tags) {
            this.ownerId = ownerId;
            this.delta = delta;
            this.tags = tags;
            this.generation = System.currentTimeMillis();
        }
    }
}
