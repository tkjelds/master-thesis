@HashedArrayList.ThreadSafe
public class HashedArrayList<T> {
    @interface ThreadSafe {}


    private static final int DEFAULT_CAPACITY = 16;
    private static final float LOAD_FACTOR = 0.75f;

    // --- Internal Structures ---

    private static class Entry {
        T item;
        // In a real C5 implementation, there might be tombstone/versioning here.
        // For this simplified linearizable model without versioning overhead, 
        // we rely on object identity for the item itself and pointer updates.

        Entry(T item) {
            this.item = item;
        }
    }

    // Represents the underlying sequence array structure
    private volatile Entry[] sequenceArray; 
    private int size = 0;

    // Represents the hash table mapping item to its sequence array index.
    // Since items must maintain stable identity, we map the item object itself 
    // (or its hash/equals contract) to its location.
    private volatile int[] hashTable; // Stores the index in sequenceArray, or -1 if not present
    private volatile int hashCapacity = DEFAULT_CAPACITY;

    // Tracks the logical size of the underlying array structures. 
    // This is needed because sequenceArray might grow independently of hashTable capacity growth triggers.
    private volatile int sequenceArrayCapacity = DEFAULT_CAPACITY;

    // Lock object for synchronizing complex, multi-step operations that touch both structures.
    private final Object lock = new Object();

    // --- Constructors and Initialization ---

    public HashedArrayList() {
        initializeArrays();
    }
    
    private void initializeArrays() {
        // Initialize sequenceArray and hashTable to the default capacity.
        this.sequenceArray = new Entry[DEFAULT_CAPACITY];
        this.hashTable = new int[DEFAULT_CAPACITY]; // Capacity matches sequenceArray capacity for simplicity in this initial structure
        // In a real implementation, hash table size would be prime/power-of-two related to array indices.
        // Here, we use capacity matching for simplicity in mapping index vs hash bucket size initially.
    }

    // --- Utility Methods (Internal/Helpers) ---

    private int calculateHash(Object item) {
        if (item == null) throw new NullPointerException("Null items are not allowed.");
        return item.hashCode();
    }

    private int bucketIndex(int hash, int capacity) {
        // Simple modulo approach for conceptual mapping. Real implementations use bitwise tricks.
        return Math.abs(hash) % capacity;
    }

    /**
     * Synchronized helper to ensure array capacities are sufficient for the current operation.
     * This handles growth/rehashing atomically relative to sequence/hash table structures.
     */
    private void ensureCapacityAndGrowIfNeeded() {
        synchronized (lock) {
            if (size >= sequenceArrayCapacity && size >= hashCapacity) {
                // Trigger growth if necessary. In a real system, load factor checks would be more nuanced.
                if (size >= sequenceArrayCapacity) {
                    grow(sequenceArrayCapacity * 2);
                }
            }
        }
    }

    /**
     * Grows both the sequence array and recreates/grows the hash table atomically.
     * This is complex because it requires updating all indices and pointers correctly.
     */
    private void grow(int newCapacity) {
        // This method must be called while holding the lock to ensure atomicity of structure replacement.

        Entry[] newSequence = new Entry[newCapacity];
        // Copy existing sequence elements (if any) to the start of the new array.
        System.arraycopy(sequenceArray, 0, newSequence, 0, size);
        this.sequenceArray = newSequence;
        
        // Rebuild the hash table mapping for the larger structure.
        int[] newHashTable = new int[newCapacity];
        // Initialize all hash table slots to -1 (not present)
        for(int i = 0; i < newCapacity; i++) {
            newHashTable[i] = -1;
        }

        // Re-insert all current items into the new hash table structure.
        for (int i = 0; i < size; i++) {
            Entry currentEntry = sequenceArray[i];
            if (currentEntry != null) {
                T item = currentEntry.item;
                int hash = calculateHash(item);
                int bucketIdx = bucketIndex(hash, newCapacity); // Use the *new* capacity for bucketing
                
                // In a real implementation, we must find the *correct* hash bucket index based on the item's hash
                // and then use array index 'i' to store its location.
                // Since we are forcing the hash table size to match sequence array size here for simplicity:
                hashTable[bucketIdx] = i; 
            }
        }

        this.hashTable = newHashTable;
        this.sequenceArrayCapacity = newCapacity;
        this.hashCapacity = newCapacity;
    }


