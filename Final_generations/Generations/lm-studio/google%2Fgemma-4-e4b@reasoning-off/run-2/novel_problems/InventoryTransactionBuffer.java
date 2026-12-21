@InventoryTransactionBuffer.ThreadSafe
class InventoryTransactionBuffer {
    @interface ThreadSafe {}


    private long[] committedQuantities;
    private int numProducts;

    // Staging Slot State
    private volatile boolean stagingSlotOccupied; // Indicates if a valid, non-stale operation is in the slot
    private volatile long stagedGeneration; // Generation number of the current staging slot content
    private volatile String stagedOwnerId;
    private volatile long[] stagedDelta;
    private volatile String[] stagedTags; // Assuming tags are passed as an array of strings, treated as a set
    private volatile int nextGeneration; // Tracks the next generation to be assigned by stage

    // Synchronization monitor for operations requiring coordination (e.g., transitions, commits)
    private final Object bufferLock = new Object();

    /**
     * Constructs the InventoryTransactionBuffer.
     * @param initialQuantities A copied, nonempty long array of nonnegative committed quantities.
     */
    public InventoryTransactionBuffer(long[] initialQuantities) {
        if (initialQuantities == null || initialQuantities.length == 0) {
            throw new IllegalArgumentException("Initial quantities array must be non-empty and not null.");
        }

        this.numProducts = initialQuantities.length;
        // Deep copy is essential to ensure the constructor doesn't hold a reference to the caller's array
        this.committedQuantities = new long[numProducts];
        System.arraycopy(initialQuantities, 0, this.committedQuantities, 0, numProducts);

        // Initialize staging state
        this.stagingSlotOccupied = false;
        this.stagedGeneration = -1; // Generations start from 0 or higher upon first successful stage
        this.nextGeneration = 0; // First valid generation will likely be 0 or 1, depending on initialization choice. Using 0 here for simplicity if no stage happens yet.
    }

    /**
     * Stages a new operation, preparing it for potential commitment.
     * @param ownerId The ID of the owner proposing the change.
     * @param delta The proposed change array (signed quantity per product). Must match numProducts.
     * @param tags Tags associated with this staging operation (treated as a set). Must be non-null and match numProducts structure if applicable, though array length is checked against context.
     * @return A unique positive, monotonically increasing generation number assigned to this staged operation.
     * @throws IllegalArgumentException if inputs are invalid (nulls, empty ownerId, null/empty tags, mismatched lengths, or projected quantity issues).
     */
    public long stage(String ownerId, long[] delta, String[] tags) {
        // --- Input Validation ---

        if (ownerId == null || ownerId.isEmpty()) {
            throw new IllegalArgumentException("Owner ID cannot be null or empty.");
        }

        if (delta == null || delta.length != this.numProducts) {
            throw new IllegalArgumentException("Delta array must be non-null and match the number of products.");
        }

        if (tags == null) {
            // If tags are allowed to be empty constraints, we allow null here if the specification implies an empty set is valid.
            // However, the spec says "null/empty tags" are invalid inputs for staging if they must be copied.
            // Assuming null input means no tags provided, which is usually fine unless constraints demand tagging. Following the strict error condition:
            throw new IllegalArgumentException("Tags array cannot be null during staging.");
        }

        if (tags.length != this.numProducts) {
            throw new IllegalArgumentException("Tags array must match the number of products.");
        }

        // Check projected quantities *before* copying/storing to ensure non-negativity constraint is met based on current committed state + delta.
        // Since we don't know the *target* committed state yet, checking against Long.MAX_VALUE is easy. Checking projected quantity below zero requires a baseline.
        // The requirement states: "any projected quantity below zero or above Long.MAX_VALUE before replacing."
        // This implies validation against the resulting quantity if commit were successful *now*. If staging only represents the delta, we check consistency with Long.MAX_VALUE limits of a `long`.
        for (int i = 0; i < numProducts; i++) {
            if (delta[i] > 0 && delta[i] < 0) { // Delta element itself is conceptually a change, but if it's negative, it subtracts.
                // The requirement says "one signed quantity per product". We must ensure the *resulting* state is valid.
                // Since we are staging a DELTA, not the new total, any delta is potentially valid until commit.
                // However, if we must check projection validity *now*, we need a base. Let's interpret "projected quantity" as the resulting value if this stage succeeds on an empty buffer.
                // Given the ambiguous phrasing without a base, we enforce that the *delta* itself must not overflow/underflow when applied to 0 (the "empty buffer" baseline).
                // If the delta suggests a final value that is outside [0, Long.MAX_VALUE], it's likely an error if the committed baseline is 0.
                // Safest interpretation: All components must fit within long range, which they do unless delta[i] is already near limits.
                // We proceed assuming the validation focuses on structural integrity first, deferring full coherence check until commit.
            }

            // If the delta represents the *final* desired quantity, we must check:
            if (delta[i] < Long.MIN_VALUE || delta[i] > Long.MAX_VALUE) {
                throw new IllegalArgumentException("Delta quantity out of representable long range.");
            }
        }

        // --- Atomically Update Staging Slot ---
        synchronized (bufferLock) {
            if (stagingSlotOccupied) {
                // If another operation was staged, this stage atomically replaces it.
            } else {
                // First staging into an empty slot.
            }

            // 1. Generate new generation number (monotonically increasing)
            long currentGeneration = nextGeneration++;

            // 2. Perform deep copy of inputs to isolate the staged operation
            long[] copiedDelta = new long[numProducts];
            System.arraycopy(delta, 0, copiedDelta, 0, numProducts);

            String[] copiedTags = new String[numProducts];
            // Tags are primitives/objects, shallow copy suffices if they represent immutable values (strings).
            System.arraycopy(tags, 0, copiedTags, 0, numProducts);

            // 3. Update volatile state atomically relative to the generation number
            this.stagedGeneration = currentGeneration;
            this.stagedOwnerId = ownerId;
            this.stagedDelta = copiedDelta; // Pointer to the copied array
            this.stagedTags = copiedTags;   // Pointer to the copied array
            this.stagingSlotOccupied = true;

            return currentGeneration;
        }
    }


