@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final int capacity;

    // Two-lock design: putters contend only on tailLock, takers only on headLock.
    // stateLock guards 'size' and is the monitor used for wait/notifyAll
    // (producers wait for space, consumers wait for items).
    // Lock ordering (never violated): headLock -> stateLock, tailLock -> stateLock.
    // No code path acquires headLock while holding tailLock or vice versa.
    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object stateLock = new Object();

    // Sentinel head; head.next is the first real element.
    private Node<T> head;
    private Node<T> tail;

    // Guarded by stateLock.
    private int size;

    public ConcurrentQueue() {
        this(Integer.MAX_VALUE);
    }

    public ConcurrentQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        Node<T> sentinel = new Node<T>(null);
        this.head = sentinel;
        this.tail = sentinel;
    }

    /**
     * Blocking insert. Waits while the queue is full.
     * Throws NullPointerException for null elements and InterruptedException if interrupted
     * while waiting (the queue is left unchanged in that case).
     */
    public void put(T item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (tailLock) {
            synchronized (stateLock) {
                while (size == capacity) {
                    stateLock.wait();
                }
                Node<T> node = new Node<T>(item);
                tail.next = node;
                tail = node;
                size++;
                stateLock.notifyAll();
            }
        }
    }

    /**
     * Non-blocking insert. Returns true if the element was added, false if the queue is full.
     * Throws NullPointerException for null elements.
     */
    public boolean offer(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (tailLock) {
            synchronized (stateLock) {
                if (size == capacity) {
                    return false;
                }
                Node<T> node = new Node<T>(item);
                tail.next = node;
                tail = node;
                size++;
                stateLock.notifyAll();
                return true;
            }
        }
    }

    /**
     * Blocking removal. Waits while the queue is empty.
     * Throws InterruptedException if interrupted while waiting (the queue is left unchanged).
     */
    public T take() throws InterruptedException {
        synchronized (headLock) {
            synchronized (stateLock) {
                while (size == 0) {
                    stateLock.wait();
                }
                Node<T> first = head.next;
                T item = first.item;
                first.item = null;
                head = first;
                size--;
                stateLock.notifyAll();
                return item;
            }
        }
    }

    /**
     * Non-blocking removal. Returns null if the queue is empty.
     */
    public T poll() {
        synchronized (headLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    return null;
                }
                Node<T> first = head.next;
                T item = first.item;
                first.item = null;
                head = first;
                size--;
                stateLock.notifyAll();
                return item;
            }
        }
    }

    /**
     * Returns the head element without removing it, or null if the queue is empty.
     */
    public T peek() {
        synchronized (headLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    return null;
                }
                return head.next.item;
            }
        }
    }

    /**
     * Returns the current number of elements (a consistent snapshot).
     */
    public int size() {
        synchronized (stateLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        synchronized (stateLock) {
            return size == 0;
        }
    }

    public boolean isFull() {
        synchronized (stateLock) {
            return size == capacity;
        }
    }

    public int capacity() {
        return capacity;
    }
}
