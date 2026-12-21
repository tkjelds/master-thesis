@ConcurrentDeque.ThreadSafe
public class ConcurrentDeque {
    @interface ThreadSafe {}


    private static final int DEFAULT_CAPACITY = 10;

    static class DequeNode {
        DequeNode next;
        DequeNode prev;
        Object item;

        DequeNode(Object item) {
            this.item = item;
        }
    }

    private DequeNode head; // Points to the first element in the deque (the logical front)
    private DequeNode tail; // Points to the last element in the deque (the logical end)
    private int size;
    private final int capacity;

    /**
     * Constructs a deque with the default initial capacity.
     */
    public ConcurrentDeque() {
        this(DEFAULT_CAPACITY);
    }

    /**
     * Constructs a deque with the specified capacity. If CAPACITY is less than or equal to 0,
     * it throws a bound exception.
     * @param capacity The maximum number of elements supported by the deque.
     */
    public ConcurrentDeque(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive.");
        }
        this.capacity = capacity;
        this.head = null;
        this.tail = null;
        this.size = 0;
    }

    /**
     * Returns the current number of items in this deque.
     * @return The current size of the deque.
     */
    public int size() {
        // Reading 'size' is usually atomic if it's an integer read, but to ensure visibility
        // across threads operating on the structure, we synchronize on the object instance.
        synchronized (this) {
            return size;
        }
    }

    /**
     * Succeeds in insertion by adding the specified element at the front of this deque.
     * If the deque is full, the current thread waits until space becomes available.
     * @param item The element to add.
     * @throws InterruptedException If the waiting thread is interrupted.
     */
    public void addFirst(Object item) throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait while the deque is full, if bounded
                while (size == capacity) {
                    wait();
                }

                // Insert at the head (front)
                DequeNode newNode = new DequeNode(item);
                if (head == null) {
                    // Deque was empty
                    head = newNode;
                    tail = newNode;
                } else {
                    // Insert new node before head
                    newNode.next = head;
                    head.prev = newNode;
                    head = newNode;
                }
                size++;
                // Notify waiting threads (those trying to remove/poll) that space is available
                notifyAll();
            }
        }
    }

    /**
     * Succeeds in insertion by adding the specified element at the end of this deque.
     * If the deque is full, the current thread waits until space becomes available.
     * @param item The element to add.
     * @throws InterruptedException If the waiting thread is interrupted.
     */
    public void addLast(Object item) throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait while the deque is full, if bounded
                while (size == capacity) {
                    wait();
                }

                // Insert at the tail (end)
                DequeNode newNode = new DequeNode(item);
                if (tail == null) {
                    // Deque was empty
                    head = newNode;
                    tail = newNode;
                } else {
                    // Insert new node after tail
                    newNode.prev = tail;
                    tail.next = newNode;
                    tail = newNode;
                }
                size++;
                // Notify waiting threads (those trying to remove/poll) that space is available
                notifyAll();
            }
        }
    }

    /**
     * Retrieves and removes the first element of this deque if it is present.
     * If the deque is empty, the current thread waits until an element becomes available.
     * @return The head of the deque.
     * @throws InterruptedException If the waiting thread is interrupted while waiting for an element.
     */
    public Object pollFirst() throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait while the deque is empty
                while (size == 0) {
                    wait();
                }

                // Remove from the head (front)
                DequeNode oldHead = head;
                Object item = oldHead.item;

                head = oldHead.next;
                if (head != null) {
                    head.prev = null;
                } else {
                    // Deque becomes empty
                    tail = null;
                }
                oldHead.next = null;
                size--;

                // Notify waiting threads (those trying to add/addFirst) that space is available
                notifyAll();
                return item; // Successful removal
            }
        }
    }

    /**
     * Retrieves and removes the last element of this deque if it is present.
     * If the deque is empty, the current thread waits until an element becomes available.
     * @return The tail of the deque.
     * @throws InterruptedException If the waiting thread is interrupted while waiting for an element.
     */
    public Object pollLast() throws InterruptedException {
        while (true) {
            synchronized (this) {
                // Wait while the deque is empty
                while (size == 0) {
                    wait();
                }

                // Remove from the tail (end)
                DequeNode oldTail = tail;
                Object item = oldTail.item;

                tail = oldTail.prev;
                if (tail != null) {
                    tail.next = tail; // Fix: Tail is the new end, so its next must be nullified if we used a circular structure, but here tail is the previous node.
                    // Correct fix for singly-linked list removal from tail:
                    tail.next = null; 
                } else {
                    // Deque becomes empty
                    head = null;
                }
                oldTail.prev = null; // Isolate the removed node

                size--;

                // Notify waiting threads (those trying to add/addFirst) that space is available
                notifyAll();
                return item; // Successful removal
            }
        }
    }

    /**
     * Retrieves, but does not remove, the first element of this deque.
     * If the deque is empty, returns null immediately (non-blocking).
     * @return The first element, or null if the deque is empty.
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
     * Retrieves, but does not remove, the last element of this deque.
     * If the deque is empty, returns null immediately (non-blocking).
     * @return The last element, or null if the deque is empty.
     */
    public Object peekLast() {
        synchronized (this) {
            if (size == 0) {
                return null;
            }
            return tail.item;
        }
    }

    // Helper class definition required to satisfy the constraint of self-contained file,
    // although in a real scenario, this might be private inner class.

}
