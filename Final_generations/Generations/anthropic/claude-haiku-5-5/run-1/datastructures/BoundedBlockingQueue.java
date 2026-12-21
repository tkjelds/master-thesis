@BoundedBlockingQueue.ThreadSafe
public final class BoundedBlockingQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T item;
        Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final int capacity;

    // Two-lock design: producers serialize on putLock (guards tail),
    // consumers serialize on takeLock (guards head). They only meet on the
    // element count, which is protected by a short-lived countLock.
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    private Node<T> head; // guarded by takeLock, sentinel node
    private Node<T> tail; // guarded by putLock
    private int count;    // guarded by countLock

    /**
     * Creates a bounded blocking FIFO queue.
     * Policy: put() blocks while full, take() blocks while empty,
     * offer()/poll() never block and report failure instead.
     */
    public BoundedBlockingQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.head = new Node<>(null);
        this.tail = head;
        this.count = 0;
    }

    /** Blocks until space is available, then inserts item. */
    public void put(T item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int c;
        synchronized (putLock) {
            while (readCount() == capacity) {
                putLock.wait();
            }
            enqueueLocked(item);
            c = incrementCount();
            if (c < capacity) {
                putLock.notifyAll(); // still room: wake other producers
            }
        }
        if (c == 1) {
            notifyTakers(); // queue was empty before this insertion
        }
    }

    /** Inserts item if space is immediately available; never blocks. */
    public boolean offer(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int c;
        synchronized (putLock) {
            if (readCount() == capacity) {
                return false;
            }
            enqueueLocked(item);
            c = incrementCount();
            if (c < capacity) {
                putLock.notifyAll();
            }
        }
        if (c == 1) {
            notifyTakers();
        }
        return true;
    }

    /** Blocks until an element is available, then removes and returns the head. */
    public T take() throws InterruptedException {
        T item;
        int c;
        synchronized (takeLock) {
            while (readCount() == 0) {
                takeLock.wait();
            }
            item = dequeueLocked();
            c = decrementCount();
            if (c > 0) {
                takeLock.notifyAll(); // still elements: wake other consumers
            }
        }
        if (c == capacity - 1) {
            notifyPutters(); // queue was full before this removal
        }
        return item;
    }

    /** Removes and returns the head if immediately available; otherwise returns null. */
    public T poll() {
        T item;
        int c;
        synchronized (takeLock) {
            if (readCount() == 0) {
                return null;
            }
            item = dequeueLocked();
            c = decrementCount();
            if (c > 0) {
                takeLock.notifyAll();
            }
        }
        if (c == capacity - 1) {
            notifyPutters();
        }
        return item;
    }

    /** Returns the current number of elements (a snapshot of the count). */
    public int size() {
        return readCount();
    }

    public boolean isEmpty() {
        return readCount() == 0;
    }

    public boolean isFull() {
        return readCount() == capacity;
    }

    public int capacity() {
        return capacity;
    }

    // ---- internal helpers; each called only while holding the indicated lock ----

    // requires putLock
    private void enqueueLocked(T item) {
        Node<T> node = new Node<>(item);
        tail.next = node;
        tail = node;
    }

    // requires takeLock; queue must be non-empty
    private T dequeueLocked() {
        Node<T> first = head.next;
        T item = first.item;
        first.item = null;
        head = first;
        return item;
    }

    private int readCount() {
        synchronized (countLock) {
            return count;
        }
    }

    private int incrementCount() {
        synchronized (countLock) {
            count++;
            return count;
        }
    }

    private int decrementCount() {
        synchronized (countLock) {
            count--;
            return count;
        }
    }

    private void notifyTakers() {
        synchronized (takeLock) {
            takeLock.notifyAll();
        }
    }

    private void notifyPutters() {
        synchronized (putLock) {
            putLock.notifyAll();
        }
    }
}
