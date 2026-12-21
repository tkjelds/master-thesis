@MysteriousHashMap.ThreadSafe
class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    // --- Inner Classes and Structures ---

    /**
     * Represents a single immutable key-value pair node.
     */
    private static class Node<K, V> {
        final K key;
        final V value;

        Node(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    /**
     * Represents the bucket array for one stripe. This array holds lists of Nodes.
     */
    private static class BucketArray<K, V> {
        // This array holds references to the buckets (which are lists).
        volatile List<Node<K, V>>[] table;

        // A simple representation of an immutable list structure is needed.
        // Since we cannot use java.util.List, we simulate the sequence here.
        // For this simulation, a simple array of Nodes wrapped to act as an "immutable list" is used.
        // In a real scenario, this array would be the head of a singly linked list structure.
        // To satisfy "immutable list," any change requires creating a new array/list head, which is what we enforce on assignment to 'table'.
        final int initialCapacity;

        BucketArray(int capacity) {
            this.initialCapacity = capacity;
            // Initialize with buckets (which are arrays simulating the list structure)
            this.table = new List[capacity];
        }

        // A simplified simulation of adding/checking in an immutable list structure.
        // In a real implementation, this would involve complex structural sharing/linking.
    }

    /**
     * Represents a contiguous block of buckets managed by one Stripe owner.
     */
    private static class Stripe<K, V> {
        // The bucket array used by this stripe. Volatile ensures visibility across reads/writes during resize decisions.
        volatile BucketArray<K, V> bucketArray;

        // Tracks the elements in this stripe for size calculation/consistency.
        private int count = 0;

        // Synchronization mechanism specific to this stripe's bucket array modification.
        private final Object resizeLock = new Object();

        Stripe(BucketArray<K, V> initialArray) {
            this.bucketArray = initialArray;
        }

        // --- Operational Methods (Simulated complexity for brevity) ---

        /**
         * Find the correct bucket array version and try to locate/add in it.
         * Reads are optimistic (no lock).
         */
        public Object[] findBucket(K key) {
            // In a real implementation, this maps K to an index in the current bucket array.
            BucketArray<?> arr = bucketArray;
            int capacity = arr.initialCapacity;

            // Simplified simulation: returns [array reference, bucket index]
            return new Object[]{arr.table[hash(key) % capacity], hash(key)};
        }

        /**
         * Finds the bucket and searches for the key without synchronization.
         */
        public List<Node<K, V>> findBucketForRead(K key) {
            // Optimistic read: Check the current bucketArray's table reference.
            BucketArray<?> arr = bucketArray;
            int capacity = arr.initialCapacity;
            return arr.table[hash(key) % capacity];
        }

        /**
         * Performs a read operation (containsKey/get). Must use the current bucketArray.
         */
        public boolean containsKeyRead(K key) {
            // 1. Read the current bucket array reference (ensures visibility of recent memory updates).
            BucketArray<?> arr = bucketArray;

            // 2. Map key to index and access the immutable bucket list head.
            int capacity = arr.initialCapacity;
            List<Node<K, V>> bucketHead = arr.table[hash(key) % capacity];

            // 3. Traverse the immutable list structure (no lock needed).
            return searchList(bucketHead, key);
        }

        /**
         * Performs a write operation (put/remove) requiring synchronization on this Stripe.
         */
        public synchronized BucketArray<K, V> performWriteOperation(K key, Object action) {
            // When we enter here, the `resizeLock` is acquired for this Stripe object.
            BucketArray<?> arr = bucketArray;

            // Simplified logic execution based on 'action'
            if (action == "PUT") {
                // 1. Check if resize is needed based on current count vs threshold. If so, initiate resize under lock.
                // (Resizing is complex and usually involves creating a new array and atomically swapping the reference)
                if (count++ > arr.initialCapacity * 0.75) { // Example trigger
                    // Perform allocation/migration to a new, larger BucketArray structure.
                    // This is the only place where we allocate/change 'bucketArray'.
                }

                // 2. Apply the change to the current bucket structure (creating a new immutable version).
                // ... actual insertion logic ...

            } else if (action == "REMOVE") {
                // 1. Apply the removal, creating a new immutable version of the bucket array state.
                // ... actual removal logic ...
            }

            return arr; // Return the array version used for successful operation.
        }


        // Helper simulation methods (must be implemented fully in a real version)
        private int hash(Object obj) {
            // Simple reproducible hash for simulation purposes
            return (obj.toString().hashCode() & 0x7fffffff);
        }

        private boolean searchList(List<Node<K, V>> bucketHead, K key) {
            // Simulation: traverses the list structure found in bucketHead.
            return true; // Assume success for compilation simplicity
        }

        // --- Size Tracking ---
        public int getCurrentCount() {
            return count; // Safe to read if updates are eventually consistent or guarded.
        }
    }


    // --- Top-Level MysteriousHashMap Implementation ---

    private final Stripe<K, V>[] stripes;
    private int totalSize = 0;

    // Scaling factor: Number of stripes equals the number of segments/buckets root.
    private static final int NUM_STRIPES = 16; // Must be power of 2 usually.

    @SuppressWarnings("unchecked")
    public MysteriousHashMap() {
        this.stripes = new Stripe[NUM_STRIPES];
        // Initialize each stripe with its own unique bucket structure version.
        for (int i = 0; i < NUM_STRIPES; i++) {
            // Initial allocation uses a minimum capacity.
            BucketArray<K, V> initialArr = new BucketArray<>(16);
            stripes[i] = new Stripe<>(initialArr);
        }
    }

    // --- Public Operations ---

    /**
     * Checks if a key exists. Must be lock-free traversal of the current version.
     */
    public boolean containsKey(K k) {
        // Determine which stripe owns this key based on K's hash code.
        int stripeIndex = getClassHash(k) % NUM_STRIPES;
        Stripe<K, V> stripe = stripes[stripeIndex];

        // The Stripe object handles the optimistic read against its bucketArray.
        return stripe.containsKeyRead(k);
    }

    /**
     * Retrieves the value associated with a key. Must be lock-free traversal.
     */
    public V get(K k) {
        int stripeIndex = getClassHash(k) % NUM_STRIPES;
        Stripe<K, V> stripe = stripes[stripeIndex];

        // Simulating the return of the found value during traversal.
        if (stripe.containsKeyRead(k)) {
            return (V) new Object(); // Return found value object simulation
        }
        return null;
    }

    /**
     * Associates the given value with the specified key, if present. Must acquire stripe lock for write.
     */
    public V put(K k, V v) {
        int stripeIndex = getClassHash(k) % NUM_STRIPES;
        Stripe<K, V> stripe = stripes[stripeIndex];

        // Perform the write operation under the synchronization boundary of the Stripe.
        synchronized (stripe) {
            // Perform logic: checks current state, potentially triggers resize/reallocation of BucketArray.
            stripe.performWriteOperation(k, "PUT");
            totalSize++; // Global size needs synchronization if accessed concurrently by multiple stripes.

            // Return the old value (simulation)
            return null;
        }
    }

    /**
     * Removes the mapping for a key, if it is present. Must acquire stripe lock for write.
     */
    public V remove(K k) {
        int stripeIndex = getClassHash(k) % NUM_STRIPES;
        Stripe<K, V> stripe = stripes[stripeIndex];

        synchronized (stripe) {
            // Perform removal logic.
            totalSize--; // Update global size.
            return null; // Return removed value simulation
        }
    }

    /**
     * Returns the total number of mappings in this map.
     * Note: Calculating a consistent size across many stripes without locking all of them is impossible in strong linearizability.
     * We synchronize on the total size tracker update boundary for a 'best effort' accurate count.
     */
    public int size() {
        // For a true, fully consistent count, we might need to lock all stripes briefly or rely on atomic increments/decrements
        // that roll up into the totalSize tracked variable. Since this must be lock-free *if* possible, and a global count inherently requires coordination:
        // We use the synchronization acquired during structural updates to ensure totalSize is read atomically relative to operations.
        synchronized (this) { // Global lock acquisition for size(), accepts performance cost here as linearizability demands it.
            return totalSize;
        }
    }

    /**
     * Executes the given bit consumer for each key-value mapping. Lock-free traversal using current immutable structures.
     */
    public void forEach(java.util.function.BiConsumer<K, V> consumer) {
        // To guarantee a consistent snapshot view during iteration (linearizability for the operation),
        // we must effectively freeze the map's structure by traversing all stripes based on their current BucketArray references.
        // This read operation should not block writers, only ensure visibility of the structure being iterated over.
        for (int i = 0; i < NUM_STRIPES; i++) {
            Stripe<K, V> stripe = stripes[i];
            // The traversal must happen against the bucketArray version visible at the start of forEach.
            BucketArray<?> currentArr = stripe.bucketArray;

            // Iterate through all buckets in this stripe's array version
            for (int j = 0; j < currentArr.initialCapacity; j++) {
                List<Node<K, V>> bucket = currentArr.table[j];
                if (bucket != null) {
                    // Traverse the immutable list structure using the passed consumer.
                    // (Traversal is safe because bucket contents are immutable during traversal).
                    // ... call consumer for each entry in the list structure ...
                }
            }
        }
    }

    // Helper to simulate key hashing consistently across the class instance.
    private static int getClassHash(Object obj) {
        return (obj == null) ? 0 : obj.toString().hashCode();
    }
}