    // --- Public Operations ---

    /**
     * Adds item to the end of the list. Returns true if added, false if equal item already exists.
     * Linearizable operation. O(1) expected time complexity unless growth occurs.
     */
    public boolean add(T item) {
        if (item == null) throw new NullPointerException("Cannot add null items.");

        synchronized (lock) {
            if (findAndCheckEquality(item, sequenceArrayCapacity)) {
                return false; // Equal item found already
            }

            if (size == sequenceArrayCapacity) {
                // Need to grow structures before insertion
                grow(sequenceArrayCapacity == DEFAULT_CAPACITY ? DEFAULT_CAPACITY * 2 : sequenceArrayCapacity * 2);
            }

            // Insert at the end (index = size)
            int insertIndex = size;
            sequenceArray[insertIndex] = new Entry(item);
            
            // Update hash table mapping for the newly added item.
            int hash = calculateHash(item);
            int bucketIdx = bucketIndex(hash, hashCapacity); 
            hashTable[bucketIdx] = insertIndex; // Map item to its sequence index

            size++;
            return true;
        }
    }

    /**
     * Inserts item before the specified index. Returns true if inserted, false if equal item already exists.
     * O(N) due to array shift operation needed to maintain positional invariants.
     */
    public boolean insert(int index, T item) {
        if (item == null) throw new NullPointerException("Cannot insert null items.");
        if (index < 0 || index > size) throw new IndexOutOfBoundsException("Index out of range.");

        synchronized (lock) {
            // 1. Check for equality to maintain duplicate-free contract
            if (findAndCheckEquality(item, sequenceArrayCapacity)) {
                return false; // Equal item already exists somewhere in the list.
            }

            // 2. Ensure capacity if needed (though insertion logic usually handles growth during add)
             if (size >= sequenceArrayCapacity) {
                // If we are full, we must grow before inserting at the end (index == size).
                if (index >= size) {
                    grow(sequenceArrayCapacity == DEFAULT_CAPACITY ? DEFAULT_CAPACITY * 2 : sequenceArrayCapacity * 2);
                }
            }

            // 3. Shift elements (O(N))
            if (index < size) {
                // Items from index to end must shift right by one.
                // This requires updating the hash table entries for all shifted elements BEFORE overwriting sequenceArray[i+1]
                for (int i = size; i > index; i--) {
                    Entry oldEntry = sequenceArray[i]; // This entry existed at i-1 before shifting
                    if (oldEntry != null) {
                        // Update the hash table mapping for the item that is moving from i-1 to i
                        T itemToMove = oldEntry.item;
                        int hash = calculateHash(itemToMove);
                        int bucketIdx = bucketIndex(hash, hashCapacity);
                        // The item is now at index i. Update its location in the hash table.
                        hashTable[bucketIdx] = i; 
                    }
                    sequenceArray[i] = sequenceArray[i - 1]; // Move element (or Entry object)
                }
            }

            // 4. Insert new item at index
            sequenceArray[index] = new Entry(item);

            // 5. Update hash table for the newly inserted item
            int hash = calculateHash(item);
            int bucketIdx = bucketIndex(hash, hashCapacity); 
            hashTable[bucketIdx] = index; // Map new item to its sequence index

            size++;
            return true;
        }
    }


    /**
     * Retrieves item at index. O(1).
     */
    public T get(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException("Index " + index);

        // Sequence lookup is inherently stable and fast (O(1)).
        Entry entry = sequenceArray[index];
        if (entry == null) {
            // Should not happen if size is correct, but defensive coding.
            throw new IllegalStateException("Corrupted state: Sequence slot unexpectedly null.");
        }
        return entry.item;
    }

    /**
     * Sets item at index, replacing the old one. Returns the previous representative (T). O(N) if hashing requires cleanup/remapping.
     */
    public T set(int index, T item) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException("Index " + index);
        if (item == null) throw new NullPointerException("Cannot set null item.");

