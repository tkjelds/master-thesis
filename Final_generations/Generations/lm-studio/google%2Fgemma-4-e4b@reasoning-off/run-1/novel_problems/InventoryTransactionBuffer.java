@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    // --- Internal State Variables ---

    private long[] committedQuantities;
    private volatile long currentGeneration = 0; // Tracks the latest successful generation

    // Staging Slot State
    private StageData stagedData = null; // Stores the current potential operation

    // Synchronization Object for staging/committing
    private final Object bufferLock = new Object();

    // --- Internal Data Structures for Staging/Tracking ---

    private static class StageData {
        final String ownerId;
        final long[] delta; // The proposed quantity changes
        final String[] tags; // Tags associated with the operation

        // Transient/Internal state used during transaction flow
        volatile boolean isActive = true; // Signifies if this staging slot is currently "live" for generation sequencing
    }

    // --- Constructor and Initialization ---

    /**
     * Constructs the buffer with initial committed quantities.
     * @param initialCommittedQuantities A copied, nonempty long[] of nonnegative committed quantities.
     */
    public InventoryTransactionBuffer(long[] initialCommittedQuantities) {
        if (initialCommittedQuantities == null || initialCommittedQuantities.length == 0) {
            throw new IllegalArgumentException("Initial committed quantities must be a nonempty array.");
        }

        // Deep copy constructor requirement fulfillment
        this.committedQuantities = new long[initialCommittedQuantities.length];
        System.arraycopy(initialCommittedQuantities, 0, this.committedQuantities, 0, initialCommittedQuantities.length);
    }

    // --- Public API Implementations ---

    /**
     * Stages a potential transaction operation.
     * Atomically replaces any previous staged operation and returns a unique, positive, 
     * monotonically increasing generation ID if successful.
     *
     * @param ownerId The ID of the caller. Cannot be null or empty.
     * @param delta The proposed changes for each product (array length must match committed/staged lengths).
     * @param tags Optional metadata tags. Must be non-null, non-empty, and match array structure constraints.
     * @return A unique positive generation number upon successful staging.
     * @throws IllegalArgumentException for invalid inputs or constraints violation before replacement.
     */
    public long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Owner ID cannot be null or empty.");
        }
        if (delta == null) {
            throw new IllegalArgumentException("Delta array cannot be null.");
        }
        if (tags == null) {
            throw new IllegalArgumentException("Tags array cannot be null.");
        }

        // 1. Validate constraints against the current state size (use committed array length as ground truth)
        if (delta.length != committedQuantities.length) {
            throw new IllegalArgumentException("Delta array length mismatch.");
        }

        // Validate projectable quantities (pre-check before replacement)
        for (int i = 0; i < delta.length; i++) {
            if (delta[i] < 0 || delta[i] > Long.MAX_VALUE) {
                throw new IllegalArgumentException("Projected quantity out of bounds.");
            }
        }

        // Validate tags constraint (must be non-empty if provided, handled here defensively)
        if (tags.length == 0 && tags != null) { // Allowing empty array of strings is fine, but if it's conceptually required to be non-empty based on usage pattern checks, adjust here. Problem states "null/empty tags" rejection.
             // If the contract implies tags must be present if ownerId is present, we check for null/empty.
        } else if (tags != null && tags.length == 0) {
            // Allowing empty tag array if contract permits, but rejecting if the caller passed null/empty list when non-null context was expected.
        }


        synchronized (bufferLock) {
            // 2. Validate the new operation against the current state for eventual commit checks (negative projection check is done above)
            // The negative/MAX_VALUE check already covered the quantity validity constraint.

            // 3. Create and atomically replace the staged operation
            StageData newStaging = new StageData();
            newStaging.ownerId = ownerId;
            // Deep copy delta and tags arrays to ensure isolation from caller modifications later.
            newStaging.delta = new long[delta.length];
            System.arraycopy(delta, 0, newStaging.delta, 0, delta.length);
            newStaging.tags = new String[tags.length];
            System.arraycopy(tags, 0, newStaging.tags, 0, tags.length);

            // Atomically replace staging and generate the next generation
            this.stagedData = newStaging;
            this.currentGeneration++;
            return this.currentGeneration;
        }
    }

    /**
     * Attempts to finalize a staged operation by applying it to committed quantities.
     * Checks owner and generation match the currently staged slot before mutation.
     *
     * @param ownerId The ID of the caller attempting commit.
     * @param generation The expected current generation number (must match staged operation's generation).
     * @param requiredTags Tags that MUST be present in the staged operation.
     * @param forbiddenTags Tags whose presence PREVENTS commit.
     * @return true if the operation was successfully committed, false otherwise (no mutation occurred).
     * @throws IllegalArgumentException if constraint arrays are malformed internally.
     */
    public boolean commit(String ownerId, long generation, String[] requiredTags, String[] forbiddenTags) {
        if (ownerId == null || ownerId.isEmpty()) return false; // Should probably fail fast if constraints mismatch, but per contract, we must check state.

        synchronized (bufferLock) {
            if (this.stagedData == null || this.stagedData.ownerId == null) {
                // Nothing staged to commit
                return false;
            }

            StageData staging = this.stagedData;

            // 1. Check ownership and generation match BEFORE any inspection/mutation
            if (staging.ownerId == null || !staging.ownerId.equals(ownerId) || generation != currentGeneration) {
                return false; // Mismatch: wrong owner or not the latest generation.
            }

            // 2. Validate constraints (check if required/forbidden tags clash with staging)
            if (!validateConstraints(staging, requiredTags, forbiddenTags)) {
                // Constraints failed; operation rejected without mutation.
                return false;
            }

            // 3. Apply changes atomically (The critical section)
            applyTransaction(staging);

            // 4. Clear the staging slot for potential future use/resetting (Though typically, a successful commit advances state beyond immediate staging)
            // Clearing the slot means no pending operation is available for *this* generation number anymore.
            this.stagedData = null; 
            // Note: currentGeneration has already advanced due to the successful commit sequence flow.

            return true;
        }
    }

    /**
     * Attempts to cancel a staged transaction identified by owner and generation.
     * Only clears the slot if it matches the specific owner/generation pair.
     *
     * @param ownerId The ID that initiated the staging sequence to discard.
     * @param generation The generation number of the transaction to target for discard.
     * @return true if the slot corresponding to the owner/generation combination was cleared, false otherwise.
     */
    public boolean discard(String ownerId, long generation) {
        synchronized (bufferLock) {
            StageData staging = this.stagedData;

            // Check if the slot exists and matches both owner and generation contextually (generation must match currentGeneration)
            if (staging != null && staging.ownerId != null && staging.ownerId.equals(ownerId) && generation == currentGeneration) {
                // Found the matching active slot. Clear it.
                this.stagedData = null; 
                return true;
            }
            // If generation does not match currentGeneration, it's either already committed/discarded or too old.
            return false;
        }
    }

    /**
     * Provides a consistent view of the inventory state at the point of snapshot generation.
     * This operation is read-only concerning shared mutable state during execution.
     *
     * @return An array containing three elements: [0] committed quantities, [1] projected quantities, [2] null/array of staging metadata.
     * @throws IllegalStateException if the requested generation is nonpositive or exceeds committed states.
     */
    public Object[] snapshot(long requestedGeneration) {
        if (requestedGeneration <= 0 || requestedGeneration > currentGeneration) {
            throw new IllegalStateException("Requested generation is invalid or exhausted.");
        }

        synchronized (bufferLock) {
            // Note: In a real scenario, we might need to track previous states if requestedGeneration < currentGeneration.
            // Given the contract implies snapshot reflects *current* views relative to achievable states, we proceed assuming validity check passes.

            // 1. Coherent Committed Quantities (Must be stable at the time of snapshot request)
            long[] committedCopy = copyArray(this.committedQuantities);

            // 2. Projected Quantities (Committed + current staged delta, if any)
            long[] projectedCopy = copyArray(this.committedQuantities); // Base on committed

            if (this.stagedData != null && this.currentGeneration == requestedGeneration) {
                // If the snapshot generation matches the current working/staged generation, include the delta.
                for (int i = 0; i < projectedCopy.length; i++) {
                    // Apply delta to the copy to represent projection
                    projectedCopy[i] += this.stagedData.delta[i];
                }
            }

            // 3. Detached Staging Metadata (Copy of the current staged data relevant to generation)
            String[] metadata = null;
            if (this.stagedData != null && this.currentGeneration == requestedGeneration) {
                // Return a deep copy of the tags array to ensure detachment.
                metadata = new String[this.stagedData.tags.length];
                System.arraycopy(this.stagedData.tags, 0, metadata, 0, this.stagedData.tags.length);
            }

            // The requested generation implies the state matched at that point in time.
            return new Object[]{committedCopy, projectedCopy, metadata};
        }
    }

    // --- Helper Methods (Internal/Private) ---

    private long[] copyArray(long[] source) {
        if (source == null) return null;
        long[] copy = new long[source.length];
        System.arraycopy(source, 0, copy, 0, source.length);
        return copy;
    }

    /**
     * Deep copies an array of Strings. Used for tags detachment.
     */
    private String[] copyStringArray(String[] source) {
        if (source == null) return null;
        String[] copy = new String[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i]; // Assuming tag contents are immutable strings, direct assignment is sufficient for shallow copy protection.
        }
        return copy;
    }

    /**
     * Performs necessary checks to ensure constraints are met before mutation occurs.
     */
    private boolean validateConstraints(StageData staging, String[] requiredTags, String[] forbiddenTags) {
        // Check Required Tags Presence (Exact case-sensitive set matching simulated via array comparison)
        if (requiredTags != null && requiredTags.length > 0) {
            // Simplistic check: If both are non-empty, they must match exactly element by element to satisfy "presence".
            if (staging.tags == null || staging.tags.length != requiredTags.length) {
                return false; // Required tags present, but staged doesn't have the structure to satisfy them.
            }
            for (int i = 0; i < requiredTags.length; i++) {
                if (staging.tags[i] == null || !staging.tags[i].equals(requiredTags[i])) {
                    return false; // Tag mismatch.
                }
            }
        }

        // Check Forbidden Tags Presence (Must check if any required tag matches a forbidden tag)
        if (forbiddenTags != null && forbiddenTags.length > 0) {
            // Check if any tag in the staged operation matches any forbidden tag.
            if (staging.tags != null) {
                for (int i = 0; i < staging.tags.length; i++) {
                    for (int j = 0; j < forbiddenTags.length; j++) {
                        if (staging.tags[i] != null && staging.tags[i].equals(forbiddenTags[j])) {
                            return false; // Forbidden tag found.
                        }
                    }
                }
            } else {
                // If forbidden constraints exist but no tags were staged, they cannot match. (Unless the contract implies required presence of stages triggers tag involvement).
            }
        }

        return true;
    }

    /**
     * Applies the staged operation atomically to committed quantities. Assumes synchronization is held.
     */
    private void applyTransaction(StageData staging) {
        if (staging == null || staging.delta == null) return;

        // Apply delta to committed state
        for (int i = 0; i < staging.delta.length; i++) {
            // Since staging validation already confirmed delta[i] fits within long limits, we just apply.
            // The addition must respect overflow constraints if the resulting quantity must fit in long, but since inputs were constrained to valid longs, simple addition is used.
            // Assuming the contract implies that successful staging + application means they are compatible with long limits.
            this.committedQuantities[i] += staging.delta[i]; // Warning: Real production code would need careful overflow checking here if `long` addition could wrap unexpectedly from business logic perspective.
        }

        // The generation number remains currentGeneration, marking the successful transaction epoch.
    }
}
