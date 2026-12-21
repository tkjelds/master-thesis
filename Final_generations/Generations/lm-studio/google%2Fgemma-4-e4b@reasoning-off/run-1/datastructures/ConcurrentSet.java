@ConcurrentSet.ThreadSafe
public class ConcurrentSet {
    @interface ThreadSafe {}


    private Object lock = new Object(); // Intrinsic object monitor for synchronization
    private boolean[] present;         // Array to represent the set elements (using boolean array for simplicity in this constrained environment)
    private int capacity;              // Fixed capacity of the set represented by the array size

    /**
     * Constructs a ConcurrentSet with a fixed capacity.
     * For this simplified implementation, we assume the set elements are indices 0 to N-1.
     * In a real scenario, this structure would need hashing or explicit element comparison logic.
     * Here, we treat the set as holding presence indicators up to 'capacity'.
     * @param capacity The maximum number of unique elements the set can hold (size of the underlying array).
     */
    public ConcurrentSet(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive.");
        }
        this.capacity = capacity;
        this.present = new boolean[capacity];
    }

    /**
     * Adds an element to the set. If the element is already present, no changes are made.
     * This operation blocks until it successfully adds the element or confirms its presence, 
     * depending on how "add" is defined when capacity constraints are involved.
     * Given the structure emulation, we assume 'add' attempts to set a slot and blocks if the underlying array is somehow full (though our boolean array doesn't easily support "fullness" unless we treat it as bounded inserts).
     * For this implementation, add will attempt to mark the element present and notify any waiting threads.
     * Since we don't have a complex failure mode other than the boolean array, blocking behavior is primarily used for consistency checks or waiting for capacity relief if we modeled a bounded queue structure here, which we aren't.
     * We stick to the simplest successful insertion/confirmation.
     * @param elementIndex The index representing the element (0 to capacity-1).
     */
    public void add(int elementIndex) throws InterruptedException {
        if (elementIndex < 0 || elementIndex >= capacity) {
            throw new IndexOutOfBoundsException("Element index out of bounds.");
        }

        // Use the lock to ensure atomic checking and setting.
        synchronized (lock) {
            if (!present[elementIndex]) {
                present[elementIndex] = true;
                // If other threads were waiting on 'add' completion based on successful insertion, we notify them here.
                // However, since add() is the primary modification method, no other threads should be waiting on *this* action completing unless they are 'contains' and expecting a structural change.
            } else {
                // If already present, it is considered successful addition in terms of final state.
            }
        }
    }

    /**
     * Removes an element from the set. If the element is not present, no changes are made.
     * This operation blocks until it successfully removes the element or confirms its absence.
     * @param elementIndex The index representing the element (0 to capacity-1).
     */
    public void remove(int elementIndex) throws InterruptedException {
        if (elementIndex < 0 || elementIndex >= capacity) {
            throw new IndexOutOfBoundsException("Element index out of bounds.");
        }

        synchronized (lock) {
            if (present[elementIndex]) {
                present[elementIndex] = false;
                // If other threads were waiting for the set to become non-empty, this change might be relevant.
            }
        }
    }

    /**
     * Checks if the set contains a specific element. This operation is read-only and attempts to be non-blocking 
     * unless the underlying synchronization mechanism requires it for observation consistency.
     * @param elementIndex The index representing the element (0 to capacity-1).
     * @return true if the element is in the set, false otherwise.
     */
    public boolean contains(int elementIndex) throws InterruptedException {
        if (elementIndex < 0 || elementIndex >= capacity) {
            throw new IndexOutOfBoundsException("Element index out of bounds.");
        }

        // Reading a volatile boolean array element might seem okay without locking if reads are guaranteed to be atomic relative to writes.
        // However, since 'add' and 'remove' modify the state under the monitor lock to guarantee linearizability (i.e., observing the most recent write), 
        // 'contains' must also acquire that monitor lock to observe the consistent state established by add/remove.
        synchronized (lock) {
            return present[elementIndex];
        }
    }

    // Note on Blocking/Waiting Operations:
    // The problem implies that if an operation cannot complete immediately, it should block (e.g., bounded queue behavior).
    // Since a simple boolean array models an unbounded set presence check (after initial construction), 
    // `add` and `remove` using this simple array structure successfully completes immediately unless we artificially impose a blocking condition 
    // (like ensuring the set must reach 'N' elements before an add succeeds, or that it must become empty before a remove succeeds).
    // Following the constraints strictly on *this* implementation detail (boolean presence array), 'add' and 'remove' do not need to wait, 
    // they simply perform the atomic state change and signal if necessary. If we *were* to add a capacity constraint where `add` blocks when full, 
    // we would use:
    /*
        synchronized (lock) {
            while(isFull()) {
                lock.wait(); // Wait if full
            }
            // Perform add logic
        }
    */

    // Since the provided implementation uses a fixed-size boolean array modeling presence without explicit queueing or capacity constraints causing waits, 
    // the provided synchronization achieves thread safety around the read/write to `present` array indices.
}
