import java.io.Serializable;

@ArrayQueue.ThreadSafe
public class ArrayQueue<E> {
    @interface ThreadSafe {}


    private final Object[] items;
    private final int capacity;

    // Lock guarding the tail (producers)
    private final Object putLock = new Object();
    // Lock guarding the head (consumers)
    private final Object takeLock = new Object();

    // Written only under putLock, read by anyone
    private volatile long enqueued = 0;
    // Written only under takeLock, read by anyone
    private volatile long dequeued = 0;

    private int tail = 0; // guarded by putLock
    private int head = 0; // guarded by takeLock

    // Number of threads waiting (or about to check/wait) for space / items
    private volatile int waitingProducers = 0; // modified under putLock
    private volatile int waitingConsumers = 0; // modified under takeLock

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.items = new Object[capacity];
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        long d = dequeued;
        long e = enqueued;
        long s = e - d;
        if (s < 0) {
            s = 0;
        }
        if (s > capacity) {
            s = capacity;
        }
        return (int) s;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    // Blocking enqueue: waits while the queue is full.
    public void put(E e) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException();
        }
        synchronized (putLock) {
            waitingProducers++;
            try {
                while (enqueued - dequeued >= capacity) {
                    putLock.wait();
                }
            } finally {
                waitingProducers--;
            }
            insert(e);
        }
        signalConsumers();
    }

    // Non-blocking enqueue: returns false if full.
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException();
        }
        synchronized (putLock) {
            if (enqueued - dequeued >= capacity) {
                return false;
            }
            insert(e);
        }
        signalConsumers();
        return true;
    }

    // Blocking dequeue: waits while the queue is empty.
    public E take() throws InterruptedException {
        E result;
        synchronized (takeLock) {
            waitingConsumers++;
            try {
                while (enqueued - dequeued <= 0) {
                    takeLock.wait();
                }
            } finally {
                waitingConsumers--;
            }
            result = remove();
        }
        signalProducers();
        return result;
    }

    // Non-blocking dequeue: returns null if empty.
    public E poll() {
        E result;
        synchronized (takeLock) {
            if (enqueued - dequeued <= 0) {
                return null;
            }
            result = remove();
        }
        signalProducers();
        return result;
    }

    // Returns the head element without removing it, or null if empty.
    @SuppressWarnings("unchecked")
    public E peek() {
        synchronized (takeLock) {
            if (enqueued - dequeued <= 0) {
                return null;
            }
            return (E) items[head];
        }
    }

    // Must hold putLock and have verified there is space.
    private void insert(E e) {
        items[tail] = e;
        tail++;
        if (tail == capacity) {
            tail = 0;
        }
        enqueued = enqueued + 1; // volatile publish after element write
    }

    // Must hold takeLock and have verified there is an element.
    @SuppressWarnings("unchecked")
    private E remove() {
        E r = (E) items[head];
        items[head] = null;
        head++;
        if (head == capacity) {
            head = 0;
        }
        dequeued = dequeued + 1; // volatile publish after slot release
        return r;
    }

    private void signalConsumers() {
        if (waitingConsumers > 0) {
            synchronized (takeLock) {
                takeLock.notifyAll();
            }
        }
    }

    private void signalProducers() {
        if (waitingProducers > 0) {
            synchronized (putLock) {
                putLock.notifyAll();
            }
        }
    }
}
