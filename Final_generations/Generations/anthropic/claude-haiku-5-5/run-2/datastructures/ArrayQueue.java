@ArrayQueue.ThreadSafe
public class ArrayQueue<E> {
    @interface ThreadSafe {}


    // Bounded FIFO queue backed by a circular array.
    //
    // Concurrency design (two-lock queue):
    //   - headLock guards 'head' (the dequeue index) and dequeue-side slot access.
    //   - tailLock guards 'tail' (the enqueue index) and enqueue-side slot access.
    //   - countLock guards 'count' and is the monitor on which blocked producers
    //     (waiting for space) and blocked consumers (waiting for data) wait.
    //   Lock ordering is always headLock/tailLock -> countLock, never the reverse,
    //   so deadlock cannot occur. Producers and consumers can proceed in parallel
    //   whenever they do not contend for the same end of the queue.
    //
    // Blocking policy:
    //   - put(e) blocks while the queue is full; take() blocks while it is empty.
    //     Both throw InterruptedException if the waiting thread is interrupted.
    //   - offer(e), poll(), and peek() never block; they return false / null
    //     immediately when the operation cannot complete.
    //   - Null elements are rejected with NullPointerException, because null
    //     marks an empty slot internally.
    //   - Ordering is FIFO; fairness among multiple blocked threads is not guaranteed.

    private final Object[] items;
    private final int capacity;

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object countLock = new Object();

    private int head;   // guarded by headLock
    private int tail;   // guarded by tailLock
    private int count;  // guarded by countLock

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        this.items = new Object[capacity];
        this.head = 0;
        this.tail = 0;
        this.count = 0;
    }

    private int next(int index) {
        int n = index + 1;
        return (n == capacity) ? 0 : n;
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }

    public boolean isFull() {
        synchronized (countLock) {
            return count == capacity;
        }
    }

    // Blocks while the queue is full.
    public void put(E e) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (tailLock) {
            synchronized (countLock) {
                while (count == capacity) {
                    countLock.wait();
                }
            }
            // Only producers (holding tailLock) increase count, so space remains available.
            items[tail] = e;
            tail = next(tail);
            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
        }
    }

    // Non-blocking: returns false if the queue is full.
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (tailLock) {
            synchronized (countLock) {
                if (count == capacity) {
                    return false;
                }
            }
            items[tail] = e;
            tail = next(tail);
            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
            return true;
        }
    }

    // Blocks while the queue is empty.
    @SuppressWarnings("unchecked")
    public E take() throws InterruptedException {
        synchronized (headLock) {
            synchronized (countLock) {
                while (count == 0) {
                    countLock.wait();
                }
            }
            // Only consumers (holding headLock) decrease count, so data is available.
            E e = (E) items[head];
            items[head] = null;
            head = next(head);
            synchronized (countLock) {
                count--;
                countLock.notifyAll();
            }
            return e;
        }
    }

    // Non-blocking: returns null if the queue is empty.
    @SuppressWarnings("unchecked")
    public E poll() {
        synchronized (headLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }
            E e = (E) items[head];
            items[head] = null;
            head = next(head);
            synchronized (countLock) {
                count--;
                countLock.notifyAll();
            }
            return e;
        }
    }

    // Non-blocking: returns the head element without removing it, or null if empty.
    @SuppressWarnings("unchecked")
    public E peek() {
        synchronized (headLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }
            return (E) items[head];
        }
    }
}
