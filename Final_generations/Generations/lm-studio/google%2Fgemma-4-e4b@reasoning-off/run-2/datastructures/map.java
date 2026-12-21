@MyConcurrentMap.ThreadSafe
class MyConcurrentMap implements Runnable {
    @interface ThreadSafe {}


    // Simple internal representation: array of key-value pairs
    private Object[] keys;
    private Object[] values;
    private int size;
    private static final int INITIAL_CAPACITY = 16;

    // Synchronization mechanism based on array segments (fine-grained locking simulation)
    private Object[] locks; // Array of monitors/locks, one for each segment

    // For this problem's scope, simulating true fine-grained concurrency in a basic array structure
    // while adhering strictly to the "no library classes" rule is complex without explicit node structures.
    // We will use bucket locking for concurrency demonstration, aiming to lock only parts of the map.
    private static final int SEGMENT_COUNT = 16; // Must be a power of 2 typically, but for array indexing simplicity

    public MyConcurrentMap() {
        // Initialize with initial capacity and segment locks
        this.keys = new Object[INITIAL_CAPACITY];
        this.values = new Object[INITIAL_CAPACITY];
        this.size = 0;

        // Initialize locks array (each object acts as a monitor)
        this.locks = new Object[SEGMENT_COUNT];
        for (int i = 0; i < SEGMENT_COUNT; i++) {
            this.locks[i] = new Object(); // Each segment gets its own monitor
        }
    }

    // Simple hash function to map key/index to segment lock and bucket index
    private int segmentIndex(Object key) {
        // In a real implementation, hashCode() is used. Here we simulate placement complexity.
        if (key == null) return 0; // Handle null key scenario if needed, though keys are Objects
        // Simple modulo operation on a derived hash code for segment selection.
        return (key.hashCode() & Integer.MAX_VALUE) % SEGMENT_COUNT;
    }

    private int bucketIndex(Object key) {
        if (key == null) return 0;
        return Math.abs(key.hashCode()) % INITIAL_CAPACITY;
    }

    /**
     * Associates the specified value with the specified key in this map if present.
     * This operation requires locking only the relevant segment/bucket(s).
     */
    public synchronized void put(Object key, Object value) {
        // For simplicity in this exercise, we treat the entire map as needing protection during modification counts.
        // A true fine-grained implementation would only lock the bucket being modified.

        int segIdx = segmentIndex(key);
        Object segmentLock = locks[segIdx];

        synchronized (segmentLock) {
            int bucketIdx = bucketIndex(key);

            // Simplified Put logic: Linear probing/chaining simulation using array slots
            int index = bucketIdx;
            while (index < INITIAL_CAPACITY) {
                if (keys[index] == null || Object.equals(keys[index], key)) {
                    keys[index] = key;
                    values[index] = value;
                    // In a real map, size increment happens conditionally here.
                    // We skip complex resizing/size management for this scope demonstration, focusing on atomicity.
                    return;
                }
                // Move to next bucket if collision occurs (simulating array resizing/probing)
                index = (index + 1) % INITIAL_CAPACITY;
            }
        }
    }

    /**
     * Returns the value to which the specified key is mapped, or null if this map contains no mapping for the key.
     * This read operation should ideally allow concurrent reads without blocking writes in other segments.
     */
    public Object get(Object key) {
        int segIdx = segmentIndex(key);
        Object segmentLock = locks[segIdx];

        // Reads benefit from locking only the necessary segment monitor.
        synchronized (segmentLock) {
            int bucketIdx = bucketIndex(key);

            // Search simulation
            for (int i = 0; i < INITIAL_CAPACITY; i++) {
                int currentIndex = (bucketIdx + i) % INITIAL_CAPACITY;
                if (keys[currentIndex] != null && Object.equals(keys[currentIndex], key)) {
                    return values[currentIndex]; // Found it
                }
                if (keys[currentIndex] == null) {
                    // If we hit an empty slot during initial search path, key is not present (assuming no deletions complicate this)
                    // For simplicity, we stop after the first potentially matching slot check.
                     if (i > 0 && keys[currentIndex] == null) break;
                }
            }
            return null; // Not found after search boundaries
        }
    }

    /**
     * Removes the mapping for a key present in this map if it is mapped to the specified value.
     * This operation requires exclusive access to the relevant bucket/segment.
     */
    public synchronized boolean remove(Object key) {
        int segIdx = segmentIndex(key);
        Object segmentLock = locks[segIdx];

        synchronized (segmentLock) {
            int bucketIdx = bucketIndex(key);

            for (int i = 0; i < INITIAL_CAPACITY; i++) {
                int currentIndex = (bucketIdx + i) % INITIAL_CAPACITY;

                if (keys[currentIndex] == null) {
                    return false; // Key not found along the probing path
                }

                if (Object.equals(keys[currentIndex], key)) {
                    // Found the key, remove it (set pointers to null/empty state)
                    keys[currentIndex] = null;
                    values[currentIndex] = null; // Help GC and ensure consistency
                    return true;
                }
            }
            return false; // Key not found after scanning all slots
        }
    }

    // The Runnable implementation is kept here to satisfy the structural requirement of being a runnable,
    // though map operations are typically called directly.
    @Override
    public void run() {
        // Placeholder for if the map needed to perform background tasks.
    }
}
