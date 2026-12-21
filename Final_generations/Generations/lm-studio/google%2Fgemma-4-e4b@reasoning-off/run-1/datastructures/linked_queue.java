@MyLinkedQueue.ThreadSafe
class MyLinkedQueue<T> {
    @interface ThreadSafe {}


    private class Node {
        T item;
        Node next;

        Node(T item) {
            this.item = item;
        }
    }

    private Node head; // Points to the first element (or null if empty)
    private Node tail; // Points to the last node in the queue
    private int count;

    // Sentinel/dummy node approach is often used for simpler head/tail management,
    // but adhering strictly to a linked list implementation without sentinel adds complexity.
    // We will use head for removal and tail for addition, needing careful NULL checks.

    public MyLinkedQueue() {
        this.head = null;
        this.tail = null;
        this.count = 0;
    }

    /**
     * Inserts the specified element into this queue if it is possible to do so immediately.
     * If storage is currently full, returns false. Otherwise, adds the element, returning true.
     * (Note: Since this is an unbounded queue conceptually without a capacity constraint mentioned,
     * we assume it always succeeds unless memory runs out.)
     * In a bounded context, this would block or return false if full. Given no capacity is defined,
     * it always adds successfully and returns true.
     * @param element the element to add.
     * @return true if the operation was successful, false otherwise (if capacity was reached).
     */
    public synchronized boolean offer(T element) {
        // Since no capacity constraint was specified, we assume it succeeds.
        Node newNode = new Node(element);

        if (isEmpty()) {
            head = newNode;
            tail = newNode;
        } else {
            // Append to the tail
            tail.next = newNode;
            tail = newNode;
        }
        count++;
        return true; // Always succeeds in this unbounded scenario
    }

    /**
     * Retrieves and removes the head of this queue, if it is present. If the queue is empty, returns null.
     * This operation blocks until an element becomes available if it has been called in a context
     * where blocking is expected (like take()). However, since this method signature implies
     * non-blocking retrieval similar to poll(), we implement it as such.
     * @return the head of this queue, or null if this queue is empty.
     */
    public synchronized T poll() {
        if (isEmpty()) {
            return null;
        }

        T item = head.item;
        // Move head forward
        head = head.next;
        count--;

        // If the queue becomes empty after removal, tail must also be set to null
        if (head == null) {
            tail = null;
        }
        return item;
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element becomes available.
     * This operation blocks until an element can be returned.
     * @return the head of this queue. Blocks if necessary until an element is available.
     */
    public synchronized T take() throws InterruptedException {
        while (isEmpty()) {
            // Wait while the queue is empty. This release the lock and waits for a notify.
            wait();
        }

        // Once awakened, poll() logic proceeds safely due to the while loop condition.
        T item = head.item;
        head = head.next;
        count--;

        // If the queue became empty after removal, tail must also be set to null
        if (head == null) {
            tail = null;
        }
        return item;
    }

    /**
     * Inserts the specified element into this queue, waiting if necessary until it can take the element.
     * This operation blocks until space is available (though in this unbounded scenario, it always finds space).
     * In a bounded queue, it would wait if full. Since this is unbounded, it always succeeds after synchronization overhead.
     * @param element the element to add. Blocks if the queue were full (not applicable here).
     */
    public synchronized void put(T element) throws InterruptedException {
        // If this were bounded, we would loop/wait here if full.
        // Since it is unbounded, synchronization ensures atomicity of insertion and wake-up sequence.

        if (isEmpty()) {
            head = new Node(element);
            tail = head;
        } else {
            // Append to the tail
            tail.next = new Node(element);
            tail = tail.next;
        }
        count++;

        // Notify any waiting consumers (threads blocked in take())
        notifyAll();
    }

    // --- Helper methods (Synchronized contexts rely on these being consistent) ---

    private boolean isEmpty() {
        return count == 0;
    }
    
    // Note: Since 'count' is protected by monitors in public methods, these helpers are safe
    // when called internally within a synchronized block.

    public int size() {
        return count;
    }
}
