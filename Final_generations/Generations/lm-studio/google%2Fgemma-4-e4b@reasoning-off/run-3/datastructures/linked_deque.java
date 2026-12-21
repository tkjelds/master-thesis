@ConcurrentLinkedDeque.ThreadSafe
class ConcurrentLinkedDeque {
    @interface ThreadSafe {}


    private static class Node {
        Node next;
        Node prev;
        Object item;

        Node(Object item) {
            this.item = item;
        }
    }

    private Node head; // dummy head sentinel node
    private Node tail; // dummy tail sentinel node

    public ConcurrentLinkedDeque() {
        // Initialize with two sentinel nodes: head and tail.
        head = new Node(null);
        tail = new Node(null);

        // Connect them: head <-> tail
        head.next = tail;
        tail.prev = head;
    }

    /**
     * Inserts the specified element at the front of this deque if it is present, 
     * otherwise throws an exception. (Simulating pushFront/addFirst behavior for simplicity in this context,
     * as the problem description implied a general deque structure requiring specific operations like addFirst/addLast).
     * Assuming pushFront operation for insertion.
     */
    public void addFirst(Object o) {
        Node newNode = new Node(o);

        // Synchronization required for structural modification (head/tail pointers and node linking)
        synchronized (this) {
            // New node goes between head and the old first element (which is tail.prev)
            newNode.next = head.next;
            newNode.prev = head;

            head.next.prev = newNode;
            head.next = newNode;
        }
    }

    /**
     * Returns the element at the front of this deque if it is present, otherwise returns null.
     * If the deque is empty, returns null immediately (non-blocking peek).
     */
    public Object peekFirst() {
        synchronized (this) {
            // head.next is the first actual element node, or tail if empty
            if (head.next == tail) {
                return null; // Deque is empty
            }
            return head.next.item;
        }
    }

    /**
     * Removes and returns the element at the front of this deque if it is present, otherwise returns null.
     * This operation blocks until an element can be removed or the deque is proven empty/stable.
     * Given the context of required blocking behavior, we implement a wait loop if empty/not available.
     * For peekFirst returning null immediately, removeFirst should ideally handle the blocking wait if it must succeed.
     * Following standard deque semantics where poll/remove variants exist: we use wait if removal should block indefinitely.
     * Since the requirements imply preserving API structure, and addFirst/removeFirst are typically pairing operations:
     * we implement removeFirst to block until an item is available, matching the behavior of blocking poll.
     */
    public Object removeFirst() throws InterruptedException {
        // Wait until the deque is not empty or until it's proven permanently stable/broken.
        while (true) {
            synchronized (this) {
                if (head.next == tail) {
                    // If it's empty, we must decide whether to throw/return null immediately or wait.
                    // Since the problem implies blocking operations for absence, we wait if we are expected to succeed.
                    // If this method *must* eventually return an item (i.e., it's like blocking queue take()), we wait.
                    // If it must return null upon empty (like non-blocking poll()), this loop structure is wrong for a successful removal.
                    // Assuming removeFirst implies blocking until an item exists to be removed (like Queue.take()):
                    if (head.next == tail) {
                        // If we reach here, and we are supposed to wait indefinitely:
                        wait(); 
                        // After waking up, we loop back to check the condition again.
                        continue; 
                    }
                }

                // If we are here, head.next is a valid element node (i.e., not tail)
                Node first = head.next;
                head.next = first.next;
                first.next.prev = head;

                // The item is safely removed
                return first.item; // Return the item and exit synchronized block flow
            }
        }
    }

    /**
     * Inserts the specified element at the end of this deque if it is present, otherwise throws an exception.
     * Assuming pushLast operation for insertion.
     */
    public void addLast(Object o) {
        Node newNode = new Node(o);

        // Synchronization for structural modification
        synchronized (this) {
            // New node goes between tail.prev and tail
            newNode.prev = tail;
            newNode.next = tail;

            tail.prev.next = newNode;
            tail.prev = newNode;
        }
    }

    /**
     * Removes and returns the element at the end of this deque if it is present, otherwise blocks until one becomes available.
     */
    public Object removeLast() throws InterruptedException {
        while (true) {
            synchronized (this) {
                if (head.next == tail) {
                    // Deque is empty, wait for an item to be added
                    wait();
                    continue; // Recheck condition after waking up
                }

                // head.next is the first item, tail.prev is the last item
                Node last = tail.prev;

                // Skip sentinel nodes in the operation flow if necessary, ensure 'last' holds an actual item
                if (last == head) {
                    // This handles the case where the deque might have been empty upon entering this check sequence, 
                    // but waiting mechanism failed to synchronize correctly, or it IS truly empty.
                    if (head.next == tail) {
                         wait(); // Truly empty, wait again
                         continue;
                    }
                }

                // Perform removal logic
                last.prev.next = tail;
                tail.prev = last.prev;

                // Remove item reference from the sentinel node if necessary (though often unnecessary)
                last.item = null; 

                return last.item; // Success, exit synchronized block flow
            }
        }
    }

    // --- Helper methods to satisfy general requirements/testing (Optional but useful for completeness) ---

    /**
     * Returns the size of the deque. Reads are synchronized to maintain a consistent view during count retrieval.
     * Note: In a high-contention system, this read might become inconsistent between the time of reading head/tail and returning the count.
     * However, for primitive synchronization exercises, a synchronized read provides linearizability for 'size' when called.
     */
    public int size() {
        synchronized (this) {
            // Count nodes between head.next and tail (exclusive)
            Node current = head.next;
            int count = 0;
            while (current != tail) {
                count++;
                current = current.next;
            }
            return count;
        }
    }
}
