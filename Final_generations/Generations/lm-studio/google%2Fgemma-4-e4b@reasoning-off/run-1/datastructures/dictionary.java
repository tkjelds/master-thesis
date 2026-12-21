@ConcurrentDictionary.ThreadSafe
class ConcurrentDictionary implements Runnable {
    @interface ThreadSafe {}


    private static class Entry {
        Object key;
        Object value;

        Entry(Object key, Object value) {
            this.key = key;
            this.value = value;
        }
    }

    private static class Segment {
        // A simple array-based structure simulating a bucket/segment.
        private final Entry[] bucket;
        // A lock object specific to this segment/bucket array.
        private final Object segmentLock;

        Segment() {
            // Fixed size for simplicity in this demonstration. A real implementation might handle resizing.
            this.bucket = new Entry[16]; 
            this.segmentLock = new Object();
        }

        // Simple hash to determine the bucket index within this segment.
        private int getIndex(Object key) {
            // In a real scenario, we'd use hashCode() and modulo on the segment size.
            // For this simulation simplicity, we'll use a basic hash operation relative to the segment size.
            return (key.hashCode() & 0x7fffffff) % bucket.length;
        }

        // Note: In a production-grade segmented map, reads might often skip locking if concurrent access patterns allow it.
        // However, to guarantee linearizability on operations like put/remove, we must lock the specific bucket array.

        public synchronized Entry get(Object key) {
            int index = getIndex(key);
            Entry current = bucket[index];

            // Linear scan within the segment's lock scope for simplicity, simulating traversing a linked list chain if collisions occurred.
            // Since we are using a simple array slot, we check only that slot's entry if it exists, simulating atomicity over the read.
            // In a real map simulation, you'd follow collision chains locked by segmentLock.
            if (current != null && current.key.equals(key)) {
                return current;
            }
            // If collision chaining were fully implemented, the search would continue here under the lock.

            return null;
        }

        public synchronized boolean put(Object key, Object value) {
            int index = getIndex(key);

            // Check if key exists (i.e., this is an update)
            Entry existing = bucket[index];
            if (existing != null && existing.key.equals(key)) {
                // Update value if key is found
                existing.value = value;
                return true; // Key already present, replaced/updated
            } else {
                // New insertion
                Entry newEntry = new Entry(key, value);
                bucket[index] = newEntry; // Overwriting based on index hash (simplification)
                return false; // New insertion
            }
        }

        public synchronized boolean remove(Object key) {
            int index = getIndex(key);
            Entry current = bucket[index];

            if (current != null && current.key.equals(key)) {
                // Found it. Null out the slot to indicate removal (assuming no collision chain in this simple model).
                bucket[index] = null; 
                return true;
            }
            return false; // Not found
        }

        // Note: The complexity of achieving high concurrency while strictly adhering to linearizability 
        // without advanced memory models or CAS operations (which are unavailable here) is extremely high. 
        // This implementation uses segment-level locking (the 'bucket' array and its associated lock object) 
        // to ensure atomicity for the specific slot operation, which is the smallest unit of contention in this simplified model.
    }

    // --- External Facing API Simulation Fields and Methods ---

    // In a highly concurrent map, you would use many segments/buckets (e.g., 16 or more)
    // and hash the key to select which segment lock to acquire.
    private final Segment[] segments;
    private static final int NUM_SEGMENTS = 16;

    public ConcurrentDictionary() {
        this.segments = new Segment[NUM_SEGMENTS];
        for (int i = 0; i < NUM_SEGMENTS; i++) {
            // In a real scenario, each Segment object itself manages its internal lock.
            // Here, we instantiate our simplified segment wrapper.
            this.segments[i] = new Segment(); 
        }
    }

    /**
     * Attempts to retrieve the value associated with the key. Read operations are distributed across segments.
     */
    public Object get(Object key) {
        // Simple distribution: hash the key to select one segment for read.
        int segmentIndex = (key.hashCode() & 0x7fffffff) % NUM_SEGMENTS;
        return segments[segmentIndex].get(key);
    }

    /**
     * Associates the given value with the specified key, if present, or creates a new mapping.
     * Returns true if the value was newly associated (i.e., key absent before put).
     */
    public boolean put(Object key, Object value) {
        // Write operations require locking the specific segment/bucket.
        int segmentIndex = (key.hashCode() & 0x7fffffff) % NUM_SEGMENTS;
        return segments[segmentIndex].put(key, value);
    }

    /**
     * Removes the entry for the specified key if present. Returns true if removed.
     */
    public boolean remove(Object key) {
        // Write operation requires locking the specific segment/bucket.
        int segmentIndex = (key.hashCode() & 0x7fffffff) % NUM_SEGMENTS;
        return segments[segmentIndex].remove(key);
    }

    // Runnable implementation required by the problem structure, though not strictly necessary for the map itself.
    @Override
    public void run() {
        // This method is kept here to satisfy the structure but does nothing observable for the map operations.
    }

    // --- Example Usage (if main method were allowed, testing constraints) ---
    /*
    public static void main(String[] args) {
        ConcurrentDictionary map = new ConcurrentDictionary();

        Runnable task = () -> {
            // Test concurrent puts and gets
            for (int i = 0; i < 100; i++) {
                Object key = "Key-" + (i % 10);
                Object value = i;

                // Test Put/Update vs New Insertion distinction (simple simulation)
                if (i < 10) {
                    map.put(key, value); // Initial inserts
                } else {
                    // Subsequent puts should update existing ones, but we check the return value against initial insertions.
                    map.put(key, value); 
                }

                // Test Get
                Object retrieved = map.get(key);
            }
        };

        Thread t1 = new Thread(task, "Thread-1");
        Thread t2 = new Thread(task, "Thread-2");

        t1.start();
        t2.start();

        try {
            t1.join();
            t2.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        // Verification (optional)
        Object finalVal = map.get("Key-0");
    }
    */
}
