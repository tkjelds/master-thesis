@ArrayQueue.ThreadSafe
public class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] slots;
    private final int capacity;

    // Producers use putLock, consumers use takeLock.
    private final Object putLock = new Object();
    private final Object takeLock = new Object();

    // head is only accessed while holding takeLock.
    private int head = 0;
    // tail is only accessed while holding putLock.
    private int tail = 0;

    // putCount is written only under putLock, takeCount only under takeLock.
    // Both are volatile so the opposite side can read them safely.
    // size = putCount - takeCount.
    private volatile long putCount = 0;
    private volatile long takeCount = 0;

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.slots = new Object[capacity];
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        long t = takeCount;
        long p = putCount;
        long s = p - t;
        if (s < 0) {
            s = 0;
        }
        if (s > capacity) {
            s = capacity;
        }
        return (int) s;
    }

    public boolean isEmpty() {
        long t = takeCount;
        return putCount == t;
    }

    // Blocking insert: waits while the queue is full.
    public void put(E e) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException();
        }
        synchronized (putLock) {
            while (putCount - takeCount >= capacity) {
                putLock.wait();
            }
            enqueue(e);
        }
        signalNotEmpty();
    }

    // Non-blocking insert: returns false if the queue is full.
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException();
        }
        synchronized (putLock) {
            if (putCount - takeCount >= capacity) {
                return false;
            }
            enqueue(e);
        }
        signalNotEmpty();
        return true;
    }

    // Blocking remove: waits while the queue is empty.
    public E take() throws InterruptedException {
        E result;
        synchronized (takeLock) {
            while (putCount == takeCount) {
                takeLock.wait();
            }
            result = dequeue();
        }
        signalNotFull();
        return result;
    }

    // Non-blocking remove: returns null if the queue is empty.
    public E poll() {
        E result;
        synchronized (takeLock) {
            if (putCount == takeCount) {
                return null;
            }
            result = dequeue();
        }
        signalNotFull();
        return result;
    }

    // Returns the head element without removing it, or null if empty.
    @SuppressWarnings("unchecked")
    public E peek() {
        synchronized (takeLock) {
            if (putCount == takeCount) {
                return null;
            }
            return (E) slots[head];
        }
    }

    // Must hold putLock and have verified there is space.
    private void enqueue(E e) {
        slots[tail] = e;
        tail = (tail + 1) % capacity;
        putCount = putCount + 1; // volatile write publishes the slot
    }

    // Must hold takeLock and have verified the queue is non-empty.
    @SuppressWarnings("unchecked")
    private E dequeue() {
        E e = (E) slots[head];
        slots[head] = null;
        head = (head + 1) % capacity;
        takeCount = takeCount + 1; // volatile write releases the slot
        return e;
    }

    private void signalNotEmpty() {
        synchronized (takeLock) {
            takeLock.notifyAll();
        }
    }

    private void signalNotFull() {
        synchronized (putLock) {
            putLock.notifyAll();
        }
    }
}
