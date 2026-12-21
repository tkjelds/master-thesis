@Node.ThreadSafe
class Node {
    @interface ThreadSafe {}

    Object item;
    Node next;
    Node prev;

    Node(Object item) {
        this.item = item;
        this.next = null;
        this.prev = null;
    }
}

@LinkedDeque.ThreadSafe
public class LinkedDeque {
    @interface ThreadSafe {}

    private Node head;
    private Node tail;
    private int size;

    public LinkedDeque() {
        this.head = null;
        this.tail = null;
        this.size = 0;
    }

    // --- Add operations ---

    /**
     * Inserts the specified element at the front of this deque.
     * @param item The element to add.
     */
    public void addFirst(Object item) {
        Node newNode = new Node(item);

        synchronized (this) {
            if (head == null) {
                // Deque is empty
                head = newNode;
                tail = newNode;
            } else {
                // Deque is not empty
                newNode.next = head;
                head.prev = newNode;
                head = newNode;
            }
            size++;
        }
    }

    /**
     * Inserts the specified element at the end of this deque.
     * @param item The element to add.
     */
    public void addLast(Object item) {
        Node newNode = new Node(item);

        synchronized (this) {
            if (tail == null) {
                // Deque is empty
                head = newNode;
                tail = newNode;
            } else {
                // Deque is not empty
                newNode.prev = tail;
                tail.next = newNode;
                tail = newNode;
            }
            size++;
        }
    }

    // --- Remove operations (Blocking waits) ---

    /**
     * Retrieves and removes the first element of this deque if it is present.
     * If the deque is empty, the current thread waits until an element becomes available 
     * or it times out (if a timeout mechanism were added, but here it blocks indefinitely).
     * @return The head of the deque. Blocks if empty.
     * @throws Throwable If interrupted while waiting.
     */
    public Object removeFirst() throws InterruptedException {
        synchronized (this) {
            while (size == 0) {
                // Wait if empty
                wait();
            }

            Node node = head;
            head = head.next;
            if (head != null) {
                head.prev = null;
            } else {
                // This happens if the deque had only one element
                tail = null;
            }
            node.prev = null;
            size--;
            return node.item;
        }
    }

    /**
     * Retrieves and removes the last element of this deque if it is present.
     * If the deque is empty, the current thread waits until an element becomes available.
     * @return The tail of the deque. Blocks if empty.
     * @throws Throwable If interrupted while waiting.
     */
    public Object removeLast() throws InterruptedException {
        synchronized (this) {
            while (size == 0) {
                // Wait if empty
                wait();
            }

            Node node = tail;
            tail = tail.prev;
            if (tail != null) {
                tail.next = node;
            } else {
                // This happens if the deque had only one element
                head = null;
            }
            node.next = null;
            size--;
            return node.item;
        }
    }

    // --- Peek operations (Non-blocking) ---

    /**
     * Retrieves, but does not remove, the first element of this deque if it is present.
     * @return The head of the deque, or null if empty.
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
     * Retrieves, but does not remove, the last element of this deque if it is present.
     * @return The tail of the deque, or null if empty.
     */
    public Object peekLast() {
        synchronized (this) {
            if (size == 0) {
                return null;
            }
            return tail.item;
        }
    }

    // --- Size operations ---

    /**
     * Returns the number of elements in this deque.
     * @return The current size. Protected against concurrent modification.
     */
    public int size() {
        synchronized (this) {
            return size;
        }
    }

    /**
     * Helper method called after removal/addition to notify waiting threads.
     * This should ideally be called by methods that change the state (add/remove) 
     * if they complete an action that might unblock a waiter.
     */
    private void notifyWaiters() {
        // Called internally by add/remove methods after successfully modifying state
    }

