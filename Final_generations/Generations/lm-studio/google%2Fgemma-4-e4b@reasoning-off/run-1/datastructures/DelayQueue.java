@DelayQueue.ThreadSafe
public class DelayQueue {
    @interface ThreadSafe {}


    private class Node {
        Object item;
        Node next;

        Node(Object item) {
            this.item = item;
        }
    }

    private Node head;
    private Node tail;
    private int size;
    private volatile boolean stopped;

    // Condition variables for producers and consumers
    // Producers wait when the queue is full (if bounded, but we'll implement unbounded/blocking behavior first)
    // Consumers wait when the queue is empty.

    public DelayQueue() {
        this.head = null;
        this.tail = null;
        this.size = 0;
        this.stopped = false;
    }

    /**
     * Inserts the specified element into this queue if it is non-null.
     * Blocks if the queue has a capacity constraint and is full until space becomes available.
     * Since no capacity was specified in the prompt, we assume an unbounded queue for simplicity of blocking behavior.
     * If this were bounded, producers would wait on a 'not full' condition.
     * @param item The element to insert.
     * @throws InterruptedException if interrupted while waiting.
     */
    public void put(Object item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("Item cannot be null");
        }

        Node newNode = new Node(item);

        // Synchronization block for structural changes to the queue
        synchronized (this) {
            while (tail != null && tail.next != null) {
                // This loop condition handles potential race conditions if multiple threads arrive at the same time, 
                // but in this simple structure, it mostly guards against logical errors during traversal.
            }

            if (tail == null) {
                // First element
                head = newNode;
                tail = newNode;
            } else {
                // Append to the tail
                tail.next = newNode;
                tail = newNode;
            }
            size++;

            // Notify waiting consumers that an item is available
            this.notifyAll(); 
        }
    }

    /**
     * Retrieves and removes the head of this queue, waiting if necessary until an element becomes available.
     * Returns null if the queue is empty and has been stopped.
     * @return The head of the queue, or null if timeout occurs (not applicable here) or queue is stopped and empty.
     * @throws InterruptedException if interrupted while waiting.
     */
    public Object take() throws InterruptedException {
        while (true) {
            Node currentHead;
            
            synchronized (this) {
                // Wait while the queue is empty AND it hasn't been stopped yet.
                while (head == null && !stopped) {
                    this.wait(); // Wait until notified AND check condition again upon waking up
                }

                // If head is null AND it's stopped, we cannot retrieve anything anymore.
                if (head == null && stopped) {
                    return null; // Signal that the queue is permanently empty/stopped
                }

                // If we reach here, head is not null (and thus the queue is not stopped/empty condition triggered)
                currentHead = head;
                head = currentHead.next;
                size--;

                // If the queue becomes empty, update tail to null (essential for correctness if we were modeling a strict FIFO buffer that shrinks)
                if (head == null && tail == currentHead) {
                    tail = null;
                }

                // Notify potential waiting producers (if capacity constraints were added later)
                this.notifyAll(); 
            } // End of synchronized block

            // Return the item outside the monitor to minimize holding time, though here we just return the object.
            return currentHead.item;
        }
    }

    /**
     * Stops the queue, causing subsequent calls to take() to return immediately without blocking.
     */
    public void shutdown() {
        synchronized (this) {
            if (!stopped) {
                stopped = true;
                // Wake up all threads waiting in take() so they can see the 'stopped' flag and exit gracefully.
                this.notifyAll(); 
            }
        }
    }

    /**
     * Returns the current number of elements in the queue.
     * Synchronization is needed to ensure atomicity of reading 'size'.
     */
    public int size() {
        synchronized (this) {
            return this.size;
        }
    }

    // Note: In a production system, additivity checks (e.g., checking if put/take throws an exception upon shutdown) 
    // and true boundedness controls would be required. The current implementation provides the core blocking/non-blocking lifecycle.
}
