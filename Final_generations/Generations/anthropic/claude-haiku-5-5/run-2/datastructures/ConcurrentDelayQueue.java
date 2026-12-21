@ConcurrentDelayQueue.ThreadSafe
public class ConcurrentDelayQueue<E extends ConcurrentDelayQueue.Delayed> {
    @interface ThreadSafe {}


    /**
     * Elements stored in the queue must supply an absolute expiration time
     * expressed in the System.nanoTime() domain. An element is available once
     * System.nanoTime() >= expirationNanos(). Using an absolute value keeps the
     * heap ordering stable over time, since it does not change as time passes.
     */
    public interface Delayed {
        long expirationNanos();
    }

    private final Object lock = new Object();
    private Object[] heap = new Object[16];
    private int size;

    /*
     * Policy:
     *  - The queue is unbounded, so offer/put/add never block and never fail
     *    except for a null element, which throws NullPointerException.
     *  - poll() is non-blocking and returns null if the head is absent or not yet expired.
     *  - take() blocks until the head has expired or the thread is interrupted.
     *  - poll(timeoutNanos) blocks at most timeoutNanos and returns null on timeout.
     *  - peek() is non-blocking and returns the head regardless of expiration, or null if empty.
     *
     * All state is guarded by the single intrinsic monitor "lock". Every waiting
     * thread waits inside a while loop that re-checks the state after waking.
     */

    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (lock) {
            if (size == heap.length) {
                Object[] bigger = new Object[heap.length * 2];
                System.arraycopy(heap, 0, bigger, 0, size);
                heap = bigger;
            }
            heap[size] = e;
            siftUp(size);
            size++;
            lock.notifyAll();
            return true;
        }
    }

    public boolean add(E e) {
        return offer(e);
    }

    public void put(E e) {
        offer(e);
    }

    @SuppressWarnings("unchecked")
    public E peek() {
        synchronized (lock) {
            return size == 0 ? null : (E) heap[0];
        }
    }

    public E poll() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            if (expirationOf(0) - System.nanoTime() > 0) {
                return null;
            }
            return removeHead();
        }
    }

    public E take() throws InterruptedException {
        synchronized (lock) {
            while (true) {
                if (size == 0) {
                    lock.wait();
                    continue;
                }
                long delay = expirationOf(0) - System.nanoTime();
                if (delay <= 0) {
                    return removeHead();
                }
                waitNanos(delay);
            }
        }
    }

    public E poll(long timeoutNanos) throws InterruptedException {
        if (timeoutNanos <= 0) {
            return poll();
        }
        long deadline = System.nanoTime() + timeoutNanos;
        synchronized (lock) {
            while (true) {
                long now = System.nanoTime();
                long remaining = deadline - now;
                if (size > 0) {
                    long delay = expirationOf(0) - now;
                    if (delay <= 0) {
                        return removeHead();
                    }
                    if (remaining <= 0) {
                        return null;
                    }
                    waitNanos(Math.min(delay, remaining));
                } else {
                    if (remaining <= 0) {
                        return null;
                    }
                    waitNanos(remaining);
                }
            }
        }
    }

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

    // ---- Private helpers. All of these must be called while holding lock. ----

    private void waitNanos(long nanos) throws InterruptedException {
        long ms = nanos / 1_000_000L;
        int ns = (int) (nanos % 1_000_000L);
        lock.wait(ms, ns);
    }

    private long expirationOf(int index) {
        return ((Delayed) heap[index]).expirationNanos();
    }

    @SuppressWarnings("unchecked")
    private E removeHead() {
        E head = (E) heap[0];
        removeAt(0);
        return head;
    }

    private void removeAt(int i) {
        size--;
        Object last = heap[size];
        heap[size] = null;
        if (i != size) {
            heap[i] = last;
            siftDown(i);
            if (heap[i] == last) {
                siftUp(i);
            }
        }
    }

    private void siftUp(int index) {
        Object x = heap[index];
        long key = ((Delayed) x).expirationNanos();
        int k = index;
        while (k > 0) {
            int parent = (k - 1) >>> 1;
            Object p = heap[parent];
            if (key >= ((Delayed) p).expirationNanos()) {
                break;
            }
            heap[k] = p;
            k = parent;
        }
        heap[k] = x;
    }

    private void siftDown(int index) {
        Object x = heap[index];
        long key = ((Delayed) x).expirationNanos();
        int half = size >>> 1;
        int k = index;
        while (k < half) {
            int child = (k << 1) + 1;
            Object c = heap[child];
            int right = child + 1;
            if (right < size && ((Delayed) c).expirationNanos()
                    > ((Delayed) heap[right]).expirationNanos()) {
                child = right;
                c = heap[child];
            }
            if (key <= ((Delayed) c).expirationNanos()) {
                break;
            }
            heap[k] = c;
            k = child;
        }
        heap[k] = x;
    }
}
