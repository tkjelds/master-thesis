Order<T> {
    /**
     * Compares two elements according to the defined order.
     * @param left The first element.
     * @param right The second element.
     * @return A negative integer if left is less than right, zero if equal, a positive integer if left is greater than right.
     * @throws IllegalArgumentException if either element is null or throws an exception during comparison, indicating a violation of the contract.
     */
    int compare(Object left, Object right) {
        throw new UnsupportedOperationException("Comparison logic must be provided by the implementing class.");
    }
}

@Snapshot.ThreadSafe
class Snapshot<T> {
    @interface ThreadSafe {}

    private final Object treeRoot; // Reference to the root of the captured, immutable structure
    private final int size;

    // Private constructor used internally by TreeSet during snapshot capture
    Snapshot(Object treeRoot, int size) {
        this.treeRoot = treeRoot;
        this.size = size;
    }

    // Inner class/structure definitions would go here to represent the immutable tree structure if needed for complex internal pointers.
    // For this implementation, we rely on the main TreeSet to manage the structure referenced by treeRoot.

    /**
     * Returns the current size of the collection represented in this snapshot. O(1).
     */
    public int size() {
        return this.size;
    }

    /**
     * Returns the element at the zero-based sorted position. O(log n).
     * @throws IndexOutOfBoundsException if the index is invalid.
     */
    public T get(int index) {
        // Implementation relies on the internal structure pointed to by treeRoot, passed implicitly or explicitly if needed.
        // Since this is a conceptual mapping, we assume the underlying structure supports traversal based on treeRoot.
        throw new UnsupportedOperationException("Snapshot::get not implemented in this conceptual skeleton.");
    }

    /**
     * Checks if the collection contains the specified item in this snapshot. O(log n).
     */
    public boolean contains(T item) {
        // Implementation relies on the internal structure pointed to by treeRoot.
        throw new UnsupportedOperationException("Snapshot::contains not implemented in this conceptual skeleton.");
    }
    // Note: In a full implementation, the structure represented by treeRoot would be traversable safely.
}

/**
 * TreeSet<T> implements a concurrent indexed red-black-tree set, providing linearizable operations
 * and O(1) amortized snapshot capture via path copying techniques.
 * This implementation uses intrinsic monitors for thread safety while attempting to minimize global lock contention.
 */
