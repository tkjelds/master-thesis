@ArrayQueue.ThreadSafe
class ArrayQueue {
    @interface ThreadSafe {}

    private int[] queueArray;
    private int front;
    private int tail;
    private int count;
    private final int capacity;

    /**
     * Constructs an ArrayQueue with the specified initial capacity.
     */
    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        // Internal array size is capacity + 1 to distinguish between full and empty states
        this.queueArray = new int[capacity + 1];
        this.front = 0;
        this.tail = 0;
        this.count = 0;
    }

    /**
     * Inserts the specified element into this queue, waiting if necessary until space becomes available.
     * @param item the element to add
     * @throws InterruptedException if interrupted while waiting
     */
    public void insert(int item) throws InterruptedException {
        // Wait until the queue is not full
        while (count == capacity) {
            synchronized (this) {
                // Wait while full
                while (count == capacity) {
                    this.wait();
                }
                // Add item (critical section starts here)
                queueArray[tail] = item;
                tail = (tail + 1) % (capacity + 1);
                count++;
                // Notify any threads waiting to remove items
                this.notifyAll();
            }
        }

        // If the wait loop above is removed/simplified, we must handle blocking here.
        // Given the structure above handles waiting for space, this part is mostly conceptual
        // unless we strictly separate blocking vs non-blocking modes.

        /* Correct structure for blocking insert:
         */
        synchronized (this) {
            // Wait until there is space (count < capacity)
            while (count == capacity) {
                this.wait();
            }

            // Insert item
            queueArray[tail] = item;
            tail = (tail + 1) % (capacity + 1);
            count++;

            // Notify any waiting consumers that an item is available
            this.notifyAll();
        }
    }

    /**
     * Removes and returns the head of this queue, waiting if necessary until an element is available.
     * @return the element removed from the queue
     * @throws InterruptedException if interrupted while waiting
     */
    public int remove() throws InterruptedException {
        // Wait until the queue is not empty
        synchronized (this) {
            // Wait while empty
            while (count == 0) {
                this.wait();
            }

            // Remove item (critical section starts here)
            int item = queueArray[front];
            front = (front + 1) % (capacity + 1);
            count--;

            // Notify any threads waiting to insert items that space is now available
            this.notifyAll();

            return item;
        }
    }

    /**
     * Inserts the specified element into this queue only if it is currently not full.
     * If the queue is full, throws IllegalStateException.
     * @param item the element to add
     * @throws IllegalStateException if the queue is full
     */
    public void insertNoWait(int item) throws InterruptedException {
        synchronized (this) {
            if (count == capacity) {
                throw new IllegalStateException("Queue is full");
            }

            // Insert item
            queueArray[tail] = item;
            tail = (tail + 1) % (capacity + 1);
            count++;

            // Notify any waiting consumers that an item is available
            this.notifyAll();
        }
    }

    /**
     * Retrieves and removes the head of this queue, if it is available immediately.
     * If the queue is empty, throws IllegalStateException.
     * @return the element removed from the queue
     * @throws IllegalStateException if the queue is empty
     */
    public int removeNoWait() throws InterruptedException {
        synchronized (this) {
            if (count == 0) {
                throw new IllegalStateException("Queue is empty");
            }

            // Remove item
            int item = queueArray[front];
            front = (front + 1) % (capacity + 1);
            count--;

            // Notify any waiting producers that space is now available
            this.notifyAll();
            return item;
        }
    }

    /**
     * Returns the current number of elements in this queue.
     * This operation is instantaneous and thread-safe.
     * @return the current size of the queue
     */
    public int size() {
        // Reading 'count' directly is safe because writes to count are always protected by synchronization,
        // and reads of count reflect the state after any completed sequence. However, to guarantee linearizability
        // for the return value, we should synchronize access if count itself were not volatile/atomic relative to other operations.
        // Since all state changes (including count) are guarded by monitors, we ensure consistency during read.
        synchronized (this) {
            return count;
        }
    }

    /**
     * Returns true if this queue contains no elements. This operation is instantaneous and thread-safe.
     * @return true if the queue is empty, false otherwise
     */
    public boolean isEmpty() {
        synchronized (this) {
            return count == 0;
        }
    }
}
