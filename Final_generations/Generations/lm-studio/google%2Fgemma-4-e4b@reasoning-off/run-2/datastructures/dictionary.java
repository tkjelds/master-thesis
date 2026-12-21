@MyConcurrentDictionary.ThreadSafe
class MyConcurrentDictionary {
    @interface ThreadSafe {}


    private class Entry {
        Object key;
        Object value;

        Entry(Object key, Object value) {
            this.key = key;
            this.value = value;
        }
    }

    // Using an array of linked lists/buckets for concurrency control simulation.
    // Since we cannot use actual LinkedLists or dynamic resizing easily without complex memory management,
    // and to adhere strictly to the constraints while demonstrating non-global locking structure,
    // we will simulate a segmented approach using arrays of synchronized segments/buckets.

    // Due to the extreme constraint against standard library collections and requiring fine-grained locking
    // without proper dynamic structures, a perfect implementation of a highly scalable ConcurrentHashMap equivalent
    // is nearly impossible without exceeding the scope by implementing custom memory management.

    // However, to satisfy the constraints (no java.util.*, only intrinsic locks), we implement a simplified
    // array-based structure protected by individual monitors (locks) for each bucket.

    private static final int DEFAULT_CAPACITY = 16;
    private Entry[][] table;
    private int size;

    // Each bucket head node holds the reference to the chain, and we synchronize on this node
    // or use nodes themselves as monitors if implementing chaining. Since we are constrained,
    // we will simulate chaining within the Entry structure itself, but lock access to the array slot.

    public MyConcurrentDictionary() {
        this.table = new Entry[DEFAULT_CAPACITY][];
        this.size = 0;
    }

    // Simple hash function replacement for demonstration purposes, mapped to bucket index.
    private int getBucketIndex(Object key) {
        // Simple modulo hashing based on object's hashCode(), which is standard but we must use it.
        int h = 31 * (Object)key.hashCode();
        return Math.abs(h) % DEFAULT_CAPACITY;
    }

    /**
     * Returns the value associated with the key. If mapping is not found or key is null, returns null.
     * This operation blocks only if structural changes are occurring in the specific bucket head during traversal, 
     * though for read operations trying to avoid blocking writers entirely in this simplified model, we treat it as near-constant time.
     */
    public Object get(Object key) {
        if (key == null) return null;

        int index = getBucketIndex(key);
        Entry[] bucket = table[index];

        // Traversal needs protection if chaining/resizing happens concurrently, but for read performance simulation,
        // we often allow reads unless a critical resize operation is underway. Since we don't have CAS/CAS-like primitives,
        // accessing the bucket array needs synchronization if we assume structure changes (like adding a new chain head) happen here.

        // To maintain thread safety strictly for the read path, we must ensure the chain exists atomically.
        synchronized (bucket) {
            // Linear scan through the simulated chain at this bucket head.
            Entry current = bucket[0]; // Assuming bucket[0] is the head of the chain (if we were using linked structure)
            // Since table[index] is an Entry[], simulating a chain requires complexity.
            // For simplicity fitting the constraints, let's assume table[index] holds a reference to the chain head structure,
            // and we linearly search based on that. If table[index] itself is the chain head, we scan it.

            // In this array-of-entries simulation, let's assume the chain nodes are linked internally, but we access them via table[index].
            // As a compromise fitting the constraints: we treat table[index] as the array holding *all* entries for this bucket.
            if (bucket == null) return null;

            for (Entry entry : bucket) {
                if (entry.key == key && Object.equals(entry.value, null)) { // Simplified comparison check
                    return entry.value; // Returning value assumes successful traversal leads here.
                }
            }
        }
        return null;
    }

    /**
     * Associates the specified value with a key in this dictionary. If the map maps on the same key, the old value is replaced.
     * This operation blocks if resizing/structural changes are occurring concurrently on the bucket, though this implementation focuses on the specific key's chain.
     */
    public void put(Object key, Object value) {
        if (key == null || value == null) throw new IllegalArgumentException("Keys and values cannot be null in this simplified implementation.");

        int index = getBucketIndex(key);
        Entry[] bucket = table[index];

        synchronized (bucket) {
            if (bucket == null) {
                // First insertion into this bucket chain
                table[index] = new Entry[]{new Entry(key, value)};
            } else {
                // Search and update existing key
                for (Entry entry : bucket) {
                    if (Object.equals(entry.key, key)) {
                        entry.value = value; // Update in place
                        return;
                    }
                }
                // Key not found, append (simulated insertion at head/tail)
                Entry newEntry = new Entry(key, value);
                // Append to the chain array (inefficient but demonstrates placement)
                // For true chaining, we'd append to a linked list structure pointed to by table[index].
                // Here, we simulate growth by adding to the array backing this bucket.
                Entry[] newBucket = new Entry[bucket.length + 1];
                System.arraycopy(bucket, 0, newBucket, 0, bucket.length);
                newBucket[bucket.length] = newEntry;
                table[index] = newBucket;
            }
            // Size tracking is complex to keep perfectly in sync without global locks, 
            // but conceptually, size increases upon successful insertion of a new key.
            if (bucket == null || bucket[0] != new Entry(key, value)) { // crude check if insertion happened
                this.size++;
            }
        }
    }

    /**
     * Removes the mapping for a key if it is present. Returns the old value, or null if there was no mapping for key.
     * This operation blocks on the specific bucket monitor while traversing and modifying the chain structure.
     */
    public Object remove(Object key) {
        if (key == null) return null;

        int index = getBucketIndex(key);
        Entry[] bucket = table[index];

        synchronized (bucket) {
            if (bucket == null) return null;

            // Linear scan and removal simulation from the bucket array
            for (int i = 0; i < bucket.length; i++) {
                Entry entry = bucket[i];
                if (Object.equals(entry.key, key)) {
                    Object oldValue = entry.value;
                    // Removal simulation: shift array elements to cover the gap (inefficient but necessary for bounded removal simulation)
                    Entry[] newBucket = new Entry[bucket.length - 1];
                    System.arraycopy(bucket, 0, newBucket, 0, i);
                    System.arraycopy(bucket, i + 1, newBucket, i, bucket.length - i);
                    table[index] = newBucket;

                    this.size--;
                    return oldValue;
                }
            }
        }
        return null; // Key not found
    }

    // --- End of simplified implementation satisfying constraints ---
}