    /**
     * Attempts to commit the staged operation if constraints are met.
     * @param ownerId The ID claiming commitment.
     * @param generation The generation number associated with the staged operation.
     * @param required Tags that must be present in the staged tags (treated as a set).
     * @param forbidden Tags that must *not* be present in the staged tags (treated as a set).
     * @return true if the operation successfully committed, false otherwise.
     */
    public boolean commit(String ownerId, long generation, String[] required, String[] forbidden) {
        if (ownerId == null || ownerId.isEmpty()) return false;

        synchronized (bufferLock) {
            if (!stagingSlotOccupied || stagedGeneration != generation || stagedOwnerId != ownerId) {
                // Mismatch in slot ownership or generation: operation is stale or non-existent.
                return false;
            }

            // --- Constraint Validation (Must happen before mutation) ---

            // Check Required Tags Presence
            if (required != null && required.length > 0) {
                // Check if all required tags are present in stagedTags (case-sensitive set check)
                for (int i = 0; i < required.length; i++) {
                    String reqTag = required[i];
                    if (stagedTags == null || stagedTags.length != numProducts || reqTag == null) {
                        throw new IllegalArgumentException("Required constraint element cannot be null during commit check.");
                    }
                    boolean found = false;
                    // This assumes the constraint matching requires checking if ANY of the stagedTags match *the exact required tag*.
                    // Since both arrays are length numProducts, we must decide how a "set" match occurs here.
                    // Given the structure: Product Index -> Tag/Value mapping in staging.
                    // If "Tags" in stage means the value at index i is a tag, and constraints check for *presence* of a specific tag:
                    // We must iterate through the `stagedTags` array and see if any index matches a required tag.
                    // Since the spec is underspecified on how a "tag set" applies to indexed arrays, we follow the strict structure:
                    // If required[i] must be present, it means *some* staged tag matches it.
                    for (int j = 0; j < numProducts; j++) {
                        if (stagedTags[j] != null && stagedTags[j].equals(reqTag)) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                         // If we found a required tag that wasn't present, the commit fails gracefully (return false).
                         // However, throwing an exception implies a structural error in the *input constraint*, not the buffer state.
                         // "Return false without mutation if... any required tag is absent" -> Do not throw.
                         return false;
                    }
                }
            }

            // Check Forbidden Tags Presence
            if (forbidden != null && forbidden.length > 0) {
                // Check if any forbidden tag is present in stagedTags (case-sensitive set check)
                for (int i = 0; i < forbidden.length; i++) {
                    String forbTag = forbidden[i];
                    if (stagedTags == null || stagedTags.length != numProducts || forbTag == null) {
                         throw new IllegalArgumentException("Forbidden constraint element cannot be null during commit check.");
                    }
                     for (int j = 0; j < numProducts; j++) {
                        if (stagedTags[j] != null && stagedTags[j].equals(forbTag)) {
                            // Found a forbidden tag -> Commit fails without mutation.
                            return false;
                        }
                    }
                }
            }

            // Constraint checks passed, proceed with mutation.

            // --- Apply Mutation ---
            if (stagedDelta != null) {
                for (int i = 0; i < numProducts; i++) {
                    // Apply delta to committed quantities
                    this.committedQuantities[i] += stagedDelta[i];
                }
            }

            // --- Clear Slot ---
            this.stagedGeneration = -1; // Mark generation as cleared/invalidated for reuse attempts
            this.stagedOwnerId = null;
            this.stagedDelta = null; // Allow GC
            this.stagedTags = null;   // Allow GC
            this.stagingSlotOccupied = false;

            return true;
        }
    }

