@ConcurrentArrayQueue.ThreadSafe
public final class ConcurrentArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final int capacity;

    // Producers serialize with one another, and consumers serialize with one
    // another. The state monitor protects count and coordinates waiting.
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object stateLock = new Object();

    private int head;
    private int tail;
    private int count;

    public ConcurrentArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.elements = new Object[capacity];
    }

    /**
     * Adds an element, waiting while the queue is full.
     */
    public void put(E element) throws InterruptedException {
        requireNonNull(element);

        synchronized (putLock) {
            synchronized (stateLock) {
                while (count == capacity) {
                    stateLock.wait();
                }
            }

            elements[tail] = element;
            tail = (tail + 1) % capacity;

            synchronized (stateLock) {
                count++;
                stateLock.notifyAll();
            }
        }
    }

    /**
     * Removes and returns an element, waiting while the queue is empty.
     */
    public E take() throws InterruptedException {
        synchronized (takeLock) {
            synchronized (stateLock) {
                while (count == 0) {
                    stateLock.wait();
                }
            }

            @SuppressWarnings("unchecked")
            E element = (E) elements[head];
            elements[head] = null;
            head = (head + 1) % capacity;

            synchronized (stateLock) {
                count--;
                stateLock.notifyAll();
            }
            return element;
        }
    }

    /**
     * Adds an element immediately, returning false if the queue is full.
     */
    public boolean offer(E element) {
        requireNonNull(element);

        synchronized (putLock) {
            synchronized (stateLock) {
                if (count == capacity) {
                    return false;
                }
            }

            elements[tail] = element;
            tail = (tail + 1) % capacity;

            synchronized (stateLock) {
                count++;
                stateLock.notifyAll();
            }
            return true;
        }
    }

    /**
     * Removes and returns an element immediately, or returns null if empty.
     */
    public E poll() {
        synchronized (takeLock) {
            synchronized (stateLock) {
                if (count == 0) {
                    return null;
                }
            }

            @SuppressWarnings("unchecked")
            E element = (E) elements[head];
            elements[head] = null;
            head = (head + 1) % capacity;

            synchronized (stateLock) {
                count--;
                stateLock.notifyAll();
            }
            return element;
        }
    }

    /**
     * Returns the next element without removing it, or null if empty.
     */
    public E peek() {
        synchronized (takeLock) {
            synchronized (stateLock) {
                if (count == 0) {
                    return null;
                }
            }

            @SuppressWarnings("unchecked")
            E element = (E) elements[head];
            return element;
        }
    }

    public int size() {
        synchronized (stateLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (stateLock) {
            return count == 0;
        }
    }

    public int remainingCapacity() {
        synchronized (stateLock) {
            return capacity - count;
        }
    }

    public int capacity() {
        return capacity;
    }

    public void enqueue(E element) throws InterruptedException {
        put(element);
    }

    public E dequeue() throws InterruptedException {
        return take();
    }

    private static void requireNonNull(Object element) {
        if (element == null) {
            throw new IllegalArgumentException("null elements are not supported");
        }
    }
}
