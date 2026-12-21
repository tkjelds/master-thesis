@DelayQueue.ThreadSafe
public final class DelayQueue<E extends DelayQueue.Delayed> {
    @interface ThreadSafe {}


    /**
     * An element stored in the queue. An element becomes available for removal
     * once System.nanoTime() reaches (or passes) its expiration time.
     */
    public interface Delayed {
        /** Absolute expiration time in System.nanoTime() units. */
        long getExpirationNanos();
    }

    /** Convenience element that carries a value and a relative delay. */
    public static final class DelayedItem<T> implements Delayed {
        private final T value;
        private final long expirationNanos;

        public DelayedItem(T value, long delayNanos) {
            this.value = value;
            this.expirationNanos = System.nanoTime() + delayNanos;
        }

        public T getValue() {
            return value;
        }

        @Override
        public long getExpirationNanos() {
            return expirationNanos;
        }
    }

    private static final int INITIAL_CAPACITY = 16;

    // Single monitor guarding the binary heap ordered by expiration time.
    // Policy: put() never blocks (unbounded). take() and poll(timeout) block
    // while the queue is empty or the head has not yet expired. poll() and
    // peek() never block. Null elements are rejected with NullPointerException.
    private final Object lock = new Object();
    private Delayed[] heap = new Delayed[INITIAL_CAPACITY];
    private int size;

    public DelayQueue() {
    }

    /** Inserts an element; never blocks because the queue is unbounded. */
    public void put(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            if (size == heap.length) {
                Delayed[] bigger = new Delayed[heap.length * 2];
                System.arraycopy(heap, 0, bigger, 0, size);
                heap = bigger;
            }
            heap[size] = e;
            siftUp(size);
            size++;
            // Wake takers so they can re-evaluate the (possibly new) head.
            lock.notifyAll();
        }
    }

    /**
     * Blocks until an element has expired, then removes and returns the
     * element with the earliest expiration.
     */
    public E take() throws InterruptedException {
        synchronized (lock) {
            while (true) {
                if (size == 0) {
                    lock.wait();
                    continue;
                }
                long remaining = heap[0].getExpirationNanos() - System.nanoTime();
                if (remaining <= 0) {
                    return removeHead();
                }
                waitNanos(remaining);
            }
        }
    }

    /**
     * Blocks up to timeoutNanos for an expired element. Returns null if the
     * timeout elapses before any element becomes available.
     */
    public E poll(long timeoutNanos) throws InterruptedException {
        long deadline = System.nanoTime() + timeoutNanos;
        synchronized (lock) {
            while (true) {
                long now = System.nanoTime();
                long untilDeadline = deadline - now;
                if (size > 0) {
                    long remaining = heap[0].getExpirationNanos() - now;
                    if (remaining <= 0) {
                        return removeHead();
                    }
                    if (untilDeadline <= 0) {
                        return null;
                    }
                    waitNanos(Math.min(remaining, untilDeadline));
                } else {
                    if (untilDeadline <= 0) {
                        return null;
                    }
                    waitNanos(untilDeadline);
                }
            }
        }
    }

    /** Non-blocking: removes and returns the head if it has expired, else null. */
    public E poll() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            if (heap[0].getExpirationNanos() - System.nanoTime() <= 0) {
                return removeHead();
            }
            return null;
        }
    }

    /** Returns the head (earliest expiration), expired or not, without removing it. */
    public E peek() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            return castElement(heap[0]);
        }
    }

    /** Removes the first occurrence (by equals) of o, regardless of expiration. */
    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                if (o.equals(heap[i])) {
                    removeAt(i);
                    return true;
                }
            }
            return false;
        }
    }

    /** Returns true if o is present (by equals), regardless of expiration. */
    public boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                if (o.equals(heap[i])) {
                    return true;
                }
            }
            return false;
        }
    }

    public int size() {
        synchronized (lock) {
            return size;
        }
    }

    public boolean isEmpty() {
        synchronized (lock) {
            return size == 0;
        }
    }

    public void clear() {
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                heap[i] = null;
            }
            size = 0;
        }
    }

    // ---- Internal helpers: all must be called while holding lock. ----

    /** Waits on the lock for at most nanos (nanos must be > 0). */
    private void waitNanos(long nanos) throws InterruptedException {
        long ms = nanos / 1_000_000L;
        int ns = (int) (nanos % 1_000_000L);
        // nanos > 0 guarantees (ms, ns) is not (0, 0), which would wait forever.
        lock.wait(ms, ns);
    }

    @SuppressWarnings("unchecked")
    private E castElement(Delayed d) {
        return (E) d;
    }

    private E removeHead() {
        E result = castElement(heap[0]);
        removeAt(0);
        return result;
    }

    private void removeAt(int i) {
        size--;
        Delayed last = heap[size];
        heap[size] = null;
        if (i != size) {
            heap[i] = last;
            siftDown(i);
            if (heap[i] == last) {
                siftUp(i);
            }
        }
    }

    /** Compares expirations with wraparound-safe subtraction. */
    private static boolean before(Delayed a, Delayed b) {
        return a.getExpirationNanos() - b.getExpirationNanos() < 0;
    }

    private void siftUp(int k) {
        Delayed x = heap[k];
        while (k > 0) {
            int parent = (k - 1) >>> 1;
            Delayed p = heap[parent];
            if (!before(x, p)) {
                break;
            }
            heap[k] = p;
            k = parent;
        }
        heap[k] = x;
    }

    private void siftDown(int k) {
        Delayed x = heap[k];
        int half = size >>> 1;
        while (k < half) {
            int child = (k << 1) + 1;
            Delayed c = heap[child];
            int right = child + 1;
            if (right < size && before(heap[right], c)) {
                child = right;
                c = heap[child];
            }
            if (!before(c, x)) {
                break;
            }
            heap[k] = c;
            k = child;
        }
        heap[k] = x;
    }
}
