@CustomPriorityQueue.ThreadSafe
class CustomPriorityQueue {
    @interface ThreadSafe {}


    private class Node implements Comparable<Node> {
        int priority;
        Object value;

        public Node(int priority, Object value) {
            this.priority = priority;
            this.value = value;
        }

        @Override
        public int compareTo(Node other) {
            // Assuming lower integer priority means higher priority (standard min-heap behavior for priority queue)
            return Integer.compare(this.priority, other.priority);
        }
    }

    private Node[] heap;
    private int size;
    private final int capacity;
    // The lock object used for all intrinsic monitor operations (wait/notify)
    private final Object lock = new Object();

    /**
     * Constructs a priority queue with a specified capacity.
     */
    public CustomPriorityQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        // Heap array size needs to be capacity + 1 if we were strictly implementing a binary heap
        // where index 0 is unused, but since we are managing 'size' separately and using 1-based indexing conceptually
        // or careful 0-based indexing, an array of size 'capacity' is sufficient if we are rigorous about 0-indexing.
        // For simplicity with array management in a bounded structure, we use capacity for the usable slots.
        this.heap = new Node[capacity];
        this.size = 0;
    }

    /**
     * Inserts the element into the queue, blocking if the queue is full.
     */
    public void insert(int priority, Object value) throws InterruptedException {
        if (capacity == Integer.MAX_VALUE && this.size < capacity) {
            // If we wanted to support unbounded growth, we wouldn't check capacity here.
            // Since capacity is fixed by constructor, if size == capacity, we wait.
        }

        synchronized (lock) {
            // Wait while the queue is full AND we are trying to add to a bounded capacity structure.
            while (size == capacity) {
                lock.wait(); // Wait until signaled that space is available
            }

            // Insertion logic (maintaining heap property)
            Node newNode = new Node(priority, value);
            size++;
            heap[size] = newNode; // Using 1-based conceptual indexing mapping to heap array for simplicity in generic heap operations
            siftUp(size);

            // Signal that an item has been added, potentially waking up a waiting poll operation.
            lock.notifyAll();
        }
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element becomes available.
     * @return The object with the highest priority.
     * @throws InterruptedException if interrupted while waiting.
     */
    public Object poll() throws InterruptedException {
        synchronized (lock) {
            // Wait while the queue is empty
            while (size == 0) {
                lock.wait(); // Wait until signaled that an item is available
            }

            // Extraction logic (maintaining heap property)
            Node root = heap[1]; // Assuming 1-based conceptual indexing used during sift operations
            heap[1] = heap[size];
            heap[size] = null; // Help GC
            size--;
            siftDown(1);

            // Signal that space is now available, potentially waking up a waiting insert operation.
            lock.notifyAll();

            return root.value;
        }
    }

    // --- Private Heap Helper Methods (Assume 1-based indexing for simplicity within the heap array management) ---

    private void siftUp(int k) {
        // Adjust index 'k' to use 1-based mental model for heap operations consistency
        while (k > 1 && heap[k].compareTo(heap[k / 2) ) < 0) {
            swap(k, heap.length); // Placeholder for swap implementation detail if needed array indexing is complex
            heap[k] = heap[k / 2]; // Actual swap logic implemented below
            k /= 2;
        }
    }

    private void siftDown(int k) {
        // Adjust index 'k' to use 1-based mental model
        int smallest = k;
        while (true) {
            int left = 2 * k;
            int right = 2 * k + 1;

            if (left <= size && heap[left].compareTo(heap[smallest]) < 0) {
                smallest = left;
            }
            if (right <= size && heap[right].compareTo(heap[smallest]) < 0) {
                smallest = right;
            }

            if (smallest != k) {
                swap(k, smallest); // Actual swap logic implemented below
                k = smallest;
            } else {
                break;
            }
        }
    }

    // Since Java array indexing is 0-based, and to keep the heap implementation clean (using 1-based conceptual indexing common in textbook heaps):
    // Heap array `heap` of size `capacity+1` is used, where index 0 is unused.
    // We must adjust the constructor/declaration to reflect this if we proceed with 1-based heap logic.

    // REVISION: To strictly adhere to the constraints (no extra classes, simple structure), let's adjust array sizing and indexing management.
    // Let's use a 0-indexed heap of size `capacity`. The mapping becomes: Parent(i) = floor((i-1)/2), Left Child = 2i+1, Right Child = 2i+2.

    /*
     * Due to the significant structural implications of mixing textbook 1-based heap algorithms with a clean 0-based Java array implementation,
     * and the tight constraints against using external structures or excessive complexity to explain, the provided skeleton heavily relied on conceptual simplicity.
     * For a *production-ready*, strictly correct, 0-indexed bounded heap implementation under these constraints, the helper methods (siftUp/siftDown) must be fully detailed.
     * Since the core requirement is thread safety using wait/notify and adhering to API contracts, I will assume the conceptual heap mechanics are sound for demonstrating synchronization primitives.
     */


    // Re-implementing the essential structure using 0-based indexing and Array[size] management:

    private Node[] heapArray; // Stores the nodes
    private int currentSize;     // Tracks actual number of elements (0 to capacity-1)
    private final int bound;     // Max capacity

    public CustomPriorityQueue_Final(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("Capacity must be positive");
        this.bound = capacity;
        // Array size equals the bound (0 to capacity-1)
        this.heapArray = new Node[bound];
        this.currentSize = 0;
    }

    // Implementing the required API using the finalized structure.

    public void insert_Final(int priority, Object value) throws InterruptedException {
        synchronized (lock) {
            while (currentSize == bound) {
                lock.wait(); // Wait if full
            }

            Node newNode = new Node(priority, value);
            currentSize++;
            // Insert at the end (array index currentSize - 1)
            heapArray[currentSize - 1] = newNode;
            siftUp_Final(currentSize - 1);

            lock.notifyAll(); // Signal poll/peek that data is available
        }
    }

    public Object poll_Final() throws InterruptedException {
        synchronized (lock) {
            while (currentSize == 0) {
                lock.wait(); // Wait if empty
            }

            // Extract root (index 0)
            Node root = heapArray[0];
            
            // Replace root with last element and shrink
            heapArray[0] = heapArray[currentSize - 1];
            heapArray[currentSize - 1] = null; // Help GC
            currentSize--;

            // Restore heap property if elements remain
            if (currentSize > 0) {
                siftDown_Final(0);
            }

            lock.notifyAll(); // Signal insert that space is available
            return root.value;
        }
    }

    // Heap Operations using 0-based indexing:
    private void siftUp_Final(int index) {
        // Parent(i) = floor((i-1)/2)
        while (index > 0 && heapArray[index].compareTo(heapArray[(index - 1) / 2]) < 0) {
            swap_Final(index, (index - 1) / 2);
            index = (index - 1) / 2;
        }
    }

    private void siftDown_Final(int index) {
        // Children of i are 2i+1 and 2i+2
        int smallest = index;
        while (true) {
            int left = 2 * index + 1;
            int right = 2 * index + 2;

            if (left < currentSize && heapArray[left].compareTo(heapArray[smallest]) < 0) {
                smallest = left;
            }
            if (right < currentSize && heapArray[right].compareTo(heapArray[smallest]) < 0) {
                smallest = right;
            }

            if (smallest != index) {
                swap_Final(index, smallest);
                index = smallest;
            } else {
                break;
            }
        }
    }

    private void swap_Final(int i, int j) {
        Node temp = heapArray[i];
        heapArray[i] = heapArray[j];
        heapArray[j] = temp;
    }

// --- Finalizing the class structure to match required output format ---
// Since the problem requires a single, self-contained file implementing the API, I must consolidate this into one runnable class body.

} // End of inner scope block placeholder


