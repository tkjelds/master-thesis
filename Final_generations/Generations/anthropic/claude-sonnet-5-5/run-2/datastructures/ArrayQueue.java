@ArrayQueue.ThreadSafe
public class ArrayQueue<E> {
    @interface ThreadSafe {}


    private final Object[] items;
    private final int capacity;

    // Producers synchronize on putLock, consumers on takeLock.
    // Producers and consumers do not contend on the same lock for the data path.
    private final Object putLock = new Object();
    private final Object takeLock = new Object();

    // head is written only under takeLock, tail only under putLock.
    // Both are monotonically increasing counters; size = tail - head.
    private volatile long head = 0;
    private volatile long tail = 0;

    // Number of threads currently waiting (modified only while holding the matching lock).
    private volatile int waitingConsumers = 0;
    private volatile int waitingProducers = 0;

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
        long h = head;
        long t = tail;
        long s = t - h;
        if (s < 0) s = 0;
        if (s > capacity) s = capacity;
        return (int) s;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public boolean isFull() {
        return size() == capacity;
    }

    /** Blocks while the queue is full. */
    public void enqueue(E e) throws InterruptedException {
        if (e == null) throw new NullPointerException();
        synchronized (putLock) {
            while (tail - head == capacity) {
                waitingProducers++;
                try {
                    putLock.wait();
                } finally {
                    waitingProducers--;
                }
            }
            items[(int) (tail % capacity)] = e;
            tail = tail + 1; // volatile publish
        }
        signalConsumers();
    }

    /** Non-blocking insert; returns false if the queue is full. */
    public boolean offer(E e) {
        if (e == null) throw new NullPointerException();
        synchronized (putLock) {
            if (tail - head == capacity) {
                return false;
            }
            items[(int) (tail % capacity)] = e;
            tail = tail + 1;
        }
        signalConsumers();
        return true;
    }

    /** Blocks while the queue is empty. */
    @SuppressWarnings("unchecked")
    public E dequeue() throws InterruptedException {
        E result;
        synchronized (takeLock) {
            while (tail == head) {
                waitingConsumers++;
                try {
                    takeLock.wait();
                } finally {
                    waitingConsumers--;
                }
            }
            int idx = (int) (head % capacity);
            result = (E) items[idx];
            items[idx] = null;
            head = head + 1; // volatile publish
        }
        signalProducers();
        return result;
    }

    /** Non-blocking remove; returns null if the queue is empty. */
    @SuppressWarnings("unchecked")
    public E poll() {
        E result;
        synchronized (takeLock) {
            if (tail == head) {
                return null;
            }
            int idx = (int) (head % capacity);
            result = (E) items[idx];
            items[idx] = null;
            head = head + 1;
        }
        signalProducers();
        return result;
    }

    /** Returns the head element without removing it, or null if empty. */
    @SuppressWarnings("unchecked")
    public E peek() {
        synchronized (takeLock) {
            if (tail == head) {
                return null;
            }
            return (E) items[(int) (head % capacity)];
        }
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
