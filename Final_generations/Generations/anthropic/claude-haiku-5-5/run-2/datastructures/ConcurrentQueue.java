@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<E> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final int capacity;

    // Head lock protects 'head' and the removal of items from the front.
    private final Object headLock = new Object();
    private Node<E> head;

    // Tail lock protects 'tail' and the linking of new nodes at the back.
    private final Object tailLock = new Object();
    private Node<E> tail;

    // State monitor protects the counters below and is the single monitor
    // on which all blocked callers wait. It is only ever held briefly and
    // never while acquiring headLock or tailLock, so lock ordering is safe.
    private final Object stateLock = new Object();
    // Number of slots in use: linked elements not yet removed plus in-flight enqueues.
    private int slots;
    // Number of linked elements not yet claimed by a dequeuer.
    private int items;

    /**
     * Creates an unbounded queue.
     */
    public ConcurrentQueue() {
        this(Integer.MAX_VALUE);
    }

    /**
     * Creates a queue with the given capacity.
     *
     * @throws IllegalArgumentException if capacity is not positive
     */
    public ConcurrentQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        Node<E> dummy = new Node<E>(null);
        this.head = dummy;
        this.tail = dummy;
    }

    /**
     * Non-blocking insert. Returns false immediately if the queue is full.
     *
     * @throws NullPointerException if e is null
     */
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (stateLock) {
            if (slots == capacity) {
                return false;
            }
            slots++;
        }
        link(e);
        return true;
    }

    /**
     * Blocking insert. Waits while the queue is full.
     *
     * @throws NullPointerException if e is null
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public void put(E e) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (stateLock) {
            while (slots == capacity) {
                stateLock.wait();
            }
            slots++;
        }
        link(e);
    }

    /**
     * Non-blocking removal. Returns null immediately if the queue is empty.
     */
    public E poll() {
        synchronized (stateLock) {
            if (items == 0) {
                return null;
            }
            items--;
        }
        return removeClaimed();
    }

    /**
     * Blocking removal. Waits while the queue is empty.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public E take() throws InterruptedException {
        synchronized (stateLock) {
            while (items == 0) {
                stateLock.wait();
            }
            items--;
        }
        return removeClaimed();
    }

    /**
     * Returns the number of elements currently available to be removed.
     */
    public int size() {
        synchronized (stateLock) {
            return items;
        }
    }

    /**
     * Returns true if no elements are currently available to be removed.
     */
    public boolean isEmpty() {
        synchronized (stateLock) {
            return items == 0;
        }
    }

    /**
     * Returns the maximum number of elements the queue can hold.
     */
    public int capacity() {
        return capacity;
    }

    // Appends e to the back of the list. The caller has already reserved a slot.
    private void link(E e) {
        Node<E> node = new Node<E>(e);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
        synchronized (stateLock) {
            items++;
            stateLock.notifyAll();
        }
    }

    // Removes the front element. The caller has already claimed one item,
    // so a linked successor of head is guaranteed to exist.
    private E removeClaimed() {
        E result;
        synchronized (headLock) {
            Node<E> first = head.next;
            result = first.item;
            first.item = null;
            head = first;
        }
        synchronized (stateLock) {
            slots--;
            stateLock.notifyAll();
        }
        return result;
    }
}
