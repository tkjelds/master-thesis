@CustomBlockingQueue.ThreadSafe
public class CustomBlockingQueue<T> {
    @interface ThreadSafe {}


    private Object[] buffer;
    private int capacity;
    private int size = 0;
    private int head = 0; // Index of the next element to be retrieved
    private int tail = 0; // Index where the next element will be inserted

    /**
     * Constructs a queue with the specified capacity.
     * @param capacity The maximum number of elements in this queue. Must be greater than 0.
     */
    public CustomBlockingQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        this.buffer = new Object[capacity];
    }

    /**
     * Inserts the specified element into this queue, waiting if necessary until space becomes available.
     * @param item The element to add.
     * @throws InterruptedException if interrupted while waiting.
     */
    public void put(Object item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }

        while (true) {
            // Wait while the queue is full
            synchronized (this) {
                while (size == capacity) {
                    wait(); // Releases lock and waits until notified
                }

                // Insert the item
                if (size < capacity) {
                    buffer[tail] = item;
                    tail = (tail + 1) % capacity;
                    size++;
                    notifyAll(); // Signal that an element is available
                    return;
                }
            }
        }
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element is available.
     * @return The head of the queue.
     * @throws InterruptedException if interrupted while waiting.
         */
    public Object take() throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait while the queue is empty
                while (size == 0) {
                    wait(); // Releases lock and waits until notified
                }

                // Retrieve the element
                if (size > 0) {
                    @SuppressWarnings("unchecked")
                    Object item = (Object) buffer[head];
                    buffer[head] = null; // Help garbage collection
                    head = (head + 1) % capacity;
                    size--;
                    notifyAll(); // Signal that space is available
                    return item;
                }
            }
        }
    }

    /**
     * Returns the current number of elements in this queue.
     * @return The current size of the queue.
     */
    public int size() {
        synchronized (this) {
            return size;
        }
    }

    /**
     * Returns true if this queue contains no elements.
     * @return true if the queue is empty, false otherwise.
     */
    public boolean isEmpty() {
        synchronized (this) {
            return size == 0;
        }
    }

    // --- Example usage demonstration (optional, for testing correctness) ---
    /*
    public static void main(String[] args) {
        CustomBlockingQueue<Integer> queue = new CustomBlockingQueue<>(3);

        // Producer thread
        Thread producer = new Thread(() -> {
            try {
                for (int i = 1; i <= 5; i++) {
                    System.out.println("Producing: " + i);
                    queue.put(i);
                    Thread.sleep(100); // Simulate work time
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        // Consumer thread
        Thread consumer = new Thread(() -> {
            try {
                for (int i = 0; i < 5; i++) {
                    Object item = queue.take();
                    System.out.println("Consumed: " + item);
                    Thread.sleep(300); // Simulate processing time
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        producer.start();
        consumer.start();

        try {
            producer.join();
            consumer.join();
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }
    */
}
