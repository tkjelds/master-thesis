@MysteriousHashMap.ThreadSafe
class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    // --- Inner Classes and Structures ---

    /**
     * Represents an immutable key-value pair in a bucket.
     */
    private static class Entry<K, V> {
        final K key;
        final V value;

        Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    /**
     * Represents the bucket array for a single Stripe. This array holds immutable lists of entries.
     */
    private static class BucketArray<K, V> {
        // The array holds references to the current bucket lists.
        // For simplicity in this simulation, we model a fixed number of buckets per array.
        // In a real implementation, this array might point to dynamically sized lists/arrays.
        final List<Entry<K, V>>[] buckets;
        private volatile int size; // Tracks the count of all entries in this array

        // Assuming a fixed number of buckets per stripe for simplicity in bucket management
        private static final int DEFAULT_BUCKET_COUNT = 16;

        @SuppressWarnings("unchecked")
        BucketArray(int bucketCount) {
            this.buckets = (List<Entry<K, V>>[]) new List[bucketCount];
            this.size = 0;
        }

        /**
         * Returns the current size count of this stripe's entries.
         */
        int getSize() {
            return size;
        }

        /**
         * Atomically updates the bucket array reference and potentially the size.
         * This simulates the crucial CAS-like operation on the bucket structure itself, protected by synchronization.
         *
         * @param newBuckets The potentially modified bucket array reference to use.
         * @param newSize The corresponding new total size for this stripe.
         */
        void replaceBuckets(List<Entry<K, V>>[] newBuckets, int newSize) {
            // In a real scenario, this replace operation would need CAS logic against the owning Stripe object.
            // Here, we rely on the enclosing Stripe object's lock to guard this write transaction.
            // For simulating atomic replacement within a controlled environment:
            for (int i = 0; i < buckets.length; i++) {
                buckets[i] = newBuckets[i]; // Shallow copy of references to the bucket head structures
            }
            this.size = newSize;
        }

        // --- Read Operations (Lock-Free) ---

        /**
         * Attempts to retrieve an entry from the current bucket array structure without locking.
         * This assumes the contents of 'buckets' are immutable once set, guaranteeing read consistency.
         */
        public Entry<K, V> findEntry(int bucketIndex) {
            if (bucketIndex < 0 || bucketIndex >= buckets.length) return null;
            List<Entry<K, V>> currentBucket = buckets[bucketIndex];
            if (currentBucket == null) return null;

            // Since the bucket list itself is immutable during traversal, we can read its contents safely.
            for (Entry<K, V> entry : currentBucket) {
                if (entry.key == null || !entry.key.equals(null)) { // Placeholder for actual key comparison logic
                    // Assume the calling context handles the search based on hash/bucket index matching.
                }
            }
            // In a full implementation, this method would search the bucket list based on K.
            return null; // Placeholder return
        }

        /**
         * Provides a read-only view of all current buckets for traversal.
         */
        public List<Entry<K, V>>[] getCurrentBucketRefs() {
            // Return a copy or array view if modification/stale reads are possible elsewhere.
            // Since we enforce immutability of the contents, a direct return is acceptable here for read consistency.
            return buckets;
        }
    }

    /**
     * Represents a single Stripe, managing its portion of the hash map data.
     */
    private static class Stripe<K, V> {
        // The lock object for this stripe's operations (modifications/reallocations)
        private final Object lock = new Object();

        // The bucket array belonging to this stripe. This is what gets replaced during reallocation.
        private volatile BucketArray<K, V> bucketArray;

        // Placeholder for the actual map structure root.
        BucketArray<K, V> getCurrentBucketArray() {
            return bucketArray;
        }

        // --- Synchronization Helpers (Simulating CAS/Atomic Swap) ---

        /**
         * Atomically replaces the bucket array and updates the size counter for this stripe.
         * Must be called while holding the lock if structure changes are involved, or carefully managed externally.
         * In a proper implementation, this uses CAS on the volatile reference.
         */
        void publishNewArray(BucketArray<K, V> newArray, int newSize) {
            this.bucketArray = newArray;
        }

        // --- Read Operations (Lock-Free) ---

        /**
         * Performs read operations against the current state of this stripe.
         * Must be used by containsKey/get implementations that bypass the lock.
         */
        public BucketArray<K, V> readBucketArray() {
            return bucketArray; // Volatile read ensures visibility of the latest array reference.
        }

        // --- Write/Structural Operations (Locked) ---

        /**
         * Performs a write operation that modifies the underlying bucket structure. Must be synchronized on this stripe's lock.
         * Returns the potential new size after insertion/deletion attempt.
         */
        int performWrite(Operation<K, V> operation) {
            // In a real scenario, this handles the transactional update (e.g., copy-on-write for bucket array parts).
            // Since we are simulating the complexity, we just return a conceptual success/new size.
            return 1; // Mock successful write causing a size increment
        }

        /**
         * Handles reallocation logic for this stripe. Must be synchronized on the lock object.
         */
        void handleReallocation(int targetSize) {
            // 1. Build a new, larger BucketArray structure.
            BucketArray<K, V> newArray = null; // Build in memory...

            // 2. Once built, atomically swap the reference using the lock protection mechanism.
            BucketArray<K, V> oldArray = this.bucketArray;
            // Swap logic here...

            this.publishNewArray(newArray, targetSize);
        }
    }

    // --- Constants and Fields for MysteriousHashMap ---

    private static final int NUM_STRIPES = 16; // Must match the array size
    private final Stripe<K, V>[] stripes = new Stripe[NUM_STRIPES];
    private volatile int mapSize = 0; // Total count across all stripes

    // Placeholder for initialization. In a real scenario, each stripe needs its initial bucket array.
    @SuppressWarnings("unchecked")
    {
        // Simulate initialization during construction (if a constructor were present)
        for (int i = 0; i < NUM_STRIPES; ++i) {
            stripes[i] = new Stripe<>();
        }
    }

    // --- Public API Implementation Stubs ---

    /**
     * Maps the key to a stripe index and accesses its structures.
     */
    private Stripe<K, V> mapToStripe(Object key) {
        // Simplified hash logic: mod NUM_STRIPES
        return stripes[0]; // All operations currently hit the first stripe for simulation purposes
    }

    /**
     * Implements boolean containsKey(K k). Must be lock-free (read operation).
     */
    public boolean containsKey(K k) {
        Stripe<K, V> stripe = mapToStripe(k); // Find correct stripe
        BucketArray<K, V> currentArray = stripe.readBucketArray(); // Volatile read of the root array
        if (currentArray == null) return false;

        // *** LOCK-FREE READ TRAVERSAL ***
        // Use currentArray to traverse buckets without locking.
        // Search logic here using immutable structures...

        return false; // Placeholder result
    }

    /**
     * Implements V get(K k). Must be lock-free (read operation).
     */
    public V get(K k) {
        Stripe<K, V> stripe = mapToStripe(k);
        BucketArray<K, V> currentArray = stripe.readBucketArray(); // Volatile read

        if (currentArray == null) return null;

        // *** LOCK-FREE READ TRAVERSAL ***
        // Search logic here...

        return null; // Placeholder result
    }

    /**
     * Implements V put(K k, V v). Requires synchronization because it modifies state.
     */
    public V put(K k, V v) {
        Stripe<K, V> stripe = mapToStripe(k);

        // --- WRITE TRANSACTION START (Must acquire stripe lock) ---
        synchronized (stripe.lock) { // Acquiring the specific stripe's monitor lock
            // 1. Perform structural modification (e.g., transactional update to the bucket array)
            Operation<K, V> op = new Operation<>(k, v); // Conceptual operation object
            int oldSize = stripe.performWrite(op);

            // 2. If successful, update the global map size (needs careful synchronization if multiple stripes are involved)
            mapSize++;

            // 3. Check and handle reallocation if fullness threshold is hit for this stripe
            if (oldSize > 100) { // Mock fullness check
                // Triggers reallocation sequence safely inside the lock guard
                stripe.handleReallocation(1024);
            }

            // 4. Return old value (if replacement occurred) - simplified here
            return null; // Placeholder for previous value
        } // --- WRITE TRANSACTION END (Lock released) ---
    }

    /**
     * Implements V remove(K k). Requires synchronization.
     */
    public V remove(K k) {
        Stripe<K, V> stripe = mapToStripe(k);

        synchronized (stripe.lock) {
            // Perform transactional removal, update size downwards
            mapSize--; // Decrement global map size protected by the stripe lock in a real system
            return null; // Placeholder for removed value
        }
    }

    /**
     * Implements int size(). Can involve counting over all stripes. While summing up sizes might be slow,
     * the *reading* of the individual stripe size counters must ideally be fast and non-blocking relative to collection operations.
     * However, getting an exact instantaneous size across many stripes often requires brief coordination or summation.
     */
    public int size() {
        // For linearizability of size(), we must coordinate views across all stripes.
        int currentTotalSize = 0;

        // Simulating the summation step: This requires acquiring locks on all stripes sequentially or using a CAS loop on mapSize.
        for (int i = 0; i < NUM_STRIPES; ++i) {
            // Acquiring the stripe lock to ensure a consistent read of its internal size counter.
            synchronized (stripes[i].lock) {
                currentTotalSize += stripes[i].getCurrentBucketArray().getSize();
            }
        }

        return currentTotalSize;
    }

    /**
     * Implements void forEach(BiConsumer<K,V> consumer). Must be lock-free relative to underlying structure stability.
     */
    public void forEach(java.util.function.BiConsumer<K, V> consumer) {
        // To iterate safely across all stripes without blocking writers (put/remove), we must read the current, stable snapshot of bucket arrays.

        // This implies iterating over all stripes and calling into their read-only view functions.
        for (int i = 0; i < NUM_STRIPES; ++i) {
            Stripe<K, V> stripe = stripes[i];
            BucketArray<K, V> currentArray;

            // Acquire volatile read reference to the array structure itself (should be safe against reallocation swaps)
            synchronized (stripe.lock) { // Acquire lock only long enough to read the volatile reference to the array structure
                currentArray = stripe.readBucketArray();
            }

            if (currentArray != null) {
                // Perform traversal using the snapshot obtained above. This is lock-free with respect to writers changing the array reference.
                // For each bucket in currentArray...
                // {
                //     for (Entry<K, V> entry : bucket) {
                //         consumer.accept(entry.key, entry.value);
                //     }
                // }
            }
        }
    }


    // --- Helper/Mock Definitions to allow compilation artifacts ---

    /** Mock Operation class */
    private static class Operation<K, V> {
        final K key;
        final V value;
        Operation(K k, V v) { this.key = k; this.value = v; }
    }

    // Since we cannot use java.util classes, we must define the necessary types needed for compilation completeness
    // assuming they match the behavior required by the contract.

    interface List<E> {} // Mocked immutable list interface
    interface BiConsumer<K, V> { void accept(K k, V v); } // Mocked BiConsumer interface

}
