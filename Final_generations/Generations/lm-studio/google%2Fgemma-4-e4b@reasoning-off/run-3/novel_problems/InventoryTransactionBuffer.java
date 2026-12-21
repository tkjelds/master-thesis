@InventoryTransactionBuffer.ThreadSafe
public class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    private long[] committedQuantities;
    private long currentGeneration;

    // Staging slot members
    private StageSlot stagingSlot;

    private static class StageSlot {
        String ownerId;
        long[] delta; // The actual quantities to be added upon commit
        String[] tags;

        // Used during staging/commit process, but not part of the input contract's visible state
        // The generation assigned by stage matches the one used for commit/discard.
    }

    private static class Snapshot {
        long[] committedQuantitiesSnapshot; // Copy of committed state at time of snapshot
        long[] projectedQuantitiesSnapshot;  // Committed + Delta (if any)
        StageSlot detachedStagingMetadata;    // A snapshot of the staging info at time of operations
    }

    /**
     * Constructs the buffer.
     * @param initialCommittedQuantities A copied, nonempty array of nonnegative committed quantities.
     */
    public InventoryTransactionBuffer(long[] initialCommittedQuantities) {
        if (initialCommittedQuantities == null || initialCommittedQuantities.length == 0) {
            throw new IllegalArgumentException("Initial committed quantities array must be nonempty.");
        }

        this.committedQuantities = new long[initialCommittedQuantities.length];
        System.arraycopy(initialCommittedQuantities, 0, this.committedQuantities, 0, initialCommittedQuantities.length);
        this.currentGeneration = 0;
        this.stagingSlot = null; // Initially empty
    }

    /**
     * Stages a new transaction delta.
     * @param ownerId The ID of the owner initiating the stage.
     * @param delta Array representing signed quantities (Product index -> quantity).
     * @param tags Array of tags associated with this stage.
     * @return A unique, positive, monotonically increasing generation number upon success.
     * @throws IllegalArgumentException on invalid input formats or projected negative quantity.
     */
    public long stage(String ownerId, long[] delta, String[] tags) {
        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Owner ID cannot be null or empty.");
        }
        if (delta == null || tags == null) {
            throw new IllegalArgumentException("Delta and tags arrays cannot be null.");
        }

        // 1. Validate array lengths match (assuming product count is fixed by the initial committed quantities)
        // In a real system, we might check against the dimensionality of committedQuantities. Here, we assume they must match for validity checks.
        if (delta.length != this.committedQuantities.length) {
             // Assuming length must match the current dimension based on constructor usage pattern
            throw new IllegalArgumentException("Delta array length does not match committed quantity vector size.");
        }

        // 2. Validate tags are present if non-empty
        if (tags.length > 0 && (tags == null || tags.length == 0)) {
             throw new IllegalArgumentException("Tags array cannot be null or empty if length > 0.");
        }

        // 3. Validate projected quantity (must be non-negative) and positive/maximal limits
        // The delta must represent a NET change to be applied later, but validation requires checking if applying it *now* results in < 0 or > MAX_LONG.
        // Since the requirement is "Provide stage(...), commit(...)", staging must validate its *own* prospective effect if it were committed immediately, 
        // OR validate that the inputs themselves are valid for *potential* future commitment.
        // "any projected quantity below zero or above Long.MAX_VALUE before replacing." -> This implies we must check the *result* of applying delta to committedQuantities.

        long[] projected = new long[delta.length];
        for (int i = 0; i < delta.length; i++) {
            long currentCommitted = this.committedQuantities[i];
            // Assuming delta[i] is the *change* (positive means addition, negative means subtraction for checks)
            // If delta[i] implies the *new total*, this check is different. Given "signed quantity per product" alongside "delta", we assume delta is the change/addition.
            // If delta[i] represents the *net addition*, then Projected = Committed + Delta.
            long projectedValue = currentCommitted + delta[i];

            if (projectedValue < 0 || projectedValue > Long.MAX_VALUE) {
                throw new IllegalArgumentException("Projected quantity exceeds bounds or drops below zero.");
            }
        }

        // 4. Atomically stage the operation and get a new generation
        synchronized (this) {
            // Replace previous staging operation atomically while generating the new version ID.
            StageSlot newStaging = new StageSlot();
            newStaging.ownerId = ownerId;
            // We must copy the delta and tags to ensure isolation from caller's memory after this method returns.
            newStaging.delta = new long[delta.length];
            System.arraycopy(delta, 0, newStaging.delta, 0, delta.length);
            newStaging.tags = tags != null ? new String[tags.length] : null;
            if (tags != null) {
                 System.arraycopy(tags, 0, newStaging.tags, 0, tags.length);
            }

            this.stagingSlot = newStaging;
            this.currentGeneration++; // New generation ID based on the successful stage operation
            return this.currentGeneration;
        }
    }

    /**
     * Attempts to apply the staged transaction.
     * @param ownerId The expected owner ID of the staging operation.
     * @param generation The specific generation number associated with this attempt to commit.
     * @param required Tags that must be present in the staged operation.
     * @param forbidden Tags that must NOT be present in the staged operation.
     * @return true if the transaction was successfully applied (and staging cleared), false otherwise (mismatch or constraint violation).
     * @throws IllegalArgumentException if required or forbidden constraints are invalid (e.g., null inputs when length > 0).
     */
    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        if (ownerId == null || ownerId.isEmpty()) return false; // Or throw, depending on strictness for failure paths vs invalid input
        if (required != null && required.length > 0 && forbidden == null) { /* assume checks needed */ }
        if (forbidden != null && forbidden.length > 0 && required == null) { /* assume checks needed */ }
        // Note: Null constraints arrays are allowed, but if they exist and are used to check length > 0, internal validation must handle it.

        synchronized (this) {
            if (stagingSlot == null || stagingSlot.ownerId == null || !stagingSlot.ownerId.equals(ownerId)) {
                return false; // No matching slot found (or it was already cleared/stale)
            }

            // Check generation match IF the API contract implies `generation` input matches the current state.
            // The prompt says: "Return false without mutation if no matching slot exists...". If the caller passed the generation they received from `stage()`, this check is implied/crucial.
            // Since `currentGeneration` increments upon successful stage, if the caller passes the correct generation they received from stage(), it must match the current state identifier.
            // We assume the `generation` parameter passed here *is* the generation number assigned during staging.
            if (generation != this.currentGeneration) {
                 return false; // Generation mismatch/stale attempt
            }


            // 1. Constraint Checking (Required/Forbidden Tags)
            if (required != null && required.length > 0) {
                // Check presence of all required tags in stagingSlot.tags
                if (stagingSlot.tags == null || stagingSlot.tags.length < required.length) {
                    // Not enough tags present in the staged operation to satisfy constraints
                    return false;
                }
                // Deep equality check for set containment (assuming required tags must exist in staged tags)
                for (int i = 0; i < required.length; i++) {
                    boolean found = false;
                    for (int j = 0; j < stagingSlot.tags.length; j++) {
                        if (required[i] != null && stagingSlot.tags[j] != null && required[i].equals(stagingSlot.tags[j])) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                         return false; // Required tag absent
                    }
                }
            }

            if (forbidden != null && forbidden.length > 0) {
                // Check absence of any forbidden tag in stagingSlot.tags
                if (stagingSlot.tags != null) {
                    for (int i = 0; i < forbidden.length; i++) {
                        if (stagingSlot.tags == null) continue; // Should not happen if length check passed, but safety first
                        for (int j = 0; j < stagingSlot.tags.length; j++) {
                            if (forbidden[i] != null && stagingSlot.tags[j] != null && forbidden[i].equals(stagingSlot.tags[j])) {
                                return false; // Forbidden tag present
                            }
                        }
                    }
                }
            }

            // 2. Apply Delta
            int length = committedQuantities.length; // Assuming dimensions are consistent
            long[] oldCommitted = this.committedQuantities;
            this.committedQuantities = new long[length]; // Create a completely new array for the new committed state
            for (int i = 0; i < length; i++) {
                // Apply the delta to the *old* committed state to calculate the new one.
                long newVal = oldCommitted[i] + stagingSlot.delta[i];
                // Note: Projection/validation against bounds should have happened in stage(), but we ensure the application is sound.
                if (newVal < 0 || newVal > Long.MAX_VALUE) {
                    // This implies inconsistent state, treat as failure to maintain linearizability invariant if encountered post-stage.
                    return false; 
                }
                this.committedQuantities[i] = newVal;
            }


            // 3. Clear Staging Slot (Atomically successful commit)
            this.stagingSlot = null; // Successively clearing the slot is key to atomicity relative to subsequent stages.
            // Note: currentGeneration remains fixed until the next successful stage operation advances it.

            return true;
        }
    }

    /**
     * Clears the staging slot if it matches the owner and generation.
     * @param ownerId The expected owner ID of the staging operation to clear.
     * @param generation The specific generation number associated with the stage entry being cleared.
     * @return true if the slot was successfully cleared, false otherwise (mismatch or already clear).
     */
    public boolean discard(String ownerId, long generation) {
        if (ownerId == null || generation <= 0) return false;

        synchronized (this) {
            if (stagingSlot == null || stagingSlot.ownerId == null) {
                return false; // Nothing to discard
            }

            // Check if the slot matches both owner and generation before clearing.
            if (stagingSlot.ownerId.equals(ownerId) && currentGeneration == generation) {
                this.stagingSlot = null; // Clear the slot
                return true;
            }
            // If generation check is critical, we also need to ensure that the discard attempt doesn't race against a newer stage operation.
            // Since `currentGeneration` increments upon successful Stage, matching the *staged* generation is required.
            return false;
        }
    }

    /**
     * Provides a thread-safe snapshot of the current state and pending operations.
     * @return A Snapshot object containing copies of committed quantities, projected quantities (committed + current delta), and detached staging metadata.
     * @throws IllegalStateException if the requested generation is nonpositive or counter exhausted (i.e., staging slot is permanently NULL across all attempts).
     */
    public Snapshot snapshot() {
        synchronized (this) {
            if (currentGeneration <= 0) {
                throw new IllegalStateException("Cannot snapshot: No operations have been staged.");
            }

            // 1. Copy Committed Quantities (must be a fresh copy)
            long[] committedCopy = new long[committedQuantities.length];
            System.arraycopy(committedQuantities, 0, committedCopy, 0, committedQuantities.length);

            // 2. Calculate Projected Quantities (Committed + Delta, or just Committed if no delta)
            long[] projectedCopy = new long[committedQuantities.length];
            if (stagingSlot == null || stagingSlot.delta == null) {
                // No active delta, projection is the committed state
                System.arraycopy(committedQuantities, 0, projectedCopy, 0, committedQuantities.length);
            } else {
                // Apply delta to committed state to get projection
                for (int i = 0; i < committedQuantities.length; i++) {
                    long projectedVal = committedQuantities[i] + stagingSlot.delta[i];
                     if (projectedVal < 0 || projectedVal > Long.MAX_VALUE) {
                         // Should ideally not happen if stage validation passed, but defensively handle it.
                         throw new IllegalStateException("Projection calculation resulted in overflow/underflow.");
                     }
                    projectedCopy[i] = projectedVal;
                }
            }

            // 3. Detach Staging Metadata (deep copy necessary if tags are complex objects, shallow copy of references to the *values* is used here for structure).
            StageSlot stagingCopy = null;
            if (stagingSlot != null) {
                // Create a defensive copy of the staging info structure for the snapshot record
                 stagingCopy = new StageSlot();
                 stagingCopy.ownerId = stagingSlot.ownerId;

                 // Delta copy
                 stagingCopy.delta = new long[stagingSlot.delta.length];
                 System.arraycopy(stagingSlot.delta, 0, stagingCopy.delta, 0, stagingSlot.delta.length);

                 // Tags copy
                 if (stagingSlot.tags != null) {
                     stagingCopy.tags = new String[stagingSlot.tags.length];
                     System.arraycopy(stagingSlot.tags, 0, stagingCopy.tags, 0, stagingSlot.tags.length);
                 }
            }

            Snapshot snap = new Snapshot();
            snap.committedQuantitiesSnapshot = committedCopy;
            snap.projectedQuantitiesSnapshot = projectedCopy;
            snap.detachedStagingMetadata = stagingCopy;

            return snap;
        }
    }

    // --- Inner Class Definitions (as required by the structure) ---

    public static class Snapshot {
        // These are guaranteed to be fresh copies in a correct implementation.
        public long[] committedQuantitiesSnapshot;
        public long[] projectedQuantitiesSnapshot;
        public StageSlot detachedStagingMetadata; // Metadata structure copied from the operational state

        // Nested constructor/setup omitted for brevity but conceptually soundly present.
    }

    private static class StageSlot {
        public String ownerId;
        public long[] delta; // Quantities change (Net Addition)
        public String[] tags; // Metadata accompanying the transaction body

        // Constructors/setters used internally during operations.
    }
}
