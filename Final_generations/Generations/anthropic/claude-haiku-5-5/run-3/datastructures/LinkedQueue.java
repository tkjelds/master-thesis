@LinkedQueue.ThreadSafe
public class LinkedQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        private T value;
        private volatile Node<T> next;

        private Node(T value) {
            this.value = value;
        }
    }

    // Two-lock design: enqueuers only touch the tail, dequeuers only touch the head.
    // A separate size monitor holds a count of items that are linked and not yet
    // claimed by a dequeuer. Claiming happens under sizeLock first, so a claimed
    // item is guaranteed to be linked and removable under headLock. No thread ever
    // holds two of these locks at the same time, so lock-ordering deadlock is impossible.
    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object sizeLock = new Object();

    private Node<T> head; // guarded by headLock (sentinel node)
    private Node<T> tail; // guarded by tailLock
    private int size;     // guarded by sizeLock; number of linked, unclaimed items

    /**
     * Creates an empty unbounded queue.
     */
    public LinkedQueue() {
        Node<T> sentinel = new Node<>(null);
        this.head = sentinel;
        this.tail = sentinel;
        this.size = 0;
    }

    /**
     * Appends an item to the tail of the queue. Never blocks because the queue
     * is unbounded. Null items are rejected.
     *
     * @throws NullPointerException if item is null
     */
    public void enqueue(T item) {
        if (item == null) {
            throw new NullPointerException("null items are not permitted");
        }
        Node<T> node = new Node<>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
        synchronized (sizeLock) {
            size++;
            sizeLock.notifyAll();
        }
    }

    /**
     * Removes and returns the item at the head of the queue, blocking while the
     * queue is empty. Blocking ends when an item becomes available or the calling
     * thread is interrupted, in which case InterruptedException is thrown and no
     * item is removed.
     *
     * @return the head item (never null)
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public T take() throws InterruptedException {
        synchronized (sizeLock) {
            while (size == 0) {
                sizeLock.wait();
            }
            size--;
        }
        return removeClaimedHead();
    }

    /**
     * Removes and returns the item at the head of the queue without blocking.
     *
     * @return the head item, or null if the queue is currently empty
     */
    public T poll() {
        synchronized (sizeLock) {
            if (size == 0) {
                return null;
            }
            size--;
        }
        return removeClaimedHead();
    }

    /**
     * Returns the head item without removing it, or null if the queue is empty.
     */
    public T peek() {
        synchronized (headLock) {
            Node<T> first = head.next;
            return (first == null) ? null : first.value;
        }
    }

    /**
     * Returns the number of items currently available to be removed.
     */
    public int size() {
        synchronized (sizeLock) {
            return size;
        }
    }

    /**
     * Returns true if no items are currently available to be removed.
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    // Must only be called after the caller has claimed one item via sizeLock.
    private T removeClaimedHead() {
        synchronized (headLock) {
            Node<T> first = head.next;
            if (first == null) {
                throw new IllegalStateException("claimed item missing from queue");
            }
            head = first;
            T value = first.value;
            first.value = null;
            return value;
        }
    }
}
