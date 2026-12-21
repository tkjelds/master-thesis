@LinkedQueue.ThreadSafe
public class LinkedQueue<E> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    // Two-lock design: enqueuers and dequeuers contend on different locks.
    // Lock order: tailLock -> countLock and headLock -> countLock. countLock is
    // always innermost and never acquires another lock, so no deadlock cycle exists.
    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object countLock = new Object();

    // Guarded by headLock. head is a sentinel; its item is always null.
    private Node<E> head;
    // Guarded by tailLock.
    private Node<E> tail;
    // Guarded by countLock.
    private int count;

    /**
     * Creates an empty queue. The queue is unbounded: enqueue never blocks.
     */
    public LinkedQueue() {
        Node<E> sentinel = new Node<>(null);
        head = sentinel;
        tail = sentinel;
        count = 0;
    }

    /**
     * Appends an element to the tail of the queue. Never blocks.
     *
     * @throws NullPointerException if item is null
     */
    public void enqueue(E item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<E> node = new Node<>(item);
        synchronized (tailLock) {
            // Volatile write publishes item and node to dequeuers.
            tail.next = node;
            tail = node;
            synchronized (countLock) {
                count++;
            }
        }
        // Taking headLock before notifying guarantees no lost wakeup: a dequeuer
        // checks head.next and enters wait() while holding headLock.
        synchronized (headLock) {
            headLock.notifyAll();
        }
    }

    /**
     * Removes and returns the head element, blocking while the queue is empty.
     * Policy: waits indefinitely until an element is available or the thread is interrupted.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public E dequeue() throws InterruptedException {
        synchronized (headLock) {
            while (head.next == null) {
                headLock.wait();
            }
            return removeHeadLocked();
        }
    }

    /**
     * Removes and returns the head element without blocking.
     *
     * @return the head element, or null if the queue is empty
     */
    public E poll() {
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            return removeHeadLocked();
        }
    }

    /**
     * Returns the head element without removing it, or null if empty.
     */
    public E peek() {
        synchronized (headLock) {
            Node<E> first = head.next;
            return (first == null) ? null : first.item;
        }
    }

    /**
     * Returns true if the queue currently contains no elements.
     */
    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    /**
     * Returns the number of elements currently in the queue.
     */
    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    // Must be called while holding headLock with head.next != null.
    private E removeHeadLocked() {
        Node<E> first = head.next;
        E item = first.item;
        first.item = null;
        head = first;
        synchronized (countLock) {
            count--;
        }
        return item;
    }
}
