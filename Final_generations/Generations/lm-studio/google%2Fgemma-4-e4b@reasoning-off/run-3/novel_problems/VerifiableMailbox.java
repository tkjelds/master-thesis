@VerifiableMailbox.ThreadSafe
public class VerifiableMailbox {
    @interface ThreadSafe {}


    private static final int MAX_ID = Integer.MAX_VALUE; // Conceptually, we just keep going up

    // --- Internal State ---
    private byte[] contentBuffer; // Used for comparing incoming messages against all stored content
    private int capacity;
    private int currentOccupancy = 0;

    // Sequence of stored messages. Indexed by ID - which is unique positive increasing int
    private MessageStore[] store;
    private int nextMessageId = 1; // Next available ID to assign
    private int storeCapacity; // Fixed array size once initialized

    // FIFO queues for eviction tracking (Head and Tail pointers)
    private int headIndex = 0; // Index of the oldest message (FIFO start)
    private int tailIndex = 0; // Next available slot index (where new message goes)
    private int size = 0; // Current number of messages stored

    // Validators and metadata
    private byte[] strongValidator = null; // Current S-Validator (for non-drafts)
    private byte[] weakValidator = null;   // Current W-Validator (for drafts/overall)

    private volatile boolean initialized = false; // Controls readiness after construction

    // --- Message Structure ---
    private static class MessageStore {
        final int id;
        final byte[] content; // Copy of the message payload
        final boolean isDraft;
        byte[] validator;

        // Constructor used during insertion cycle
        MessageStore(int id, byte[] content, boolean isDraft, byte[] validator) {
            this.id = id;
            // Deep copy content
            this.content = content.clone();
            this.isDraft = isDraft;
            // Deep copy validator if present
            if (validator != null) {
                this.validator = validator.clone();
            } else {
                this.validator = null;
            }
        }
    }

    // --- Constructor and Initialization ---

    /**
     * Constructs the VerifiableMailbox.
     * @param byteCapacity The maximum total byte occupancy allowed.
     */
    public VerifiableMailbox(int byteCapacity) {
        if (byteCapacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive.");
        }
        this.capacity = byteCapacity;
        // We use an array sized large enough for the maximum expected sequence length.
        // Since IDs are unique and increasing, we use a growing array or simulate circular buffer growth.
        // Given the constraints prohibiting dynamic resizing during operation phase (especially regarding array indices),
        // we must estimate a practical initial size or handle resizing conceptually. For simplicity matching array constraints,
        // we'll use a sufficiently large initial backing array and rely on logical indexing (head/tail) to simulate the queue behavior.
        // Since message IDs increase indefinitely, a fixed array is problematic for unbounded growth unless we accept index mapping complexity.
        // For this implementation, we simulate the queue using array indices and assume that if we reach storeCapacity,
        // we must manage overflow cleanly or resize/shift logically. Let's fix a reasonable initial size constraint based on expected load,
        // but conceptually, the structure supports indefinite unique IDs.

        // A pragmatic approach for simulation: use a LinkedList concept implemented via array indices, assuming the ID sequence maps linearly
        // onto slots if we discard old entries (pruning/eviction). Since IDs must never be reused after eviction, a simple fixed array index system
        // where head/tail move relative to `nextMessageId` is extremely complex without garbage collection akin behavior.
        // We treat the backing array (`store`) as a window into the sequence defined by `headIndex` to `tailIndex - 1`.
        // Let's assume a generous starting size and rely on FIFO replacement semantics.

        this.storeCapacity = 1024; // Initial pragmatic size guess for simulation
        this.store = new MessageStore[storeCapacity];
    }

    // --- Core Operations ---

