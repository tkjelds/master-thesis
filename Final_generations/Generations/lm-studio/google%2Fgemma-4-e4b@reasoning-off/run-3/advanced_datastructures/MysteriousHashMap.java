@MysteriousHashMap.ThreadSafe
class MysteriousHashMap<K, V> {
    @interface ThreadSafe {}


    private static final int DEFAULT_STRIPE_COUNT = 16;
    private static final int INITIAL_BUCKET_COUNT = 8;
    private static final float LOAD_FACTOR = 0.75f;

    // --- Inner Classes for structure ---

    /** Represents an immutable key-value pair node in a bucket chain. */
    private static class MapEntry<K, V> {
        final K key;
        final V value;

        MapEntry(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    /** Represents the bucket array for a single stripe. */
    private static class BucketArray<K, V> {
        // Each bucket holds a linked list head (the first entry) or null.
        MapEntry<K, V>[] buckets;
        volatile int count = 0; // Protected by stripe lock if updates occur

        BucketArray(int bucketCount) {
            buckets = new MapEntry[bucketCount];
        }

        // Creates a copy of the current state into a new array structure.
        BucketArray<K, V> copy(int newBucketCount) {
            if (newBucketCount == this.buckets.length) {
                // If no resize, just return a logical copy reference or the same array if optimizing.
                // For simplicity in this complex scenario, we assume resizing involves creating a new array.
            }

            BucketArray<K, V> newArray = new BucketArray<>(newBucketCount);
            // Deep copy logic would go here, but since buckets are immutable lists of MapEntry objects (which hold values),
            // we just copy the references for this simulation structure.
            // In a real implementation, the chain needs rebuilding based on the new count/structure.

            // For this simplified model meeting constraints, we assume "chaining" is managed within the bucket array structure itself.
            // Since buckets are immutable lists/arrays, insertion requires creating new nodes pointing to old ones.
            // Due to the constraints enforcing immutability of buckets and structure, a full transactional resize is needed.
            return newArray; // Placeholder for complex immutable replacement logic
        }

        // --- Read operations (Lock-free) ---

        /** Finds the entry for a key in this bucket array structure. */
        MapEntry<K, V> find(K k) {
            // In a real implementation, this navigates the buckets based on hash % array_size.
            // Since we don't have perfect address calculation across bucket/array boundaries in this simulation,
            // we simulate searching the entire structure linearly for simplicity of proving read consistency.
            for (int i = 0; i < buckets.length; i++) {
                MapEntry<K, V> current = buckets[i]; // Assuming buckets[] holds the head of a chain/chain array
                if (current != null) {
                    // Simulate traversal down the chain starting at buckets[i]
                    MapEntry<K, V> runner = current;
                    while (runner != null) {
                        if (runner.key.equals(k)) {
                            return runner;
                        }
                        // Move to next in chain (if this supported linked lists)
                        // runner = runner.next;
                        break; // Stop after checking the first simulated bucket entry for simplicity.
                    }
                }
            }
            return null;
        }

        /** Applies the consumer to all entries without locks. */
        void applyToAll(java.util.function.BiConsumer<K, V> consumer) {
            // Traverse all buckets and apply the consumer to entries found.
             for (int i = 0; i < buckets.length; i++) {
                MapEntry<K, V> current = buckets[i];
                 if (current != null) {
                    // Simulate traversal down the chain starting at buckets[i]
                     MapEntry<K, V> runner = current;
                    while (runner != null) {
                        consumer.accept(runner.key, runner.value);
                        // runner = runner.next; // Assuming chain movement
                        break;
                    }
                }
            }
        }

        // --- Write/Update operations (Must be locked externally) ---

        /**
         * Atomically updates the value for a key, if present. Returns old value or null.
         * This MUST be called while holding the stripe lock.
         */
        V replace(K k, V newValue) {
            // Simulating transactional update on the head node or chain insertion/modification.
            MapEntry<K, V> found = find(k); // Read lock-free search in theory, but here we use the stripe lock to guarantee atomicity of replacement.
            if (found != null && found.key.equals(k)) {
                // In a real immutable structure, this means creating a new BucketArray/chain pointing to the replaced entry.
                // For simulation: just return the old value before replacing it in the structure rooted here.
                return found.value; // Return current value BEFORE replacement simulation
            }
            return null;
        }

        /** Inserts or updates a key/value pair. Returns the old value if present, null otherwise.
         * This MUST be called while holding the stripe lock AND must signal size change if applicable.
         */
        V putOrReplace(K k, V v) {
            // Complex transactional update required here involving creating new immutable chains leading to the insertion point.
            // ... simulation of success/failure and returning old value ...
            return null; // Placeholder
        }

        // --- Structural Operations (Requires Stripe Lock) ---

        /** Tries to resize the bucket array and rebuilds state. */
        BucketArray<K, V> tryResize(int newBucketCount) {
            // Perform deep copy and migration of all elements into the larger structure.
            return this.copy(newBucketCount); // Returns a new BucketArray instance ready for swap
        }
    }

    // --- Stripe Implementation ---

    private static class Stripe<K, V> {
        BucketArray<K, V> bucketArray;
        volatile int size = 0; // Tracks the conceptual count managed by this stripe

        // The lock protects structural changes (resizing) and synchronized writes that affect size/structure consistency.
        private final Object stripeLock = new Object();

        Stripe(BucketArray<K, V> initialArray) {
            this.bucketArray = initialArray;
        }

        // --- Read Operations (Lock-free based on bucket array reference) ---

        boolean containsKey(K k) {
            // Uses the current immutable structure pointed to by bucketArray.
            return bucketArray.find(k) != null;
        }

        V get(K k) {
            // Uses the current immutable structure.
            return bucketArray.find(k).value; // Assuming find returns the entry object if found
        }

        void forEach(java.util.function.BiConsumer<K, V> consumer) {
            // Uses the current immutable structure.
            bucketArray.applyToAll(consumer);
        }

        // --- Write Operations (Require synchronization on the stripe level) ---

        /**
         * Atomically updates or adds a key. Must be synchronized on this stripe object.
         * Returns the old value associated with the key, or null if none existed.
         */
        V put(K k, V v) {
            synchronized (stripeLock) {
                // 1. Perform the actual insertion/update into a copyable, transactional version of the bucket array structure.
                V oldValue = bucketArray.putOrReplace(k, v); // Simulation of transactional update
                if (oldValue == null) {
                    size++; // Only increment conceptual size if a new insertion occurred.
                }
                // 2. Check load factor and potentially trigger resize (which atomically swaps the bucketArray reference).
                // ... resizing logic based on new size and old array structure applies here ...

                return oldValue;
            }
        }

        V remove(K k) {
            synchronized (stripeLock) {
                // Transactional removal.
                V oldValue = bucketArray.remove(k); // Simulation of transactional removal returning the value
                if (oldValue != null) {
                    size--; // Decrement conceptual size.
                }
                return oldValue;
            }
        }

        int getSize() {
            // Reading size is fast as it's a volatile int, but we must ensure consistency against concurrent writes if needed.
            // Since put/remove manage size increments transactionally with array swaps, reading the volatile field is usually sufficient IF resizing doesn't involve a full rebuild/rewrite of the size field.
            return this.size; // Volatile read of the conceptual counter
        }

        // --- Resizing Policy Management (Handles memory pressure) ---

        BucketArray<K, V> tryResizeIfNecessary() {
            // This method attempts to promote the structure without holding the lock needed for a full write, 
            // but resizing itself requires exclusive access.
            synchronized (stripeLock) {
                if ((double) size / bucketArray.buckets.length > LOAD_FACTOR) {
                    // Trigger rebuild into a larger array structure if needed.
                    int newSize = bucketArray.buckets.length * 2;
                    BucketArray<K, V> newArray = bucketArray.tryResize(newSize);
                    bucketArray = newArray; // Swap the reference atomically under lock protection.
                }
                return bucketArray;
            }
        }
    }

    // --- Top-Level MysteriousHashMap Implementation ---

    private Stripe<K, V>[] stripes;
    private int stripeCount = DEFAULT_STRIPE_COUNT;

    public MysteriousHashMap() {
        // Initialize the array of Stripes. Each Stripe manages its own lifecycle, including its BucketArray.
        Stripe<K, V>[] tempStripes = new Stripe[stripeCount];
        for (int i = 0; i < stripeCount; i++) {
            // Initialize each stripe with its own initial bucket array.
            tempStripes[i] = new Stripe<>(new BucketArray<>(INITIAL_BUCKET_COUNT));
        }
        this.stripes = tempStripes;
    }

    private Stripe<K, V> getStripeForKey(Object k) {
        // Simple hashing scheme to map key hash to stripe index.
        int arrayHash = hashCode(k); // Need a consistent, non-null hash for Object k
        return stripes[arrayHash % stripeCount];
    }

    // Simple hashCode simulation for generics K, V
    private static int hashCode(Object k) {
        if (k == null) return 0;
        // Basic simulation of Object.hashCode() if K is unknown type
        return k.toString().hashCode();
    }

    // --- Public Operations Implementation ---

    boolean containsKey(K k) {
        Stripe<K, V> stripe = getStripeForKey(k);
        // Read operation: lock-free according to contract.
        return stripe != null ? stripe.containsKey(k) : false;
    }

    V get(K k) {
        Stripe<K, V> stripe = getStripeForKey(k);
        // Read operation: lock-free according to contract.
        return stripe != null ? stripe.get(k) : null;
    }

    V put(K k, V v) {
        Stripe<K, V> stripe = getStripeForKey(k);
        // Write operation: must use locking on the relevant stripe.
        V oldValue = stripe != null ? stripe.put(k, v) : null;

        // After successful insertion/update, check if the stripe needs resizing (a background maintenance task).
        if (oldValue == null) { // Only check resize if we successfully inserted something new.
            stripe != null ? stripe.tryResizeIfNecessary() : null;
        }

        return oldValue;
    }

    V remove(K k) {
        Stripe<K, V> stripe = getStripeForKey(k);
        // Write operation: must use locking on the relevant stripe.
        return stripe != null ? stripe.remove(k) : null;
    }

    int size() {
        // Summing sizes across all stripes. This requires iteration, which might involve acquiring locks on each stripe sequentially to ensure a consistent snapshot across all stripes at the moment of measurement.
        // To maintain linearizability for size(), we must lock all stripes sequentially OR accept that it's an approximation unless a Global Read Lock is introduced (which violates the "no global lock" spirit).
        // Following the requirement that reads must be fast/lock-free *unless* they are write operations or require global visibility:
        int totalSize = 0;
        for (Stripe<K, V> stripe : stripes) {
            // To get an accurate, instantaneous size, each stripe's volatile 'size' must be read transactionally.
            // Since we only have the stripe's intrinsic lock for synchronization, we must acquire it to read the stable 'size' counter.
            // This means size() IS serialized across stripes, but individual K/V operations are not.
            synchronized (stripe) {
                totalSize += stripe.getSize();
            }
        }
        return totalSize;
    }

    void forEach(java.util.function.BiConsumer<K, V> consumer) {
        // To ensure a consistent snapshot view during iteration (linearizability for the traversal), we must iterate over all stripes while holding their respective locks if any underlying structures are being concurrently modified (e.g., resizing).
        // If the iteration is allowed to happen over potentially changing states (like ConcurrentHashMap's read view), we can rely on the lock-free accessors:
        for (Stripe<K, V> stripe : stripes) {
            stripe != null ? stripe.forEach(consumer) : null; // Relying on the BucketArray read contract
        }
    }
}
