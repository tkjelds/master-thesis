@DelayQueue.ThreadSafe
public final class DelayQueue<E> {
    @interface ThreadSafe {}


    private static final long NANOS_PER_MILLI = 1_000_000L;
    // Clamp so that deadline arithmetic stays well inside the signed-difference range.
    private static final long MAX_DELAY_MILLIS = (Long.MAX_VALUE / 4L) / NANOS_PER_MILLI;

    private static final class Entry<E> {
        final E item;
        final long deadline;   // System.nanoTime() value when the element becomes available
        final long seq;        // insertion sequence number, for FIFO order among equal deadlines

        Entry(E item, long deadline, long seq) {
            this.item = item;
            this.deadline = deadline;
            this.seq = seq;
        }
    }

    // The monitor guarding all state below. All access happens inside synchronized (lock) blocks.
    private final Object lock = new Object();

    // Binary min-heap ordered by (deadline, seq). Guarded by lock.
    @SuppressWarnings("unchecked")
    private Entry<E>[] heap = (Entry<E>[]) new Entry[16];
    private int size;
    private long nextSeq;

    /*
     * Policy:
     * - The queue is unbounded, so put never blocks.
     * - put rejects null elements (NullPointerException) and negative delays (IllegalArgumentException).
     * - An element becomes available once its delay has elapsed; elements with equal deadlines
     *   are returned in insertion order.
     * - take blocks until the earliest element has expired (or the thread is interrupted).
     * - poll returns an expired head immediately, or null.
     * - poll(timeoutMillis) waits at most timeoutMillis for an element to expire; returns null on timeout.
     * - peek returns the earliest-deadline element regardless of expiry, or null if empty.
     * - size and isEmpty count all pending elements, expired or not.
     */

    public DelayQueue() {
    }

    public void put(E element, long delayMillis) {
        if (element == null) {
            throw new NullPointerException("element must not be null");
        }
        if (delayMillis < 0) {
            throw new IllegalArgumentException("delayMillis must be non-negative");
        }
        long delay = Math.min(delayMillis, MAX_DELAY_MILLIS);
        synchronized (lock) {
            long deadline = System.nanoTime() + delay * NANOS_PER_MILLI;
            Entry<E> entry = new Entry<E>(element, deadline, nextSeq++);
            if (size == heap.length) {
                grow();
            }
            heap[size] = entry;
            siftUp(size);
            size++;
            lock.notifyAll();
        }
    }

    public E take() throws InterruptedException {
        synchronized (lock) {
            while (true) {
                if (size == 0) {
                    lock.wait();
                    continue;
                }
                long remaining = heap[0].deadline - System.nanoTime();
                if (remaining <= 0) {
                    return removeHead();
                }
                waitNanos(remaining);
            }
        }
    }

    public E poll() {
        synchronized (lock) {
            if (size > 0 && heap[0].deadline - System.nanoTime() <= 0) {
                return removeHead();
            }
            return null;
        }
    }

    public E poll(long timeoutMillis) throws InterruptedException {
        if (timeoutMillis < 0) {
            throw new IllegalArgumentException("timeoutMillis must be non-negative");
        }
        long timeout = Math.min(timeoutMillis, MAX_DELAY_MILLIS);
        synchronized (lock) {
            long end = System.nanoTime() + timeout * NANOS_PER_MILLI;
            while (true) {
                long now = System.nanoTime();
                if (size > 0 && heap[0].deadline - now <= 0) {
                    return removeHead();
                }
                long budget = end - now;
                if (budget <= 0) {
                    return null;
                }
                long wait = budget;
                if (size > 0) {
                    long untilHead = heap[0].deadline - now;
                    if (untilHead < wait) {
                        wait = untilHead;
                    }
                }
                waitNanos(wait);
            }
        }
    }

    public E peek() {
        synchronized (lock) {
            return size == 0 ? null : heap[0].item;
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

    // Must be called while holding lock. nanos must be > 0.
    private void waitNanos(long nanos) throws InterruptedException {
        long ms = nanos / NANOS_PER_MILLI;
        int ns = (int) (nanos % NANOS_PER_MILLI);
        // nanos > 0 guarantees (ms, ns) is not (0, 0), so this never waits forever.
        lock.wait(ms, ns);
    }

    // Must be called while holding lock and size > 0.
    private E removeHead() {
        Entry<E> top = heap[0];
        size--;
        heap[0] = heap[size];
        heap[size] = null;
        if (size > 0) {
            siftDown(0);
        }
        return top.item;
    }

    // Must be called while holding lock.
    private void grow() {
        Entry<E>[] bigger = newArray(heap.length * 2);
        System.arraycopy(heap, 0, bigger, 0, size);
        heap = bigger;
    }

    @SuppressWarnings("unchecked")
    private static <E> Entry<E>[] newArray(int n) {
        return (Entry<E>[]) new Entry[n];
    }

    // Returns true if a should be ordered before b. Uses signed difference to be safe under nanoTime wraparound.
    private static boolean before(Entry<?> a, Entry<?> b) {
        long d = a.deadline - b.deadline;
        if (d != 0) {
            return d < 0;
        }
        return a.seq < b.seq;
    }

    private void siftUp(int i) {
        Entry<E> x = heap[i];
        while (i > 0) {
            int parent = (i - 1) >>> 1;
            Entry<E> p = heap[parent];
            if (!before(x, p)) {
                break;
            }
            heap[i] = p;
            i = parent;
        }
        heap[i] = x;
    }

    private void siftDown(int i) {
        Entry<E> x = heap[i];
        int half = size >>> 1;
        while (i < half) {
            int child = (i << 1) + 1;
            Entry<E> c = heap[child];
            int right = child + 1;
            if (right < size && before(heap[right], c)) {
                child = right;
                c = heap[right];
            }
            if (!before(c, x)) {
                break;
            }
            heap[i] = c;
            i = child;
        }
        heap[i] = x;
    }
}
