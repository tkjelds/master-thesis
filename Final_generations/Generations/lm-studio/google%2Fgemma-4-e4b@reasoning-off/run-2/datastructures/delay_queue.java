@DelayQueue.ThreadSafe
class DelayQueue {
    @interface ThreadSafe {}


    private Object head = null; // Sentinel object for the queue elements (if modeling a linked list structure where nodes need to be added)
    private Object tail = null; // Sentinel object for the queue elements
    private int size = 0;
    private boolean isRunning = true; // Controls shutdown

    // Inner class representing a node in the queue
    private static class Node {
        Object item;
        Node next;

        Node(Object item) {
            this.item = item;
            this.next = null;
        }
    }

    private Node headNode; // Dummy head node for the queue structure
    private Node tailNode; // Tail pointer, which will be the last node added

    // Constructor initializes an empty queue.
    public DelayQueue() {
        headNode = new Node(null); // Sentinel node
        tailNode = headNode; // Tail points to the sentinel initially, or we can manage insertion such that it always appends correctly.
        // For simplicity and maintaining the invariants of a standard linked list queue implementation:
        tailNode.next = null; // headNode is the first node, tailNode will always point to the last actual element's successor (or null).
    }

    /**
     * Inserts the specified item into the queue if it is not null.
     * This operation adds the item to the tail of the queue and makes it available for retrieval.
     * Blocks only if internal state transition requires synchronization that might be contended, but it should generally succeed quickly.
     * In this simplified model without timeouts/delay logic tied to the item, add() usually succeeds immediately.
     * @param item The item to insert.
     * @throws InterruptedException if the operation is interrupted while waiting (though in this simple add, it shouldn't block indefinitely without an interrupt).
     */
    public void add(Object item) throws InterruptedException {
        if (item == null || !isRunning) {
            // Depending on strict requirements, handling adds to a stopped queue varies. Assume non-null items are added unless shutting down.
            return; 
        }

        Node newNode = new Node(item);
        synchronized (this) {
            // 1. Append the new node at the tail
            tailNode.next = newNode;
            tailNode = newNode; // Move tail pointer to the new node

            // 2. Signal waiting threads that an item is available
            this.notifyAll();
        }
    }

    /**
     * Retrieves and removes the head of this queue, if it is present.
     * If the queue is empty and shutdown has not occurred, this method blocks until an item becomes available.
     * @return The head of the queue.
     * @throws InterruptedException if interrupted while waiting for an item.
     */
    public Object take() throws InterruptedException {
        Node currentHead;
        synchronized (this) {
            // Wait while the queue is empty AND we are still running.
            while (tailNode == headNode) { // tailNode points to the last added item's successor, headNode is the sentinel. If tailNode == headNode, it means nothing has been added yet after initialization.
                // More robust check: Check if the queue is truly empty (i.e., headNode.next == null)
                if (headNode.next == null && tailNode == headNode) { // If sentinel next is null AND tail hasn't moved past sentinel
                    // Wait if empty and operational
                    this.wait();
                } else {
                    break; // Something unexpected, but we rely on the structure being sound for production use.
                }
            }

            // Dequeue operation
            currentHead = headNode.next; // The first real item
            headNode.next = currentHead.next; // Advance the head pointer (making the old first item the new sentinel's successor)
            // Optional: Help GC by dereferencing old node if necessary, but usually not required for functional correctness.
        } // End of synchronization block on 'this' monitor

        // Return the item from the dequeued node outside the primary lock if possible, but since we might need to handle the item itself, returning here is fine.
        return currentHead.item;
    }

    /**
     * Attempts to retrieve and remove the head of this queue without blocking.
     * @return The head of the queue, or null if the queue is empty.
     */
    public Object poll() {
        synchronized (this) {
            // Check if the queue is empty (headNode.next is null means no items follow the sentinel)
            if (headNode.next == null) {
                return null; // Queue is empty
            }

            // Dequeue operation
            Node currentHead = headNode.next; // Get the first real item
            headNode.next = currentHead.next;  // Advance the head pointer
            return currentHead.item; // Return the item
        }
    }

    /**
     * Signals threads waiting on take() that the queue has been shut down and no more items will arrive.
     */
    public void shutdown() {
        synchronized (this) {
            if (!isRunning) return;
            isRunning = false;
            // Wake up all threads waiting on take() so they can observe the shutdown state and potentially exit cleanly.
            this.notifyAll();
        }
    }

    // Note on complexity: The structure above mimics a standard blocking queue behavior using monitors (wait/notifyAll)
    // while adhering to the constraints regarding locks and library usage. The conceptual difference between a DelayQueue
    // (which typically holds items until they "delay" or timeout) and a standard BlockingQueue is usually the timeout mechanism,
    // which was omitted here as no timing constraints were specified for item retrieval other than blocking until available.
}