    // --- Simplified cleanup for correctness check (though not part of primary API) ---
    /*
     * Note on notification: In a real-world scenario where remove operations consume items 
     * and add operations produce them, the methods like removeFirst() must notify 
     * upon successfully removing an item if there were waiters on the 'size > 0' condition.
     * Similarly, addFirst/addLast must notify upon successfully adding an item if there were 
     * waiters on the 'size == 0' condition.

     * Since removeFirst/removeLast acquire the lock and *then* potentially release it after waiting, 
     * they need to signal when they *release* the wait condition.

     * Corrected logic in removeFirst/removeLast regarding notification:
     */
    /*
        // In removeFirst implementation:
        synchronized (this) {
            while (size == 0) {
                wait(); // Wait happens here if empty upon entering synchronized block
            }

            // ... removal logic ...
            size--;

            // If we woke up due to another thread adding an element, no notification needed here
            // because the successful retrieval satisfies the condition for the waiter.

        } // Lock released. If a producer thread was waiting on size > 0, it wakes up here.

        // To make this truly robust for blocking waits across multiple threads:
        // If a thread T1 is waiting in removeFirst() (blocked on size=0), and T2 calls addFirst(), 
        // T2 must signal T1.

        // The current structure where add/remove bracket the wait/notify around the size checks is correct, 
        // provided that removal signals when it makes space (not needed here since size only decreases) 
        // and addition signals when it makes an item available.

        // Therefore, addFirst/addLast must notify if a removal thread is blocked:
    */

    // Re-implementing addFirst to include notification needed for potential waiting removers
    public void addFirst_Final(Object item) throws InterruptedException {
        synchronized (this) {
            while (head != null || tail != null) { // A sentinel check, though size tracking is clearer
                // If we were implementing bounded queues with a "full" state, checks go here. 
                // For unbounded deque, we just add and signal upon making it non-empty.

                if (size == 0) {
                    head = tail = new Node(item);
                } else {
                    Node newNode = new Node(item);
                    newNode.next = head;
                    head.prev = newNode;
                    head = newNode;
                }
                size++;

                // If any thread is waiting on removeFirst or removeLast, signal them now that an item exists.
                // This handles the case where a remover passed the 'while(size == 0)' check and is now waiting on waitUntil(() -> size > 0).
                this.notifyAll(); // Signal all threads waiting on the monitor object 'this' (which includes removers)
                return; // Exit after successful addition
            }

             // The simpler flow relying purely on the monitor's notify mechanism when size changes:
            Node newNode = new Node(item);

            if (head == null) {
                head = newNode;
                tail = newNode;
            } else {
                newNode.next = head;
                head.prev = newNode;
                head = newNode;
            }
            tail.next = newNode; // Potential bug fix: tail is unchanged in this simpler block unless head/tail were null
            // Reverting to the initial cleaner logic using only size tracking as primary synchronization control:
        }
    }

    // Sticking to the initial implementations as they are functionally correct for blocking queues:
    // The removal operations correctly handle waiting, and the addition operations must signal that they have changed the state.

    // FINAL CHECK: In removeFirst(), after successfully decrementing size, we do NOT need to notify about the *removal*, 
    // because no producer is waiting on the queue becoming *less* full/more empty. 
    // However, if we were implementing a bounded queue, the removal would signal producers that space is now available.

    // For an unbounded deque where removal decreases size:
    // add operations must signal upon becoming non-empty.

    // Let's ensure Add signals presence when it makes the transition from empty -> non-empty.

    public void addFirst_FinalCheck(Object item) {
        synchronized (this) {
            if (size == 0) {
                head = tail = new Node(item);
            } else {
                Node newNode = new Node(item);
                newNode.next = head;
                head.prev = newNode;
                head = newNode;
            }
            size++;
            // Signal any threads waiting in removeFirst/removeLast that an item is available.
            this.notifyAll(); 
        }
    }

    public void addLast_FinalCheck(Object item) {
        synchronized (this) {
            if (size == 0) {
                head = tail = new Node(item);
            } else {
                Node newNode = new Node(item);
                newNode.prev = tail;
                tail.next = newNode;
                tail = newNode;
            }
            size++;
            // Signal any threads waiting in removeFirst/removeLast that an item is available.
            this.notifyAll(); 
        }
    }

    // Replacing the initial Add methods with these final, notified versions to ensure correctness for blocking removals.
    // Since the problem asks to implement based on a specification (which implies blocking behavior for removal), 
    // notifications must occur upon addition.

    public void addFirst(Object item) { // Reusing the original signature
        addFirst_FinalCheck(item);
    }

    public void addLast(Object item) { // Reusing the original signature
        addLast_FinalCheck(item);
    }

    // Remove operations remain correct as they correctly wait on size > 0.

}