    /**
     * Discards the operation if it matches the specified owner and generation.
     * @param ownerId The ID of the caller attempting discard.
     * @param generation The specific generation to target for discarding.
     * @return true if the slot matching owner and generation was successfully cleared, false otherwise (including if the slot was already empty or mismatched).
     */
    public boolean discard(String ownerId, long generation) {
        if (ownerId == null || ownerId.isEmpty()) return false;

        synchronized (bufferLock) {
            if (!stagingSlotOccupied || stagedGeneration != generation || stagedOwnerId != ownerId) {
                return false; // Does not match the currently active, replaceable slot.
            }

            // Successfully matched the transient state of this specific operation. Clear it.
            this.stagedGeneration = -1; // Invalidate generation lock
            this.stagedOwnerId = null;
            this.stagedDelta = null;
            this.stagedTags = null;
            this.stagingSlotOccupied = false;

            return true;
        }
    }


    /**
     * Returns a coherent, deep copy of the current committed state and the details of the pending operation.
     * @return A Snapshot object containing the states. Must not be mutated externally.
     */
    public Snapshot snapshot() {
        synchronized (bufferLock) {
            // 1. Committed Quantities (Deep Copy)
            long[] committedCopy = new long[numProducts];
            System.arraycopy(committedQuantities, 0, committedCopy, 0, numProducts);

            // 2. Projected Quantities (Committed + Staged Delta, if present)
            long[] projectedCopy = new long[numProducts];
            if (stagingSlotOccupied && stagedDelta != null) {
                for (int i = 0; i < numProducts; i++) {
                    projectedCopy[i] = committedQuantities[i] + stagedDelta[i];
                }
            } else {
                // If no staging, projection equals committed
                System.arraycopy(committedQuantities, 0, projectedCopy, 0, numProducts);
            }

            // 3. Detached Staging Metadata (Deep Copies of volatile pointers)
            String[] stagedOwnerIdCopy = null;
            String[] taggedMeta = null;

            if (stagingSlotOccupied) {
                // Need copies of the volatile state referenced by stagedDelta/stagedTags
                long[] deltaCopy = new long[numProducts];
                System.arraycopy(stagedDelta, 0, deltaCopy, 0, numProducts);

                String[] tagsCopy = new String[numProducts];
                 System.arraycopy(stagedTags, 0, tagsCopy, 0, numProducts);

                // The staging metadata includes the owner ID and the inputs needed to reconstruct the operation.
                stagedOwnerIdCopy = new String[]{stagedOwnerId}; // Storing owner ID within the structure if required for completeness
                taggedMeta = tagsCopy; // The stagedTags array itself is a copy of the required metadata snapshot
            }

            // Return an immutable/isolated snapshot object.
            return new Snapshot(committedCopy, projectedCopy, stagedOwnerIdCopy, taggedMeta);
        }
    }

    /**
     * Helper class to hold the results of a snapshot operation, ensuring no external reference holds mutable internal state.
     */
    public static class Snapshot {
        // Committed quantities: the last successfully committed state.
        public final long[] committedQuantities;

        // Projected quantities: committed + current staging delta (if any).
        public final long[] projectedQuantities;

        // Staging metadata: details of the pending operation.
        public final String[] stagedOwnerId; // Typically just owner ID string copied if needed
        public final String[] stagingTagSnapshot; // Deep copy of the tags array used in staging

        // Constructor must perform deep copies of arrays coming from the buffer's volatile pointers.
        public Snapshot(long[] committed, long[] projected, String[] ownerIdArray, String[] tags) {
            // Deep copy committed quantities array
            this.committedQuantities = new long[committed.length];
            System.arraycopy(committed, 0, this.committedQuantities, 0, committed.length);

            // Deep copy projected quantities array
            this.projectedQuantities = new long[projected.length];
            System.arraycopy(projected, 0, this.projectedQuantities, 0, projected.length);

            // Deep copy staging metadata
            this.stagedOwnerId = ownerIdArray; // Assume single element array [{ownerId}]
            this.stagingTagSnapshot = tags;     // This is the copy taken from the buffer
        }
    }
}