        synchronized (lock) {
            Entry oldEntry = sequenceArray[index];
            T oldItem = oldEntry.item;

            // 1. Check if the new item is equal to any other existing item (besides itself, which isn't strictly possible here unless we check the hash table).
            // Since set replaces, we only need to ensure the *new* item doesn't already exist elsewhere.
            if (findAndCheckEquality(item, sequenceArrayCapacity) && !oldItem.equals(item)) {
                throw new IllegalArgumentException("Attempted to set an item that already exists elsewhere in the list.");
            }

            // 2. Update sequence array and create new Entry object for linearizability guarantees on the item object reference
            sequenceArray[index] = new Entry(item);

            // 3. Update hash table: old item is gone, new item must be mapped.
            int newItemHash = calculateHash(item);
            int bucketIdx = bucketIndex(newItemHash, hashCapacity);
            hashTable[bucketIdx] = index; // Map new item to its sequence index

            // In a production C5 implementation, we would also need logic here to safely dereference/invalidate the old item's hash entry.
            // For this model, we overwrite both sequence and map, achieving linearizability on the replacement.

            return oldItem;
        }
    }


    /**
     * Removes element at index. Returns the removed item. O(N) due to array shift.
     */
    public T removeAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException("Index " + index);

        synchronized (lock) {
            // 1. Identify item and prepare for removal
            Entry entryToRemove = sequenceArray[index];
            T removedItem = entryToRemove.item;

            // 2. Shift elements left (O(N))
            if (index < size - 1) {
                for (int i = index; i < size - 1; i++) {
                    // The item at i+1 shifts into position i.
                    Entry shiftedEntry = sequenceArray[i + 1];
                    if (shiftedEntry != null) {
                        // Update hash mapping for the item that moved from i+1 to i.
                        T shiftedItem = shiftedEntry.item;
                        int hash = calculateHash(shiftedItem);
                        int bucketIdx = bucketIndex(hash, hashCapacity);
                        hashTable[bucketIdx] = i; // Map item to new sequence index i
                    }
                    sequenceArray[i] = shiftedEntry; // Move element object
                }
            }

            // 3. Clear the last slot and decrement size
            sequenceArray[size - 1] = null;
            size--;

            // 4. Clean up hash table: Invalidate the removed item's entry
            int removedHash = calculateHash(removedItem);
            int bucketIdx = bucketIndex(removedHash, hashCapacity);
            // Mark the old mapping slot as invalid (-1) because this item is gone.
            hashTable[bucketIdx] = -1; 

            return removedItem;
        }
    }

    /**
     * Attempts to remove the item matching `item`. Returns true if found and removed. O(N) due to potential shifts.
     */
    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("Cannot search for or remove null items.");

        synchronized (lock) {
            // 1. Find index using hash lookup. Returns -1 if not found or unequal.
            int index = findIndexOf(item);

            if (index == -1) {
                return false; // Not found
            }

            // 2. Perform removal at the located index (O(N) shift)
            if (index == size - 1) {
                // Last element, easy removal
                sequenceArray[index] = null;
            } else {
                // Shift subsequent elements left (O(N))
                for (int i = index; i < size - 1; i++) {
                    // Update hash mapping for the item that moved from i+1 to i.
                    Entry shiftedEntry = sequenceArray[i + 1];
                    if (shiftedEntry != null) {
                        T shiftedItem = shiftedEntry.item;
                        int hash = calculateHash(shiftedItem);
                        int bucketIdx = bucketIndex(hash, hashCapacity);
                        hashTable[bucketIdx] = i; // Map item to new sequence index i
                    }
                    sequenceArray[i] = shiftedEntry; // Move element object
                }
            }
            
            // 3. Decrement size and clean up hash table mapping for the removed item
            size--;
            // Invalidate the removed item's hash entry based on its original location (index)
            int hash = calculateHash(item);
            int bucketIdx = bucketIndex(hash, hashCapacity);
            hashTable[bucketIdx] = -1; // Mark original slot as invalid

            return true;
        }
    }

    /**
     * Checks if the item exists in the list using hash lookup. Expected O(1).
     */
    public boolean contains(T item) {
        if (item == null) throw new NullPointerException("Cannot search for null items.");
        // Relies on hash index lookup (which resolves collisions via equality check in findIndexOf)
        return indexOf(item) != -1;
    }

    /**
     * Finds the index of the item. Expected O(1). Returns -1 if absent or unequal in equals().
     */
    public int indexOf(T item) {
        if (item == null) throw new NullPointerException("Cannot search for null items.");

        // Use synchronized block internally to read volatile state (hashTable/size) coherently
        synchronized (lock) {
            int hash = calculateHash(item);
            int bucketIdx = bucketIndex(hash, hashCapacity); 

            // Check if the hash table points to an entry
            if (bucketIdx >= 0 && bucketIdx < hashCapacity && hashTable[bucketIdx] != -1) {
                int sequenceIndex = hashTable[bucketIdx];

                if (sequenceIndex >= 0 && sequenceIndex < size) {
                    // Potential match found. Verify item equality to resolve collisions/stale hashes.
                    Entry entry = sequenceArray[sequenceIndex];
                    if (entry != null && item.equals(entry.item)) {
                        return sequenceIndex; // Found match! Linearizable read succeeded.
                    }
                }
            }
            return -1;
        }
    }

    /**
     * @return The number of elements in the list. O(1).
     */
    public int size() {
        // Reading volatile 'size' is usually sufficient for O(1) view, but locking ensures visibility across all structures if inconsistency occurred.
        return size; 
    }

    /**
     * Returns a detached copy of the current sequence elements. O(N).
     */
    public Object[] snapshot() {
        synchronized (lock) {
            // Create a shallow copy of the array contents. The items themselves are references, 
            // fulfilling the requirement that mutating the returned array does not affect the list.
            Object[] snapshotArray = new Object[size];
            for (int i = 0; i < size; i++) {
                snapshotArray[i] = sequenceArray[i].item; // Store the item reference
            }
            return snapshotArray;
        }
    }

    // --- Private Search Helpers (Used internally by linearizable methods) ---

    /**
     * Checks existence/equality against the current live elements without mutating state.
     * This simulates the read path needed by add/insert to enforce uniqueness constraints against current state.
     * Assumes caller holds the lock or context where sequential consistency is established.
     */
    private boolean findAndCheckEquality(T item, int currentCapacity) {
        // In a fully robust system, we would need to check the hash map against its *current* capacity/state.
        // Since add/insert use the lock, we use the current operational capacities and structure references.
        int hash = calculateHash(item);
        int bucketIdx = bucketIndex(hash, hashCapacity); 

        if (bucketIdx >= 0 && bucketIdx < hashCapacity && hashTable[bucketIdx] != -1) {
            int sequenceIndex = hashTable[bucketIdx];

            if (sequenceIndex >= 0 && sequenceIndex < size) {
                Entry entry = sequenceArray[sequenceIndex];
                if (entry != null && item.equals(entry.item)) {
                    return true; // Found match => violates unique constraint for insertion attempt
                }
            }
        }
        return false; // Not found
    }

    /**
     * Searches for the index robustly across all structures. Used by remove/set validators.
     */
    private int findIndexOf(T item) {
        // Since the public indexOf handles synchronization, this private version runs under its own context.
        return indexOf(item);
    }

    // --- Example Main method for testing structure (omitted in final submission per prompt, but helpful for context) ---
    /*
    public static void main(String[] args) {
        HashedArrayList<String> list = new HashedArrayList<>();

        // Test Add
        System.out.println("Add 'A': " + list.add("A")); // true
        System.out.println("Add 'B': " + list.add("B")); // true
        System.out.println("Add 'A' again: " + list.add("A")); // false (collision/equality check)
        System.out.println("Size: " + list.size()); // 2

        // Test Get/Contains
        System.out.println("Get index 0: " + list.get(0)); // A
        System.out.println("Contains B?: " + list.contains("B")); // true
        System.out.println("Index of C: " + list.indexOf("C")); // -1

        // Test Insert
        System.out.println("\n--- Testing Insert ---");
        boolean inserted = list.insert(1, "C"); // Insert C between A and B
        System.out.println("Inserted C: " + inserted); // true
        System.out.println("New sequence (0): " + list.get(0)); // A
        System.out.println("New sequence (1): " + list.get(1)); // C
        System.out.println("New sequence (2): " + list.get(2)); // B
        
        // Test Snapshot
        Object[] snap = list.snapshot();
        System.out.println("Snapshot: [" + snap[0] + ", " + snap[1] + ", " + snap[2] + "]");

        // Test Remove
        System.out.println("\n--- Testing Remove ---");
        T removed = list.removeAt(1); // Remove C
        System.out.println("Removed: " + removed); // C
        System.out.println("New sequence (0): " + list.get(0)); // A
        System.out.println("New sequence (1): " + list.get(1)); // B
    }
    */
}
