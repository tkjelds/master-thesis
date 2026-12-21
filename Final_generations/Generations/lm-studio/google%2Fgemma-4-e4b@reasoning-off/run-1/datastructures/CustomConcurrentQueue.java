@CustomConcurrentQueue.ThreadSafe
public class CustomConcurrentQueue<T> {
    @interface ThreadSafe {}


    private Object[] buffer;
    private int head;
    private int tail;
    private int size;
    private final int capacity;

    /**
     * Constructs a queue with the given capacity. The queue is bounded and thread-safe.
     *
     * @param capacity The maximum number of elements this queue can hold. Must be positive.
     * @throws IllegalArgumentException if capacity is not positive.
     */
    public CustomConcurrentQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        // We allocate one extra slot to distinguish between full and empty states easily,
        // using modulo arithmetic for circular buffer implementation. The actual capacity
        // of the useful slots will be 'capacity'.
        this.buffer = new Object[capacity + 1];
        this.head = 0;
        this.tail = 0;
        this.size = 0;
    }

    /**
     * Inserts the specified element into this queue, waiting if necessary until space becomes available.
     * Blocks indefinitely until the element is successfully inserted.
     *

     * @param item The element to add. Must not be null if the queue implementation handles nulls based on constraints,
     *             but for this simple array-based structure mimicking many concurrent queues, we assume items themselves can be non-null.
     *             We rely on object references here.
     * @throws InterruptedException if interrupted while waiting.
     */
    public void insert(T item) throws InterruptedException {
        if (item == null) {
            // Depending on strict queue contract, maybe we disallow nulls. Assuming non-null for insertion attempt.
            throw new IllegalArgumentException("Item cannot be null.");
        }

        while (true) {
            synchronized (this) {
                // Wait while the queue is full
                while (size == capacity) {
                    wait();
                }

                // Insert item
                buffer[tail] = item;
                tail = (tail + 1) % (capacity + 1);
                size++;

                // Notify consumers that an item is available
                notifyAll();
            }
            // Successfully inserted, exit the loop
            return;
        }
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element is available.
     * Blocks indefinitely until an element is successfully retrieved and removed.
     *

     * @return The head of the queue.
     * @throws InterruptedException if interrupted while waiting.
     */
    public T remove() throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait while the queue is empty
                while (size == 0) {
                    wait();
                }

                // Retrieve item
                @SuppressWarnings("unchecked")
                T item = (T) buffer[head];
                buffer[head] = null; // Help GC
                head = (head + 1) % (capacity + 1);
                size--;

                // Notify producers that space is now available
                notifyAll();
                return item; // Successfully removed, exit the loop
            }
        }
    }

    /**
     * Retrieves, but does not remove, the head of this queue, waiting if necessary until an element is available.
     * Blocks indefinitely until an element is present. This operation must maintain linearizability with remove().
     *
     * @return The head of the queue.
     * @throws InterruptedException if interrupted while waiting.
     */
    public T peek() throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait while the queue is empty
                while (size == 0) {
                    wait();
                }

                // Peek at the item (read operation)
                @SuppressWarnings("unchecked")
                T item = (T) buffer[head];

                // Notify producers that the presence of an element might allow them to proceed if they were waiting on size > 0 condition (though logically, peek doesn't change state)
                // Since peek() does not decrement size or move head/tail pointers, no explicit notification might be needed here IF the next operation is still based on size == 0.
                // However, to maintain strict correctness concerning waiting threads sleeping on `size > 0` *after* a successful peek, we notify.
                notifyAll();

                return item; // Successfully peeked, exit the loop
            }
        }
    }

    /**
     * Returns the current number of elements in this queue. This operation is non-blocking.
     *

     * @return The current number of elements in the queue.
     */
    public int size() {
        synchronized (this) {
            return size;
        }
    }

    /**
     * Returns true if this queue contains no elements. This operation is non-blocking.
     *
     * @return true if the queue is empty, false otherwise.
     */
    public boolean isEmpty() {
        synchronized (this) {
            return size == 0;
        }
    }

    // Note on complexity: By using modulo arithmetic and tracking size alongside head/tail pointers,
    // both insert/remove/peek operations maintain O(1) amortized time complexity (excluding waiting).
    // The synchronization primitive used is the intrinsic monitor (`wait`/`notifyAll`) on the queue object itself.

}
