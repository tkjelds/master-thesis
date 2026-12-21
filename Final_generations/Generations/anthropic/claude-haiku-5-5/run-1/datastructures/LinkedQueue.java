@LinkedQueue.ThreadSafe
public final class LinkedQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    // Guards head pointer and removal of nodes (dequeue side).
    private final Object headLock = new Object();
    // Guards tail pointer and linking of nodes (enqueue side).
    private final Object tailLock = new Object();
    // Guards count and provides the wait/notify channel for blocking takers.
    private final Object stateLock = new Object();

    // Dummy head node; head.next is the first logical element. Guarded by headLock.
    private Node<T> head;
    // Last node. Guarded by tailLock.
    private Node<T> tail;
    // Number of linked elements not yet reserved by a dequeuer. Guarded by stateLock.
    private int count;

    /**
     * Creates an empty unbounded queue.
     */
    public LinkedQueue() {
        Node<T> dummy = new Node<>(null);
        this.head = dummy;
        this.tail = dummy;
        this.count = 0;
    }

    /**
     * Appends an element to the tail of the queue. Never blocks (the queue is unbounded).
     * Null elements are rejected.
     *
     * @throws NullPointerException if item is null
     */
    public void enqueue(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> node = new Node<>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
        // The node is linked before the count is published, so any dequeuer that
        // observes the incremented count (under stateLock) also sees the link.
        synchronized (stateLock) {
            count++;
            stateLock.notifyAll();
        }
    }

    /**
     * Removes and returns the head element, blocking while the queue is empty.
     * Policy: waiting consumers are released in response to enqueue operations;
     * an interrupt aborts the wait with InterruptedException.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public T dequeue() throws InterruptedException {
        synchronized (stateLock) {
            while (count == 0) {
                stateLock.wait();
            }
            count--;
        }
        return removeHead();
    }

    /**
     * Non-blocking removal. Returns the head element, or null if the queue is empty.
     */
    public T tryDequeue() {
        synchronized (stateLock) {
            if (count == 0) {
                return null;
            }
            count--;
        }
        return removeHead();
    }

    /**
     * Returns the number of elements currently available for removal.
     */
    public int size() {
        synchronized (stateLock) {
            return count;
        }
    }

    /**
     * Returns true if no elements are currently available for removal.
     */
    public boolean isEmpty() {
        synchronized (stateLock) {
            return count == 0;
        }
    }

    // Precondition: the caller has reserved one element by decrementing count.
    // That guarantees head.next is non-null and linked.
    private T removeHead() {
        synchronized (headLock) {
            Node<T> first = head.next;
            T item = first.item;
            first.item = null;
            head = first;
            return item;
        }
    }
}