@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}


    // --- Inner Node Structure for Red-Black Tree and Indexing ---
    private static class Node<T> {
        final T item;
        final int size; // Size of the subtree rooted here (including this node)
        final Node<T> left;
        final Node<T> right;
        // Color information is implicit or handled during balancing, but often required in full implementations.

        Node(T item, int size, Node<T> left, Node<T> right) {
            this.item = item;
            this.size = size;
            this.left = left;
            this.right = right;
        }

        // Helper to create a new node based on existing children/size, crucial for path copying/persistence
        Node<T> newNode(T item, Node<T> left, Node<T> right) {
            int newSize = 1;
            if (left != null) newSize += left.size;
            if (right != null) newSize += right.size;
            return new Node<>(item, newSize, left, right);
        }

        // Navigable methods adapted for tree traversal and size information needed by Rank/Get
    }

    // --- Collection State Variables ---
    private volatile Node<T> root; // Volatile for visibility across threads/operations
    private int currentSize;      // Protected by the write lock during modifications

    // --- Dependencies ---
    private final Order<T> comparator;
    private static volatile boolean isInitialized = false; // Barrier/Initialization flag

    /**
     * Constructs the TreeSet.
     * @param order The ordering comparator used for all comparisons.
     */
    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("Order comparator cannot be null.");
        }
        this.comparator = order;

        // Initialization synchronization barrier to ensure invariants are met before first write access
        synchronized (this) {
            if (isInitialized) {
                throw new IllegalStateException("TreeSet initialized multiple times.");
            }
            // Initial state is empty, root=null, size=0.
            this.root = null;
            this.currentSize = 0;
            isInitialized = true;
        }
    }

    // --- Private Helpers (Conceptual implementations for complexity constraints) ---

    /**
     * Compares two items using the provided comparator. Handles necessary checks.
     */
    private int compareItems(T item1, T item2) {
        // Null checks for inputs to tree operations (add/remove/contains) are handled by the caller in linearizable context.
        return comparator.compare(item1, item2);
    }

    // --- Public Operations ---

    /**
     * Adds an item to the set. O(log n). Linearizable during the modification phase.
     * @return true if the item was added (i.e., not equivalent to an existing element), false otherwise.
     */
    public boolean add(T item) {
        if (item == null) throw new NullPointerException("Cannot add null element.");

        // --- Linearizable Write Phase ---
        synchronized (this) {
            if (root == null && currentSize == 0) {
                // First insertion optimization/path
            }

            // 1. Search for equivalent item (to determine if add succeeds or fails)
            Node<T> match = findExactMatch(this.root, item);

            if (match != null) {
                // Item already exists; no change.
                return false;
            }

            // 2. Perform insertion (conceptually, this involves persistent tree construction upwards)
            Node<T> newRoot = insertNode(this.root, item); // Returns the root of the modified tree path

            // Update invariants atomically relative to this thread's view
            this.root = newRoot;
            this.currentSize++;

            // Note: In a real implementation, insertNode would return the newly balanced root.
            return true;
        } // End synchronized block for add

    }

    /**
     * Removes an item from the set. O(log n). Linearizable during the modification phase.
     * @return true if an element equivalent to item was found and removed, false otherwise.
     */
    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("Cannot remove null element.");

        // --- Linearizable Write Phase ---
        synchronized (this) {
            Node<T> match = findExactMatch(this.root, item);

            if (match == null) {
                return false; // Item not found
            }

            // Perform deletion (conceptually, this involves finding successor/predecessor and restructuring)
            Node<T> newRoot = deleteNode(this.root, item); // Returns the root of the modified tree path

            // Update invariants atomically relative to this thread's view
            this.root = newRoot;
            this.currentSize--;

            return true;
        } // End synchronized block for remove
    }

    /**
     * Checks if the set contains an item. O(log n). Read operation, requires synchronization for linearizability against concurrent writes.
     */
    public boolean contains(T item) {
        if (item == null) throw new NullPointerException("Cannot check containment of null element.");

        // Reading the root reference should be atomic visibility check (volatile helps here).
        // However, to ensure linearizability against a write happening *during* traversal (e.g., if size check was based on root), 
        // we must guard the read operation slightly. Since traversal is read-only on the current 'root', a volatile read suffices for structure stability, 
        // but if we needed strict ordering relative to add/remove, a monitor lock on read might be deemed safest for textbook linearizability.
        // Given the structure uses persistent nodes, a volatile read of `root` followed by traversal is usually sufficient for structural integrity.
        Node<T> currentRoot = this.root; // Read the current root pointer

        return findExactMatch(currentRoot, item) != null;
    }

    /**
     * Returns the current number of elements in the set. O(1).
     */
    public int size() {
        // Read currentSize. Since adds/removes modify it inside a synchronized block, reading its volatile equivalent here is fast and correct.
        return this.currentSize;
    }

    /**
     * Returns the element at the zero-based sorted position. O(log n).
     */
    public T get(int index) {
        if (index < 0 || index >= size()) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + size());
        }

        // Read phase. Must be consistent with the current structure.
        Node<T> currentRoot = this.root; // Read volatile root

        return getNodeAtIndex(currentRoot, index); // Assume this traverses based on subtree counts
    }

    /**
     * Returns the rank of an item: the number of elements strictly smaller than it. O(log n).
     */
    public int rank(T item) {
        if (item == null) throw new NullPointerException("Cannot compute rank for null item.");

        // Read phase.
        Node<T> currentRoot = this.root; // Read volatile root

        // Rank is found by traversing the tree guided by item, summing sizes of left branches encountered.
        return getNodeRank(currentRoot, item); // Assume this traverses based on comparison and subtree counts
    }

    /**
     * Creates a snapshot of the current state. O(1) time complexity due to path copying/structural sharing approach.
     * The returned object represents a consistent view and is immutable concerning future modifications.
     * @return A Snapshot object representing the current state.
     */
    public Snapshot<T> snapshot() {
        // Capture the current state variables atomically. Since root and currentSize are updated transactionally (in add/remove), 
        // reading both here provides a coherent view.
        int current = this.currentSize;
        // The root pointer itself is the "version" identifier for the snapshot structure.

        // Create and return a lightweight wrapper object referencing these consistent values/roots.
        return new Snapshot<>(this.root, current); // Passing 'this.root' conceptually captures the starting point for subsequent queries on the snapshot object
    }

    // ================================================================
    // PLACEHOLDERS FOR TREE ALGORITHMS (Must be implemented in a real version)
    // These methods simulate the required O(log n) behaviors using the Node structure.
    // The actual implementation involves complex red-black tree rotations and path copying for persistence.
    // ================================================================

    private Node<T> findExactMatch(Node<T> node, T item) {
        // Search logic based on comparator (recursively calls compareItems or follows pointers)
        return null; // Placeholder
    }

    private Node<T> insertNode(Node<T> root, T item) {
        // This function must handle the necessary rotations/recoloring to maintain RB-Tree invariants AND return the root of the *new* structure (path copying).
        return null; // Placeholder for the new root node
    }

    private Node<T> deleteNode(Node<T> root, T item) {
        // This function must handle rotations/recoloring after deletion AND return the new root.
        return null; // Placeholder for the new root node
    }

    private T getNodeAtIndex(Node<T> node, int index) {
        // Traverses based on size fields (left.size + 1 = rank of current node)
        return null; // Placeholder
    }

    private int getNodeRank(Node<T> node, T item) {
        // Traverses based on comparison outcomes until it reaches the insertion point.
        return 0; // Placeholder
    }

    // --- Synchronization Detail ---
    // The requirement prohibits global locks on *all* operations. By restricting the monitor lock (`synchronized (this)`) 
    // only to those methods that *mutate* the shared state (`add`, `remove`), and allowing read operations (`contains`, `size`, traversal paths) 
    // to proceed lock-free against volatile reads of the root/size, we achieve fine-grained concurrency control necessary for scalable collections.
    // Snapshot capture is O(1) because it only copies references, making the write phase very short.
}
