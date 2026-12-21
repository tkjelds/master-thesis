import java.lang.*;

@DelayQueueImpl.ThreadSafe
public class DelayQueueImpl<E> {
    @interface ThreadSafe {}


    private static final long MAX_DELAY_NANOS = Long.MAX_VALUE / 4;

    private static final class Node<T> {
        final T item;
        final long deadline; // in System.nanoTime() domain
        final long seq;

        Node(T item, long deadline, long seq) {
            this.item = item;
            this.deadline = deadline;
            this.seq = seq;
        }
    }

    private final Object lock = new Object();
    private Node<E>[] heap;
    private int size;
    private long seqCounter;

    @SuppressWarnings("unchecked")
    public DelayQueueImpl() {
        heap = (Node<E>[]) new Node[16];
        size = 0;
        seqCounter = 0;
    }

    private static boolean less(Node<?> a, Node<?> b) {
        long d = a.deadline - b.deadline;
        if (d != 0) {
            return d < 0;
        }
        return a.seq < b.seq;
    }

    // Must hold lock
    private void siftUp(int k, Node<E> x) {
        while (k > 0) {
            int parent = (k - 1) >>> 1;
            Node<E> p = heap[parent];
            if (!less(x, p)) {
                break;
            }
            heap[k] = p;
            k = parent;
        }
        heap[k] = x;
    }

    // Must hold lock
    private void siftDown(int k, Node<E> x) {
        int half = size >>> 1;
        while (k < half) {
            int child = 2 * k + 1;
            Node<E> c = heap[child];
            int right = child + 1;
            if (right < size && less(heap[right], c)) {
                child = right;
                c = heap[child];
            }
            if (!less(c, x)) {
                break;
            }
            heap[k] = c;
            k = child;
        }
        heap[k] = x;
    }

    // Must hold lock; heap non-empty
    private Node<E> removeHead() {
        Node<E> result = heap[0];
        int n = --size;
        Node<E> last = heap[n];
        heap[n] = null;
        if (n > 0) {
            siftDown(0, last);
        }
        return result;
    }

    /**
     * Inserts an element that becomes available after the given delay (in nanoseconds).
     * Negative delays are treated as zero.
     */
    public void put(E item, long delayNanos) {
        if (item == null) {
            throw new NullPointerException();
        }
        if (delayNanos < 0) {
            delayNanos = 0;
        } else if (delayNanos > MAX_DELAY_NANOS) {
            delayNanos = MAX_DELAY_NANOS;
        }
        long deadline = System.nanoTime() + delayNanos;
        synchronized (lock) {
            if (size == heap.length) {
                @SuppressWarnings("unchecked")
                Node<E>[] bigger = (Node<E>[]) new Node[heap.length * 2];
                for (int i = 0; i < size; i++) {
                    bigger[i] = heap[i];
                }
                heap = bigger;
            }
            Node<E> node = new Node<E>(item, deadline, seqCounter++);
            int k = size;
            size++;
            siftUp(k, node);
            if (heap[0] == node) {
                // new earliest element: waiters must re-evaluate their wait time
                lock.notifyAll();
            }
        }
    }

    /** Convenience: delay in milliseconds. */
    public void putMillis(E item, long delayMillis) {
        long d;
        if (delayMillis <= 0) {
            d = 0;
        } else if (delayMillis > MAX_DELAY_NANOS / 1000000L) {
            d = MAX_DELAY_NANOS;
        } else {
            d = delayMillis * 1000000L;
        }
        put(item, d);
    }

    /** Blocks until the head element's delay has expired, then removes and returns it. */
    public E take() throws InterruptedException {
        synchronized (lock) {
            while (true) {
                if (size == 0) {
                    lock.wait();
                } else {
                    long rem = heap[0].deadline - System.nanoTime();
                    if (rem <= 0) {
                        E item = removeHead().item;
                        if (size > 0) {
                            lock.notifyAll();
                        }
                        return item;
                    }
                    lock.wait((rem + 999999L) / 1000000L);
                }
            }
        }
    }

    /** Removes and returns the head if its delay has expired; otherwise returns null. */
    public E poll() {
        synchronized (lock) {
            if (size == 0) {
                return null;
            }
            if (heap[0].deadline - System.nanoTime() > 0) {
                return null;
            }
            E item = removeHead().item;
            if (size > 0) {
                lock.notifyAll();
            }
            return item;
        }
    }

    /** Waits up to timeoutNanos for an expired element; returns null on timeout. */
    public E poll(long timeoutNanos) throws InterruptedException {
        if (timeoutNanos < 0) {
            timeoutNanos = 0;
        } else if (timeoutNanos > MAX_DELAY_NANOS) {
            timeoutNanos = MAX_DELAY_NANOS;
        }
        long limit = System.nanoTime() + timeoutNanos;
        synchronized (lock) {
            while (true) {
                long now = System.nanoTime();
                long timeRem = limit - now;
                if (size > 0) {
                    long rem = heap[0].deadline - now;
                    if (rem <= 0) {
                        E item = removeHead().item;
                        if (size > 0) {
                            lock.notifyAll();
                        }
                        return item;
                    }
                    if (timeRem <= 0) {
                        return null;
                    }
                    long w = rem < timeRem ? rem : timeRem;
                    lock.wait((w + 999999L) / 1000000L);
                } else {
                    if (timeRem <= 0) {
                        return null;
                    }
                    lock.wait((timeRem + 999999L) / 1000000L);
                }
            }
        }
    }

    /** Returns the number of elements (expired or not). */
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

    /** Removes all elements. */
    public void clear() {
        synchronized (lock) {
            for (int i = 0; i < size; i++) {
                heap[i] = null;
            }
            size = 0;
        }
    }
}
