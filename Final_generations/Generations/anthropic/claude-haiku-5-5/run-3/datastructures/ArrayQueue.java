@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}


    private static final Object EMPTY = new Object();

    private final Object[] items;
    private final boolean[] ready;
    private final int capacity;

    // Monitors. Lock ordering: putLock -> countLock, takeLock -> countLock.
    // countLock is innermost and never used to wait, and no other lock is
    // acquired while it is held.
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    private int tail;       // guarded by putLock
    private int head;       // guarded by takeLock
    private int reserved;   // guarded by countLock: slots claimed by producers and not yet consumed
    private int published;  // guarded by countLock: slots whose elements are visible to consumers

    /**
     * Creates a bounded FIFO queue with the given capacity.
     * Policy: put() blocks while full, take() blocks while empty,
     * offer() returns false when full, poll() returns null when empty.
     * Null elements are rejected with NullPointerException.
     * put() and take() throw InterruptedException if interrupted while waiting;
     * in that case the queue is left unchanged.
     */
    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.items = new Object[capacity];
        this.ready = new boolean[capacity];
        this.tail = 0;
        this.head = 0;
    }

    /** Blocks until space is available, then appends e. */
    public void put(E e) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int idx = -1;
        synchronized (putLock) {
            while (true) {
                boolean got = false;
                synchronized (countLock) {
                    if (reserved < capacity) {
                        reserved++;
                        idx = tail;
                        tail = next(tail);
                        got = true;
                    }
                }
                if (got) {
                    break;
                }
                putLock.wait();
            }
        }
        publish(idx, e);
    }

    /** Appends e if space is available; returns false immediately otherwise. */
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        int idx = -1;
        synchronized (putLock) {
            synchronized (countLock) {
                if (reserved < capacity) {
                    reserved++;
                    idx = tail;
                    tail = next(tail);
                }
            }
        }
        if (idx < 0) {
            return false;
        }
        publish(idx, e);
        return true;
    }

    /** Blocks until an element is available, then removes and returns the head. */
    @SuppressWarnings("unchecked")
    public E take() throws InterruptedException {
        Object v;
        synchronized (takeLock) {
            while ((v = removeHeadLocked()) == EMPTY) {
                takeLock.wait();
            }
        }
        afterRemove();
        return (E) v;
    }

    /** Removes and returns the head if one is available; returns null otherwise. */
    @SuppressWarnings("unchecked")
    public E poll() {
        Object v;
        synchronized (takeLock) {
            v = removeHeadLocked();
        }
        if (v == EMPTY) {
            return null;
        }
        afterRemove();
        return (E) v;
    }

    /** Number of elements currently available to consumers. */
    public int size() {
        synchronized (countLock) {
            return published;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** True when every slot is claimed by a producer or holds an unconsumed element. */
    public boolean isFull() {
        synchronized (countLock) {
            return reserved == capacity;
        }
    }

    public int capacity() {
        return capacity;
    }

    // Writes the element into the slot owned by this producer, then publishes it.
    private void publish(int idx, Object e) {
        items[idx] = e;
        synchronized (countLock) {
            ready[idx] = true;
            published++;
        }
        synchronized (takeLock) {
            takeLock.notifyAll();
        }
    }

    // Must be called while holding takeLock. Returns EMPTY if head is not yet published.
    private Object removeHeadLocked() {
        synchronized (countLock) {
            if (!ready[head]) {
                return EMPTY;
            }
            int idx = head;
            Object v = items[idx];
            items[idx] = null;
            ready[idx] = false;
            published--;
            reserved--;
            head = next(head);
            return v;
        }
    }

    // Wakes producers waiting for space. Called after releasing takeLock.
    private void afterRemove() {
        synchronized (putLock) {
            putLock.notifyAll();
        }
    }

    private int next(int i) {
        int n = i + 1;
        return (n == capacity) ? 0 : n;
    }
}
