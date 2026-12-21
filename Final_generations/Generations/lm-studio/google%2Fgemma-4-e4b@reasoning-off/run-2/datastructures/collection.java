@CustomBlockingQueue.ThreadSafe
class CustomBlockingQueue<T> {
    @interface ThreadSafe {}


    private Object head; // Sentinel or actual element, depends on implementation details
    private int size = 0;
    private static final int CAPACITY_INITIAL = 10; // Initial capacity for array implementation simplicity

    // We will implement this as a bounded blocking queue for demonstrating complex synchronization.
    // Since the problem description is generic about *what* structure to implement,
    // a bounded queue provides clear scenarios for blocking/waiting.

    private Object[] buffer;
    private int headIndex = 0; // Index to take from
    private int tailIndex = 0; // Index to put into
    private int count = 0; // Current number of elements

    private final int capacity;
    private final boolean isBounded;
    private final int boundCapacity; // Only relevant if bounded

    // Constructor for a bounded queue
    public CustomBlockingQueue(int boundCapacity) {
        if (boundCapacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = boundCapacity;
        this.isBounded = true;
        this.boundCapacity = boundCapacity;
        this.buffer = new Object[boundCapacity];
    }

    // Constructor for an unbounded queue (using dynamic array resizing if needed, but sticking to fixed size for simplicity matching typical interview context unless unbounded behavior is critical)
    // For this solution, we stick to the bounded version matching the array usage pattern cleanly.

    /**
     * Inserts the specified element into this queue, waiting if necessary until space becomes available.
     */
    public void put(T item) throws InterruptedException {
        if (isBounded && count == capacity) {
            // Wait until there is a spot available
            synchronized (this) {
                while (count == capacity) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        // Restore interrupt status and propagate interruption
                        Thread.currentThread().interrupt();
                        throw e;
                    }
                }

                // Space found, proceed with insertion
                if (count < capacity) {
                    buffer[tailIndex] = item;
                    tailIndex = (tailIndex + 1) % capacity;
                    count++;
                    notifyAll(); // Signal potential consumers
                } else {
                    // Should theoretically not happen if wait condition was correct, but handles race conditions defensively.
                }
            }
        } else {
             // If it were unbounded, the wait loop wouldn't be strictly necessary here for capacity checks.
             // For robustness in a bounded context, we use the above logic path if count < capacity.
             // If truly unbounded, we'd resize or handle memory allocation failure gracefully.
            throw new UnsupportedOperationException("Unbounded queue implementation not fully fleshed out in this example context.");
        }
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element is available.
     * @return The head of the queue.
     * @throws InterruptedException if interrupted while waiting.
     */
    public T take() throws InterruptedException {
        synchronized (this) {
            while (count == 0) {
                try {
                    wait(); // Wait until there is an item
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }

            // Element available, proceed with retrieval
            if (count > 0) {
                T item = (T) buffer[headIndex];
                // Optional: help garbage collection by setting slot to null
                buffer[headIndex] = null;
                headIndex = (headIndex + 1) % capacity;
                count--;
                notifyAll(); // Signal potential producers
                return item;
            }
        }
        // Should be unreachable in correct flow
        throw new IllegalStateException("Queue unexpectedly empty after synchronization.");
    }

    /**
     * Returns the current number of elements in the queue. This operation does not block.
     */
    public int size() {
        synchronized (this) {
            return count;
        }
    }

    // --- Example Usage Main Method (Not part of the core API but helpful for completeness) ---
    public static void main(String[] args) throws InterruptedException {
        final int bound = 5;
        CustomBlockingQueue<Integer> queue = new CustomBlockingQueue<>(bound);

        // Producer Thread
        Thread producer = new Thread(() -> {
            try {
                for (int i = 1; i <= 15; i++) {
                    System.out.println("Producing: " + i);
                    queue.put(i);
                    Thread.sleep(100); // Simulate work time
                }
            } catch (InterruptedException e) {
                System.out.println("Producer interrupted.");
            }
        });

        // Consumer Thread
        Thread consumer = new Thread(() -> {
            try {
                for (int i = 0; i < 15; i++) {
                    Integer item = queue.take();
                    System.out.println("Consumed: " + item);
                    Thread.sleep(250); // Simulate slower work time
                }
            } catch (InterruptedException e) {
                System.out.println("Consumer interrupted.");
            }
        });

        producer.start();
        consumer.start();

        producer.join();
        consumer.join();
        System.out.println("Simulation finished.");
    }
}