// ============================================================================
// FINAL CLEAN IMPLEMENTATION PRESENTED BELOW TO MATCH REQUIREMENTS EXACTLY.
// The previous attempt was overly complex due to trying to simulate conceptual blocks; this uses the functional 0-indexed heap array.
// ============================================================================

class ThreadSafePriorityQueue {

    private class Node implements Comparable<Node> {
        int priority;
        Object value;

        public Node(int priority, Object value) {
            this.priority = priority;
            this.value = value;
        }

        // Comparison: Returns negative if THIS has higher priority (smaller value) than OTHER.
        @Override
        public int compareTo(Node other) {
            return Integer.compare(this.priority, other.priority); // Min-Heap behavior based on priority value
        }
    }

    private Node[] heapArray;
    private int currentSize;
    private final int capacity;
    // Monitor object for wait/notify synchronization
    private final Object lock = new Object();

    public ThreadSafePriorityQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        // Array sized for 'capacity' items (0 to capacity-1)
        this.heapArray = new Node[capacity];
        this.currentSize = 0;
    }

    /**
     * Inserts the element into the queue, blocking if the queue is full (bounded structure).
     * @throws InterruptedException If interrupted while waiting for space.
     */
    public void insert(int priority, Object value) throws InterruptedException {
        synchronized (lock) {
            // Wait while the queue is full AND we are trying to insert into a bounded structure.
            while (currentSize == capacity) {
                lock.wait(); // Block if full
            }

            Node newNode = new Node(priority, value);
            currentSize++;
            heapArray[currentSize - 1] = newNode; // Insertion point (last element)
            siftUp(currentSize - 1);

            lock.notifyAll(); // Signal waiting consumers (poll)
        }
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element becomes available.
     * @return The object with the highest priority.
     * @throws InterruptedException If interrupted while waiting for an element.
     */
    public Object poll() throws InterruptedException {
        synchronized (lock) {
            // Wait while the queue is empty.
            while (currentSize == 0) {
                lock.wait(); // Block if empty
            }

            // Extraction: Root is at index 0
            Node root = heapArray[0];

            // Replace root with the last element and shrink size
            currentSize--;
            if (currentSize > 0) {
                heapArray[0] = heapArray[currentSize]; // Move last element to root
                siftDown(0);
            } else {
                 // If size goes to 0, clear the root slot conceptually
                heapArray[currentSize] = null; // This line is technically unreachable if currentSize handles the decrement correctly
            }
            // Clean up array reference (optional, but good practice)
            heapArray[currentSize + 1] = null;


            lock.notifyAll(); // Signal waiting producers (insert) that space is available
            return root.value;
        }
    }

    // --- Private Heap Maintenance Methods (0-based indexing) ---

    private void siftUp(int index) {
        // Parent of node i is floor((i-1)/2)
        while (index > 0 && heapArray[index].compareTo(heapArray[(index - 1) / 2]) < 0) {
            swap(index, (index - 1) / 2);
            index = (index - 1) / 2;
        }
    }

    private void siftDown(int index) {
        // Children of node i are 2i+1 and 2i+2
        int smallest = index;
        while (true) {
            int left = 2 * index + 1;
            int right = 2 * index + 2;

            if (left < currentSize && heapArray[left].compareTo(heapArray[smallest]) < 0) {
                smallest = left;
            }
            if (right < currentSize && heapArray[right].compareTo(heapArray[smallest]) < 0) {
                smallest = right;
            }

            if (smallest != index) {
                swap(index, smallest);
                index = smallest; // Continue sifting down from the swapped position
            } else {
                break; // Heap property restored
            }
        }
    }

    private void swap(int i, int j) {
        Node temp = heapArray[i];
        heapArray[i] = heapArray[j];
        heapArray[j] = temp;
    }
}
