@ArrayQueue.ThreadSafe
class ArrayQueue {
    @interface ThreadSafe {}


    private int[] queueArray;
    private int front;
    private int tail;
    private int size;
    private final int capacity;

    /**
     * Constructs an ArrayQueue with the specified initial capacity.
     * The queue is bounded to this capacity, meaning it can hold up to `capacity` items.
     * @param capacity The maximum number of elements this queue can hold. Must be greater than 0.
     * @throws IllegalArgumentException if capacity is less than or equal to 0.
     */
    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be greater than zero.");
        }
        // The array stores N items, but we use N+1 slots internally to distinguish full from empty state reliably
        // when using modulo arithmetic for tail/front pointers, but since we are tracking 'size' explicitly,
        // a capacity+1 array size for N items is often used to simplify rollover logic when indices wrap.
        // For simplicity tracking size, we use capacity+1 array slots to allow one index difference between full/empty.
        this.capacity = capacity;
        this.queueArray = new int[capacity + 1];
        this.front = 0;
        this.tail = 0;
        this.size = 0;
    }

    /**
     * Inserts the specified element into this queue if it is possible to do so immediately without violating capacity restrictions.
     * If the queue is full, this method waits until space becomes available, then inserts the element.
     * @param item The element to add into the queue.
     * @throws InterruptedException if interrupted while waiting.
     */
    public void insert(int item) throws InterruptedException {
        synchronized (this) {
            while (size == capacity) {
                wait(); // Wait until space is available
            }

            // Add the item
            queueArray[tail] = item;
            tail = (tail + 1) % (capacity + 1);
            size++;

            // Notify waiting consumers that an item is now available
            notifyAll();
        }
    }

    /**
     * Retrieves and removes the head of this queue, if it is present.
     * If the queue is empty, this method waits until an element becomes available, then retrieves and removes it.
     * @return The head of this queue.
     * @throws InterruptedException if interrupted while waiting.
     */
    public int remove() throws InterruptedException {
        synchronized (this) {
            while (size == 0) {
                wait(); // Wait until an item is available
            }

            // Retrieve the item
            int item = queueArray[front];
            front = (front + 1) % (capacity + 1);
            size--;

            // Notify waiting producers that space is now available
            notifyAll();
            return item;
        }
    }

    /**
     * Returns the current number of elements in this queue.
     * This operation is thread-safe and does not block.
     * @return the number of elements currently in the queue.
     */
    public int isEmpty() {
        synchronized (this) {
            return size == 0 ? 0 : size;
        }
    }

    /**
     * Returns the current number of elements in this queue.
     * Note: This mirrors isEmpty() but returns the count directly for clarity regarding bounded queues.
     * @return the current number of elements in the queue (size).
     */
    public int size() {
        synchronized (this) {
            return this.size; // Accessing the synchronized field under lock is safe/consistent
        }
    }

    /**
     * Checks if the queue is currently empty. This operation is thread-safe and does not block.
     * @return true if the queue contains no elements, false otherwise.
     */
    public boolean isFull() {
        synchronized (this) {
            return size == capacity;
        }
    }
}