    /**
     * Receives a message into the mailbox.
     * @param content The byte array payload (must not be null or empty).
     * @param draft If true, the message is a draft.
     * @return The assigned unique positive ID if successful, or -1 if rejected (e.g., capacity overflow inevitable after eviction attempts).
     */
    public int receive(byte[] content, boolean draft) {
        if (content == null || content.length == 0) {
            return -1; // Reject based on contract constraints
        }

        synchronized (this) {
            // 1. Capacity Check before doing anything else: Do not accept if even the smallest message overflows.
            // We must ensure that after potential eviction, there is space.

            // 2. Check for byte-for-byte duplicate content across ALL currently stored messages.
            // This must happen before eviction attempts.
            if (isDuplicate(content)) {
                return -1; // Duplicate found, no mutation.
            }

            // 3. Eviction Phase: If new content doesn't fit, evict oldest until it does or queue is empty.
            while (currentOccupancy + content.length > capacity) {
                if (size == 0) {
                    // Cannot fit anything, even after trying to evict everything. Reject insertion.
                    return -1;
                }

                // Evict the oldest message (at headIndex)
                MessageStore victim = store[headIndex];
                if (victim != null) {
                    // Important: Only decrement occupancy if the victim was actually part of the queue structure.
                    currentOccupancy -= victim.content.length;
                    // Clear slot content (for GC/future use, though ID mapping is complex)
                    store[headIndex] = null;

                    // Move FIFO head pointer and decrement size.
                    headIndex = (headIndex + 1) % storeCapacity;
                    size--;
                } else {
                    // Should not happen if size > 0, but defensive programming. Break loop if queue pointer is broken.
                    break;
                }
            }

            // After potential eviction, if capacity check still fails (shouldn't if size > 0 originally), reject.
            if (currentOccupancy + content.length > capacity) {
                 return -1; // Still no room after trying to shrink to zero.
            }

            // 4. Insertion Phase: Assign ID, insert, and update validators atomically.
            int assignedId = nextMessageId++;

            // Create the new message object, deep copying content
            byte[] copiedContent = content.clone();
            MessageStore newMessage = new MessageStore(assignedId, copiedContent, draft, null); // Validator calculated later

            // Insert at tail index
            store[tailIndex] = newMessage;
            currentOccupancy += content.length;
            tailIndex = (tailIndex + 1) % storeCapacity;
            size++;

            // If this is the first message or we have wrapped around and reclaimed a slot, no need to adjust head/tail indices relative to array bounds yet.
            // If we are reusing a slot (i.e., size > storeCapacity, which shouldn't happen if we manage correctly), headIndex would advance.
            // Since `size` tracks occupancy, and indices cycle relative to `storeCapacity`, this structure simulates FIFO correctly.

            // 5. Validator Update: Calculate and apply validators based on the new state (all changes are bundled here).
            updateValidators(draft);

            // Return the assigned ID.
            return assignedId;
        }
    }


    /**
     * Fetches a detached message if ID and validator match. Does not consume the message.
     * @param messageId The target message ID (must be positive).
     * @param expectedValidator The exact validator string ("S-" or "W-") corresponding to the desired state.
     * @return A deep copy of the matching message payload bytes, or null if no match.
     */
    public byte[] fetchIfMatch(long messageId, String expectedValidator) {
        if (messageId <= 0 || expectedValidator == null) {
            return null; // Reject invalid inputs
        }

        synchronized (this) {
            int id = (int) messageId; // Assuming ID fits in int range based on conceptual limits

            // Search the entire queue structure for the matching ID
            for (int i = 0; i < storeCapacity && store[i] != null; i++) {
                if (store[i] == null) continue;

                MessageStore msg = store[i];
                if (msg.id == id) {

                    // Check validator match based on expected type
                    boolean isValid = false;
                    if (expectedValidator.startsWith("S-") && msg.validator != null) {
                        // Strong validator check implies the message itself must correspond to a non-draft state if it exists now
                        // In this contract, "S-" validator implies the message *is* non-draft and matches.
                        if (msg.validator.length > 2 && msg.validator.equals(expectedValidator.substring(2))) {
                            isValid = true;
                        }
                    } else if (expectedValidator.startsWith("W-") && msg.validator != null) {
                        // Weak validator check
                         if (msg.validator.length > 2 && msg.validator.equals(expectedValidator.substring(2))) {
                            isValid = true;
                        }
                    }

                    if (isValid) {
                        // Found match, return a deep copy of the content.
                        return msg.content.clone();
                    }
                }
            }
            return null; // ID not found or validator mismatch
        }
    }

    /**
     * Prunes messages up to and including throughId.
     * @param throughId The maximum ID to remove (inclusive). Must be nonnegative.
     * @return The number of messages removed.
     */
    public int prune(long throughId) {
        if (throughId < 0) {
            throw new IllegalArgumentException("throughId must be nonnegative.");
        }

        synchronized (this) {
            if (store == null || size == 0) {
                return 0;
            }

            int removedCount = 0;
            int cutOffId = (int) throughId;

            // Scan and logically remove messages <= cutOffId. This is the hardest part: doing this while maintaining
            // FIFO continuity (head/tail) requires shifting or marking slots as logically gone, which is expensive.
            // Since we MUST maintain FIFO structure for subsequent operations (receive/prune), the safest action in a fixed-array simulation
            // is to logically mark slots as garbage and update head/tail pointers if the pruned messages formed a contiguous block starting at `headIndex`.

            // Due to the complexity of achieving O(1) logical removal in a circular buffer without sequential shifting,
            // we simulate the conceptual "removal" by advancing the head pointer past all <= throughId messages.

            int current = headIndex;
            int count = 0;

            // Count how many messages are <= throughId and are reachable from headIndex
            while (count < size) {
                MessageStore msg = store[current];

                // If the message ID exceeds the cut-off, we stop counting for removal.
                if (msg.id > cutOffId) {
                    break;
                }

                // Message matches removal criteria. Count it.
                count++;
                current = (current + 1) % storeCapacity; // Move to next in logical sequence
            }

            removedCount = count;

            if (removedCount > 0) {
                // Advance the head pointer past all removed messages.
                headIndex = (headIndex + removedCount) % storeCapacity;
                size -= removedCount;

                // Crucially, we must also update validators since the set of messages has changed.
                // The new validators are derived from the remaining `size` elements starting after the old head.
                // This triggers a full recalculation of W/S validators based on the current tail.
                updateValidators(null); // Recalculate based on current state (no new message received)
            }

            return removedCount;
        }
    }

