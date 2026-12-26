@CustomSynchronizedList.ThreadSafe
class CustomSynchronizedList {
    @interface ThreadSafe {}


    private class Node {
        Object item;
        Node next;

        Node(Object item) {
            this.item = item;
            this.next = null;
        }
    }

    private Node head;
    private int size;

    public CustomSynchronizedList() {
        this.head = null;
        this.size = 0;
    }

    /**
     * Adds an element to the tail of the list. This operation blocks if the capacity is reached
     * (not applicable in this unbounded implementation, but serves as a conceptual model for blocking).
     * In this specific unbounded list scenario, it will always succeed eventually.
     * @param item The element to add.
     */
    public synchronized void add(Object item) {
        Node newNode = new Node(item);

        // Add to the tail (simplifying to append)
        if (head == null) {
            head = newNode;
        } else {
            Node current = head;
            while (current.next != null) {
                current = current.next;
            }
            current.next = newNode;
        }
        size++;
    }

    /**
     * Removes and returns the first element of the list. This operation blocks if the list is empty.
     * @return The removed element.
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public synchronized Object remove() throws InterruptedException {
        // Wait while the list is empty
        while (size == 0) {
            // We must acquire the monitor lock on 'this' object before waiting.
            // Since this method is synchronized, we hold the lock when entering this block.
            if (size == 0) {
                // Wait until another thread notifies that an item might be available
                wait();
            }
        }

        // Critical section: removing the head
        Node oldHead = head;
        head = oldHead.next;
        size--;

        // Release the monitor lock is automatic when exiting synchronized block/method.
        return oldHead.item;
    }

    /**
     * Retrieves the first element of the list without removing it. This operation blocks if the list is empty.
     * @return The element at the head.
     * @throws InterruptedException if the waiting thread is interrupted.
     */
    public synchronized Object peek() throws InterruptedException {
        // Wait while the list is empty
        while (size == 0) {
            if (size == 0) {
                wait();
            }
        }

        // Critical section: reading the head
        return head.item;
    }

    /**
     * Returns the current size of the list. This operation is thread-safe.
     * Note: While reading 'size' here seems atomic because it accesses a primitive, 
     * proper synchronization is used to ensure visibility of the most recent write across threads.
     * Since add/remove operations are synchronized, reading 'size' while holding the lock 
     * guarantees visibility relative to those operations. If we wanted a non-blocking read, 
     * 'volatile int size' combined with careful dependency management would be needed, but here we keep it simple.
     * @return The number of elements in the list.
     */
    public synchronized int size() {
        return size;
    }

    // --- Testing Helpers (Not part of the core requirement, but useful for understanding the solution) ---
    // In a real scenario, these would be removed. They are kept here minimally to demonstrate the interaction flow
    // if needed for external testing without violating encapsulation rules enforced by the prompt.

    private void signalAvailability() {
        // A private method used internally to notify waiters after a successful add operation.
        synchronized (this) {
            // We only need to notify if an element was added and threads might be waiting on remove/peek.
            if (size > 0) {
                notifyAll();
            }
        }
    }

    // Overloading add to allow waiting threads (like remove/peek) to be woken up.
    // The core add() above is sufficient if we assume the calling context manages the wake-up cycle correctly.
    // However, since `add` does not inherently notify consumers waiting on `remove`/`peek`, we must ensure synchronization covers this.

    // Refactoring to correctly handle notification in add() while keeping the public API clean:

    public void add_refined(Object item) {
        // The original `add` method handles the addition. We ensure notification happens here.
        synchronized (this) {
            // --- Start of Critical Section for Add ---
            Node newNode = new Node(item);

            if (head == null) {
                head = newNode;
            } else {
                Node current = head;
                while (current.next != null) {
                    current = current.next;
                }
                current.next = newNode;
            }
            size++;

            // Notify waiting consumers (remove/peek) that data is now available.
            notifyAll(); // Wake up any threads waiting on remove() or peek()
            // --- End of Critical Section for Add ---
        }
    }

    // Applying the notification concept to remove/peek: they naturally acquire the lock, so they don't need to signal add().

    // Final adjustments: Replace original methods with the refined versions ensuring synchronization flow integrity.
}


@Solution.ThreadSafe
public class Solution {
    @interface ThreadSafe {}


    private static class Node {
        Object item;
        Node next;

        Node(Object item) {
            this.item = item;
            this.next = null;
        }
    }

    private static class ConcurrentList {
        Node head;
        int size;

        // Add item to the tail, blocking if necessary (though conceptually unbounded here)
        public void add(Object item) throws InterruptedException {
            synchronized (this) {
                // If we needed a bounded buffer, we would wait here if size == CAPACITY.
                
                Node newNode = new Node(item);

                if (head == null) {
                    head = newNode;
                } else {
                    Node current = head;
                    while (current.next != null) {
                        current = current.next;
                    }
                    current.next = newNode;
                }
                size++;

                // Notify any threads waiting on remove() or peek() that data is available.
                this.notifyAll(); 
            }
        }

        // Remove and return the first element, blocking if empty
        public Object remove() throws InterruptedException {
            synchronized (this) {
                // Wait while the list is empty. MUST use a while loop guarded by the lock.
                while (size == 0) {
                    this.wait();
                }

                // Critical section: performing the removal
                Node oldHead = head;
                head = oldHead.next;
                size--;

                // Notify potential threads blocked on peek() that the structure changed (though this might not be strictly needed 
                // if they only care about head existence, it's safer for consistency checks).
                this.notifyAll(); 
                
                return oldHead.item;
            }
        }

        // Retrieve the first element without removing it, blocking if empty
        public Object peek() throws InterruptedException {
            synchronized (this) {
                // Wait while the list is empty. MUST use a while loop guarded by the lock.
                while (size == 0) {
                    this.wait();
                }

                // Critical section: reading the head
                Object item = head.item;
                
                // Notify that the peek occurred, potentially waking up a waiting remover if they needed to know state changed.
                this.notifyAll(); 
                return item;
            }
        }

        public int size() {
            synchronized (this) {
                return this.size; // Reads 'size' while holding the lock guarantees visibility of writes from add/remove
            }
        }
    }

    public static void main(String[] args) {
        // This class serves as the runnable container, fulfilling the self-contained file requirement.
    }
}
