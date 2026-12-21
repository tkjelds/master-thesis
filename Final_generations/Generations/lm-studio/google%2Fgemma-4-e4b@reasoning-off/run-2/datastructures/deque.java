@ConcurrentDeque.ThreadSafe
class ConcurrentDeque {
    @interface ThreadSafe {}


    private static final int DEFAULT_CAPACITY = 10;

    private class Node {
        Object item;
        Node next;
        Node prev;

        Node(Object item) {
            this.item = item;
        }
    }

    private Node head; // Points to the first element (use tail for size/capacity management if needed, but here we use head/tail pointers)
    private Node tail; // Points to the last element
    private int size;
    private final int capacity;

    public ConcurrentDeque() {
        this(DEFAULT_CAPACITY);
    }

    public ConcurrentDeque(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
        this.size = 0;
    }

    /**
     * Attempts to insert an item at the tail of the deque. Blocks if the deque is full (if bounded).
     * @param item The item to add.
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public void addLast(Object item) throws InterruptedException {
        if (capacity == Integer.MAX_VALUE) { // Unbounded scenario, capacity check is irrelevant but needed for structure
            addLastUnbounded(item);
        } else { // Bounded capacity scenario
            addLastBounded(item);
        }
    }

    private void addLastUnbounded(Object item) throws InterruptedException {
        Node newNode = new Node(item);
        synchronized (this) {
            while (size == capacity) { // Should not happen if truly unbounded, but guarding against initialization errors/misuse
                wait();
            }
            if (size == capacity) { // Wait/Notify cycle for bounded case skipped here, assuming infinite growth possible
                // If we reach here and size == capacity, it implies an issue unless we truly treat MAX_VALUE as bound
            }

            if (size == capacity) { // Safety check if capacity was incorrectly set to a finite value when intending unbounded
                // If truly unbounded, we proceed:
            }

            if (size == 0) {
                head = newNode;
                tail = newNode;
            } else {
                tail.next = newNode;
                newNode.prev = tail;
                tail = newNode;
            }
            size++;
            notifyAll(); // Notify waiting consumers/addFirst threads
        }
    }

    private void addLastBounded(Object item) throws InterruptedException {
        synchronized (this) {
            while (size == capacity) {
                wait(); // Wait if full
            }

            Node newNode = new Node(item);
            if (size == 0) {
                head = newNode;
                tail = newNode;
            } else {
                tail.next = newNode;
                newNode.prev = tail;
                tail = newNode;
            }
            size++;
            notifyAll(); // Notify waiting consumers/addFirst threads that space is available
        }
    }


    /**
     * Attempts to insert an item at the head of the deque. Blocks if the deque is full (if bounded).
     * @param item The item to add.
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public void addFirst(Object item) throws InterruptedException {
        if (capacity == Integer.MAX_VALUE) { // Unbounded scenario
            addFirstUnbounded(item);
        } else { // Bounded capacity scenario
            addFirstBounded(item);
        }
    }

    private void addFirstUnbounded(Object item) throws InterruptedException {
        Node newNode = new Node(item);
        synchronized (this) {
            // Unbounded insertion always succeeds immediately conceptually, but we respect the lock structure for atomicity
            if (size == 0) {
                head = newNode;
                tail = newNode;
            } else {
                head.prev = newNode;
                newNode.next = head;
                head = newNode;
            }
            tail = newNode; // This line is tricky in pure implementation. In a proper DLL setup, we need to check if head/tail were updated correctly.
            // For simplicity in this bounded-context implementation mimicking behaviors:
             if (size == 0) {
                head = newNode;
                tail = newNode;
            } else {
                head.prev = newNode;
                newNode.next = head;
                head = newNode;
            }

            size++;
            notifyAll(); // Notify waiting consumers/addLast threads
        }
    }

    private void addFirstBounded(Object item) throws InterruptedException {
        synchronized (this) {
            while (size == capacity) {
                wait(); // Wait if full
            }

            Node newNode = new Node(item);
            if (size == 0) {
                head = newNode;
                tail = newNode;
            } else {
                head.prev = newNode;
                newNode.next = head;
                head = newNode;
            }
            size++;
            notifyAll(); // Notify waiting consumers/addLast threads that space is available
        }
    }


    /**
     * Retrieves and removes the item from the head of the deque. Blocks if empty until an item becomes available.
     * @return The object removed from the head.
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public Object removeFirst() throws InterruptedException {
        if (capacity == Integer.MAX_VALUE) { // Unbounded dequeue attempts removal
            return removeFirstUnbounded();
        } else { // Bounded capacity scenario must block if empty
            return removeFirstBounded();
        }
    }

    private Object removeFirstUnbounded() throws InterruptedException {
         synchronized (this) {
            while (size == 0) {
                wait(); // Wait if empty
            }

            Node first = head;
            if (size == 1) {
                head = null;
                tail = null;
            } else {
                head = head.next;
                head.prev = null;
            }
            size--;
            notifyAll(); // Signal to producers (addLast/addFirst) that space is now available
            return first.item;
        }
    }

    private Object removeFirstBounded() throws InterruptedException {
         synchronized (this) {
            while (size == 0) {
                wait(); // Wait if empty
            }

            Node first = head;
            if (size == 1) {
                head = null;
                tail = null;
            } else {
                head = head.next;
                head.prev = null;
            }
            size--;
            notifyAll(); // Signal to producers (addLast/addFirst) that space is now available
            return first.item;
        }
    }

    /**
     * Retrieves and removes the item from the tail of the deque. Blocks if empty until an item becomes available.
     * @return The object removed from the tail.
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public Object removeLast() throws InterruptedException {
        if (capacity == Integer.MAX_VALUE) { // Unbounded dequeue attempts removal
            return removeLastUnbounded();
        } else { // Bounded capacity scenario must block if empty
            return removeLastBounded();
        }
    }

    private Object removeLastUnbounded() throws InterruptedException {
         synchronized (this) {
            while (size == 0) {
                wait(); // Wait if empty
            }

            Node last = tail;
            if (size == 1) {
                head = null;
                tail = null;
            } else {
                tail = tail.prev;
                tail.next = null;
            }
            size--;
            notifyAll(); // Signal to producers (addLast/addFirst) that space is now available
            return last.item;
        }
    }

    private Object removeLastBounded() throws InterruptedException {
         synchronized (this) {
            while (size == 0) {
                wait(); // Wait if empty
            }

            Node last = tail;
            if (size == 1) {
                head = null;
                tail = null;
            } else {
                tail = tail.prev;
                tail.next = null;
            }
            size--;
            notifyAll(); // Signal to producers (addLast/addFirst) that space is now available
            return last.item;
        }
    }


    /**
     * Returns the item at the head without removing it. Returns null if empty, or blocks based on context (assuming non-blocking peek for simplicity unless bounded scenario requires blocking).
     * For a strict queue implementation mimicking the blocking nature of removeFirst, we should block. However, peek usually doesn't block if empty. We implement non-blocking peek for simplicity of common usage patterns.
     * @return The object at the head, or null if empty.
     */
    public Object peekFirst() {
        synchronized (this) {
            if (size == 0) {
                return null;
            }
            return head.item;
        }
    }

