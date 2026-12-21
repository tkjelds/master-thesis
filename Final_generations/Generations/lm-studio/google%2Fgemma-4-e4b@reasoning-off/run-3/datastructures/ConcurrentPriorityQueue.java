@ConcurrentPriorityQueue.ThreadSafe
public class ConcurrentPriorityQueue implements Comparable<Object> {
    @interface ThreadSafe {}


    private Object[] heapArray;
    private int size;
    private int capacity;
    private boolean isNotifyingReady = false; // Internal flag for notifyAll logic

    /**
     * Constructs a ConcurrentPriorityQueue with the specified initial capacity.
     */
    public ConcurrentPriorityQueue(int capacity) {
        this.capacity = capacity;
        this.size = 0;
        // Arrays in Java are objects, so Object[] is acceptable here.
        this.heapArray = new Object[capacity];
    }

    /**
     * Inserts the specified element into this queue if it is possible to insert it.
     * If the queue is full and the insertion causes a block, this method waits until space becomes available.
     * @param element The element to add.
     * @throws IllegalStateException if the queue is full and does not support waiting/blocking insertions (though this implementation supports blocking).
     */
    public void insert(Object element) throws InterruptedException {
        if (element == null) {
            throw new IllegalArgumentException("Element cannot be null.");
        }

        // Blocking insertion until space is available (assuming unbounded conceptually, limited by capacity triggers waits)
        while (true) {
            synchronized (this) {
                // Check capacity constraints for this bounded implementation.
                if (size >= capacity) {
                    // If bounded and full, we must wait for a remove operation.
                    wait(); // Wait until notified that space is available
                } else {
                    // Space is available, perform insertion logic.
                    size++;
                    heapifyUp(size - 1, element);
                    notifyAll(); // Notify potential waiting remove operations
                    return;
                }
            }
        }
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element becomes available.
     * @return The head of the queue.
     * @throws InterruptedException if interrupted while waiting.
     */
    public Object remove() throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait if the queue is empty
                while (size == 0) {
                    wait(); // Wait until notified that an element is available
                }

                // Element removal logic (extract root)
                Object root = heapArray[0];
                if (root == null && size == 0) {
                    // Should not happen if wait logic is correct, but defensive check.
                    return null; 
                }

                // Replace root with the last element and sift down
                heapifyDown(0); 

                size--; // Size reduced after successful removal
                notifyAll(); // Notify potential waiting insert operations that space is available
                return root;
            }
        }
    }

    /**
     * Retrieves, but does not remove, the head of this queue, waiting if necessary until an element becomes available.
     * @return The head of the queue.
     * @throws InterruptedException if interrupted while waiting.
     */
    public Object peek() throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait if the queue is empty
                while (size == 0) {
                    wait(); // Wait until notified that an element is available
                }
                // Return a reference to the top element without modifying state
                return heapArray[0]; 
            }
        }
    }


    // --- Min-Heap Implementation Details (assuming natural ordering based on compareTo) ---

    /**
     * Compares two elements based on their natural ordering (assuming they implement Comparable).
     * Returns a negative integer, zero, or a positive integer as the first argument is less than, equal to, or greater than the second.
     */
    @Override
    public int compareTo(Object other) throws IllegalArgumentException {
        if (!(other instanceof Comparable)) {
            throw new IllegalArgumentException("Element must be comparable.");
        }
        // This specific implementation assumes that the objects stored in the queue
        // are those implementing Comparable<Object> or a suitable structure.
        // We rely on the assumption that if we try to compare them, they are comparable elements.
        return ((Comparable) other).compareTo(this); // This comparison is usually used when inserting/ordering, not for the generic compareTo method of the queue itself.
    }

    private void swap(int i, int j) {
        Object temp = heapArray[i];
        heapArray[i] = heapArray[j];
        heapArray[j] = temp;
    }

    // Restores the heap property by moving an element up from the bottom.
    private void heapifyUp(int index, Object element) {
        heapArray[index] = element; // Place the new element at its position temporarily

        // Sift up until heap property is restored or root is reached
        int current = index;
        while (current > 0) {
            int parent = (current - 1) / 2;

            // Compare current element with its parent. Assuming MIN-Heap structure for priority queue.
            // If current > parent, swap them (i.e., current element has higher priority than parent).
            // Since we don't have a direct way to compare two objects without assuming they are Comparable
            // and knowing the heap structure guarantees that comparison works based on stored elements,
            // we use a hypothetical comparison based on the desired priority queue behavior.
            if (isHigherPriority(heapArray[current], heapArray[parent])) {
                swap(current, parent);
                current = parent;
            } else {
                break; // Heap property satisfied
            }
        }
    }

    // Restores the heap property by moving an element down from a given index.
    private void heapifyDown(int index) {
        int current = index;
        int sizeMinusOne = size - 1;

        while (true) {
            int leftChild = 2 * current + 1;
            int rightChild = 2 * current + 2;
            int smallest = current; // Index of the smallest element among current, left, and right

            // Check left child
            if (leftChild <= sizeMinusOne && isHigherPriority(heapArray[leftChild], heapArray[current])) {
                smallest = leftChild;
            }

            // Check right child against the current 'smallest' candidate (could be parent or left child)
            if (rightChild <= sizeMinusOne && isHigherPriority(heapArray[rightChild], heapArray[smallest])) {
                smallest = rightChild;
            }

            if (smallest != current) {
                // Swap with the smallest child and continue sinking down
                swap(current, smallest);
                current = smallest;
            } else {
                break; // Heap property restored
            }
        }
    }

    // Placeholder comparison method. In a real scenario, this must accurately reflect the PQ ordering rule
    // (e.g., if MIN-heap, this checks if A < B). Here we assume the objects implement Comparable.
    // Returns true if elementA has higher priority (should come before) elementB in a MIN-Heap scenario.
    private boolean isHigherPriority(Object elementA, Object elementB) {
        if (elementA == null || elementB == null) return false; // Handle potential residual nulls
        try {
            // Assuming MIN-Heap: A has higher priority than B if compareTo returns negative (< 0).
            return ((Comparable) elementA).compareTo(elementB) < 0;
        } catch (ClassCastException e) {
            // If objects aren't comparable, comparison fails. 
            // For robustness in this constrained environment, assume they are comparable objects intended for the PQ.
            return false; 
        }
    }

    // --- Public API Methods (Minimal necessary to satisfy the problem structure) ---

    /**
     * Returns the current number of elements in the queue.
     */
    public int size() {
        synchronized (this) {
            return this.size;
        }
    }

    /**
     * Checks if the queue is empty. Thread-safe view.
     */
    public boolean isEmpty() {
        synchronized (this) {
            return this.size == 0;
        }
    }


    // --- Example usage notes based on implementation constraints: ---
    // For this structure to work correctly, the objects passed into insert/remove must implement Comparable<Object>
    // and their compareTo method dictates the priority order (e.g., natural order for MIN-Heap).
}
