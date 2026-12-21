@DelayQueue.ThreadSafe
public class DelayQueue {
    @interface ThreadSafe {}


    private class Node {
        Object item;
        Node next;

        Node(Object item) {
            this.item = item;
            this.next = null;
        }
    }

    private Node head; // Head of the queue (holding the next item to be dequeued)
    private Node tail; // Tail of the queue (where new items are added)
    private int size;

    // --- Enqueue/Insertion ---

    /**
     * Inserts the specified item into the queue, waiting if the queue is bounded and full.
     * For this unbounded implementation requirement emulation (since no bound was given), it adds immediately.
     * If a bounded version were required, this method would block on insertion into a full queue.
     * @param item The item to insert.
     */
    public void enqueue(Object item) throws InterruptedException {
        Node newNode = new Node(item);
        synchronized (this) {
            // In a bounded queue, we would wait here if the size == capacity.
            // Since no bound is specified, we add immediately.

            if (tail == null) {
                head = newNode;
                tail = newNode;
            } else {
                tail.next = newNode;
                tail = newNode;
            }
            size++;

            // Notify waiting dequeue operations that an item is available.
            this.notifyAll();
        }
    }

    // --- Dequeue/Removal ---

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element becomes available.
     * @return The head of the queue.
     * @throws InterruptedException If interrupted while waiting.
     */
    public Object dequeue() throws InterruptedException {
        synchronized (this) {
            // Wait while the queue is empty. Guard against spurious wakeups using 'while'.
            while (head == null) {
                this.wait(); // Releases lock and waits until notified
            }

            // Item is present, proceed with removal.
            Node oldHead = head;
            head = oldHead.next;
            if (tail == oldHead) { // If the queue becomes empty after removal
                tail = null;
            }

            size--;
            // Break the wait on other threads that might be waiting for an item to arrive.
            this.notifyAll();

            // Return the item from the removed node structure
            return oldHead.item;
        }
    }

    // --- Status Check (Optional but helpful for lifecycle/logging) ---

    /**
     * Returns the current number of elements in this queue. Thread-safe view of size.
     * @return The current size.
     */
    public int size() {
        synchronized (this) {
            return size;
        }
    }

    /**
     * Checks if the queue is empty. Thread-safe check.
     * @return true if empty, false otherwise.
     */
    public boolean isEmpty() {
        synchronized (this) {
            return head == null;
        }
    }

    // --- Main method for testing context (optional in final submission but helpful) ---
    public static void main(String[] args) {
        DelayQueue queue = new DelayQueue();

        // Test Enqueue and Dequeue concurrently
        Thread producer = new Thread(() -> {
            try {
                System.out.println("Producer started.");
                for (int i = 1; i <= 5; i++) {
                    System.out.println("Producing item: " + i);
                    queue.enqueue(i);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        Thread consumer = new Thread(() -> {
            try {
                System.out.println("Consumer started.");
                for (int i = 0; i < 5; i++) {
                    Object item = queue.dequeue(); // This blocks until an item is available
                    System.out.println("Consumed item: " + item);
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
            Thread.currentThread().interrupt();
        }
        System.out.println("Demo finished.");
    }
}