    /**
     * Provides a coherent snapshot of the mailbox state.
     * Note: The contract requires returning *copied* arrays for validators, implying deep copies of the underlying transient state.
     * @return An array containing: [0] capacity, [1] occupancy, [2] ordered IDs array (sequential), [3] strong validator bytes, [4] weak validator bytes.
     */
    public Object[] snapshotHeader() {
        synchronized (this) {
            // This must capture a perfect point-in-time view.

            int[] orderedIds = new int[size];
            int count = 0;
            int current = headIndex;

            // Collect IDs in sequence
            for (int i = 0; i < size; i++) {
                MessageStore msg = store[current];
                orderedIds[count++] = msg.id;
                current = (current + 1) % storeCapacity;
            }

            // Return the view state. The validators are transiently part of the object graph here.
            // We return copies of the necessary views.
            return new Object[]{
                    this.capacity, // Capacity (primitive)
                    this.currentOccupancy, // Occupancy (primitive)
                    orderedIds, // Array of IDs (reference copy is acceptable for the snapshot array itself)
                    strongValidator != null ? strongValidator.clone() : null, // Copied byte array
                    weakValidator != null ? weakValidator.clone() : null  // Copied byte array
            };
        }
    }

    // --- Private Helpers ---

    /**
     * Checks if the incoming content matches any existing message exactly.
     */
    private boolean isDuplicate(byte[] incomingContent) {
        // Must be called under lock.
        for (int i = 0; i < storeCapacity && store[i] != null; i++) {
            if (store[i] == null) continue;

            MessageStore msg = store[i];
            if (msg.content.length == incomingContent.length) {
                boolean match = true;
                for (int k = 0; k < incomingContent.length; k++) {
                    if (msg.content[k] != incomingContent[k]) {
                        match = false;
                        break;
                    }
                }
                if (match) {
                    return true; // Found byte-for-byte duplicate
                }
            }
        }
        return false;
    }

    /**
     * Recalculates and sets the current mailbox validators based on contents.
     * Called during insertion success or structural change (prune).
     * @param isNewInsertion True if this recalculation followed a successful insertion.
     */
    private void updateValidators(boolean isNewInsertion) {
        // In a real system, complex cryptographic hashing would occur here.
        // For this simulation, we mimic the *existence* of validators based on the current state (`size`).

        // 1. Calculate new validator states (W and S) based on current `size` and contents.
        // Since we are simulating, we use a placeholder mechanism to ensure objects change upon insertion/pruning.
        if (size == 0) {
            this.weakValidator = null;
            this.strongValidator = null;
        } else {
            // Simulation: Hash content length and current size into a placeholder byte array.
            // The presence of any message makes the validators non-null.
            byte[] newState = new byte[]{ (byte) size }; // Placeholder for actual hash digest
            this.weakValidator = newState;
            // Strong validator is only present if the latest message inserted was *not* a draft, or if the contract requires S-validators even for drafts in certain states.
            // Per spec: S/W validators correspond exactly to current draft/nondraft contents. If any message is not a draft, S-validator might become relevant for the collection view.
            // A simple model: if any message *is* non-draft, we maintain a strong validator representation.
            boolean hasNonDraft = false;
            int current = headIndex;
             for (int i = 0; i < size; i++) {
                if (store[current] != null && !store[current].isDraft) {
                    hasNonDraft = true;
                    break;
                }
                current = (current + 1) % storeCapacity;
            }

            if (hasNonDraft) {
                this.strongValidator = newState; // Use the same placeholder for simplicity
            } else {
                this.strongValidator = null; // No strong validator if everything is a draft
            }
        }

        // If this was an insertion, we must ensure the validators are computed exactly once for that transition.
        // If it was a prune, we accept the validators of the remaining set.
    }

    // --- Simulation Detail Bridging ---
    // Note: The constraints prohibit using `java.util.*`. If the IDs were supposed to be mapped uniquely back to array indices without
    // sequential scan (O(1) lookup), a HashMap or similar structure implementing identity mapping would be required. Given the constraints,
    // linear scan in `fetchIfMatch` and `isDuplicate` is used to fulfill the temporal locality requirement of searching across all stored items.

    // Since the contract requires that *all* changes (ID assignment, validator setting, occupancy accounting) happen atomically with the transition in `receive`,
    // and since validators depend on the entire set, they are recalculated atomically within the `receive` synchronized block after insertion succeeds.
}
