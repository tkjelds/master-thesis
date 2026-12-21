@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}


    // Single monitor guarding only O(1) bookkeeping (indices and counters).
    // Element values are written and read outside this monitor; their visibility
    // is established by the ready[] flags, which are published and consumed
    // under the monitor.
    private final Object lock = new Object();

    private final int capacity;
    private final Object[] buf;
    private final boolean[] ready;

    // Guarded by lock.
    private int head;   // index of current front slot
    private int tail;   // index one past the current back slot
    private int size;   // slots reserved by pushes and not yet released by pops
    private int count;  // fully published elements not yet claimed by pops

    /*
     * Policy:
     *  - putFirst/putLast block while the deque is full (size == capacity).
     *  - takeFirst/takeLast block while the deque is empty or the end slot's
     *    element is still being written by a concurrent push.
     *  - offerFirst/offerLast return false immediately if full.
     *  - pollFirst/pollLast return null immediately if empty or the end element
     *    is not yet published.
     *  - Null elements are rejected with NullPointerException.
     *  - Blocking methods throw InterruptedException if interrupted while waiting.
     */
    public ConcurrentDeque(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.buf = new Object[capacity];
        this.ready = new boolean[capacity];
        this.head = 0;
        this.tail = 0;
        this.size = 0;
        this.count = 0;
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        synchronized (lock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (lock) {
            return count == 0;
        }
    }

    // ---------- blocking insertion ----------

    public void putFirst(E e) throws InterruptedException {
        checkNotNull(e);
        int idx;
        synchronized (lock) {
            while (size == capacity) {
                lock.wait();
            }
            idx = reserveFrontLocked();
        }
        buf[idx] = e;
        publish(idx);
    }

    public void putLast(E e) throws InterruptedException {
        checkNotNull(e);
        int idx;
        synchronized (lock) {
            while (size == capacity) {
                lock.wait();
            }
            idx = reserveBackLocked();
        }
        buf[idx] = e;
        publish(idx);
    }

    // ---------- non-blocking insertion ----------

    public boolean offerFirst(E e) {
        checkNotNull(e);
        int idx;
        synchronized (lock) {
            if (size == capacity) {
                return false;
            }
            idx = reserveFrontLocked();
        }
        buf[idx] = e;
        publish(idx);
        return true;
    }

    public boolean offerLast(E e) {
        checkNotNull(e);
        int idx;
        synchronized (lock) {
            if (size == capacity) {
                return false;
            }
            idx = reserveBackLocked();
        }
        buf[idx] = e;
        publish(idx);
        return true;
    }

    // ---------- blocking removal ----------

    public E takeFirst() throws InterruptedException {
        int idx;
        synchronized (lock) {
            while (count == 0 || !ready[head]) {
                lock.wait();
            }
            idx = claimFrontLocked();
        }
        return consume(idx);
    }

    public E takeLast() throws InterruptedException {
        int idx;
        synchronized (lock) {
            while (count == 0 || !ready[(tail - 1 + capacity) % capacity]) {
                lock.wait();
            }
            idx = claimBackLocked();
        }
        return consume(idx);
    }

    // ---------- non-blocking removal ----------

    public E pollFirst() {
        int idx;
        synchronized (lock) {
            if (count == 0 || !ready[head]) {
                return null;
            }
            idx = claimFrontLocked();
        }
        return consume(idx);
    }

    public E pollLast() {
        int idx;
        synchronized (lock) {
            int last = (tail - 1 + capacity) % capacity;
            if (count == 0 || !ready[last]) {
                return null;
            }
            idx = claimBackLocked();
        }
        return consume(idx);
    }

    // ---------- internal helpers ----------

    // Must be called while holding lock.
    private int reserveFrontLocked() {
        head = (head - 1 + capacity) % capacity;
        size++;
        return head;
    }

    // Must be called while holding lock.
    private int reserveBackLocked() {
        int idx = tail;
        tail = (tail + 1) % capacity;
        size++;
        return idx;
    }

    // Must be called while holding lock and after verifying count > 0 and readiness.
    private int claimFrontLocked() {
        int idx = head;
        head = (head + 1) % capacity;
        count--;
        return idx;
    }

    // Must be called while holding lock and after verifying count > 0 and readiness.
    private int claimBackLocked() {
        tail = (tail - 1 + capacity) % capacity;
        count--;
        return tail;
    }

    private void publish(int idx) {
        synchronized (lock) {
            ready[idx] = true;
            count++;
            lock.notifyAll();
        }
    }

    private E consume(int idx) {
        @SuppressWarnings("unchecked")
        E value = (E) buf[idx];
        buf[idx] = null;
        synchronized (lock) {
            ready[idx] = false;
            size--;
            lock.notifyAll();
        }
        return value;
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }
}