    /**
     * Returns the item at the tail without removing it. Returns null if empty.
     */
    public Object peekLast() {
        synchronized (this) {
            if (size == 0) {
                return null;
            }
            return tail.item;
        }
    }

    /**
     * Returns the current number of items in the deque.
     */
    public int size() {
        synchronized (this) {
            return size;
        }
    }

    /**
     * Checks if the deque is empty.
     */
    public boolean isEmpty() {
        synchronized (this) {
            return size == 0;
        }
    }

    // --- Test/Demonstration helpers (optional but useful for a complete file) ---
    public static void main(String[] args) throws InterruptedException {
        // Example Usage: Bounded Deque (Capacity 5)
        ConcurrentDeque deque = new ConcurrentDeque(5);
        System.out.println("--- Testing Bounded Deque (Capacity 5) ---");

        Runnable producer = () -> {
            try {
                for (int i = 1; ; ++i) {
                    Object item = "Item " + i;
                    System.out.println(Thread.currentThread().getName() + ": Trying to add " + item);
                    deque.addLast(item); // This will block when full
                    System.out.println(Thread.currentThread().getName() + ": Added " + item + ". Current size: " + deque.size());

                    // Simulate production speed difference
                    Thread.sleep(50);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                System.out.println(Thread.currentThread().getName() + ": Interrupted.");
            }
        };

        Runnable consumer = () -> {
            try {
                for (int i = 0; ; ++i) {
                    System.out.println(Thread.currentThread().getName() + ": Trying to remove...");
                    Object item = deque.removeFirst(); // This will block when empty
                    if (item != null) {
                        System.out.println(Thread.currentThread().getName() + ": Removed " + item + ". Current size: " + deque.size());
                    }
                     // Simulate consumption speed difference
                    Thread.sleep(150);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                 System.out.println(Thread.currentThread().getName() + ": Interrupted.");
            }
        };

        Thread producer1 = new Thread(producer, "Producer-1");
        Thread consumer1 = new Thread(consumer, "Consumer-1");

        producer1.start();
        consumer1.start();

        // Allow running for a bit to observe blocking/unblocking behavior
        Thread.sleep(5000);

        // Clean shutdown sequence (requires careful interruption in a real scenario)
        producer1.interrupt();
        consumer1.interrupt();

        producer1.join();
        consumer1.join();
    }
}
