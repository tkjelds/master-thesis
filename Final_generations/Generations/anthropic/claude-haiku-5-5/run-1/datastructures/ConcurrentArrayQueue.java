@ConcurrentArrayQueue.ThreadSafe
public class ConcurrentArrayQueue<E> {
    @interface ThreadSafe {}


    private final Object[] items;
    private final int capacity;

    // Index of the next element to remove. Guarded by takeLock.
    private int head = 0;
    // Index of the next free slot to fill. Guarded by putLock.
    private int tail = 0;

    // Serializes consumers that touch head. Held while waiting for an element.
    private final Object takeLock = new Object();
    // Serializes producers that touch tail. Held while waiting for free space.
    private final Object putLock = new Object();
    // Guards count and is the monitor on which all waiting threads block.
    // It is always the innermost lock: no other lock is acquired while holding it.
    private final Object countLock = new Object();

    // Number of stored elements. Guarded by countLock.
    private int count = 0;

    /**
     * Creates a bounded queue with the given fixed capacity.
     *
     * @throws IllegalArgumentException if capacity is not positive
     */
    public ConcurrentArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.capacity = capacity;
        this.items = new Object[capacity];
    }

    /**
     * Inserts the element, blocking while the queue is full.
     *
     * @throws NullPointerException if element is null
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public void put(E element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (putLock) {
            synchronized (countLock) {
                while (count == capacity) {
                    countLock.wait();
                }
            }
            // Slot at tail is free: count < capacity, and only producers
            // (serialized by putLock) can fill slots.
            items[tail] = element;
            tail = (tail + 1) % capacity;
            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
        }
    }

    /**
     * Inserts the element if space is available, without blocking.
     *
     * @return true if the element was inserted, false if the queue was full
     * @throws NullPointerException if element is null
     */
    public boolean offer(E element) {
        if (element == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        synchronized (putLock) {
            synchronized (countLock) {
                if (count == capacity) {
                    return false;
                }
            }
            items[tail] = element;
            tail = (tail + 1) % capacity;
            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
            return true;
        }
    }

    /**
     * Removes and returns the head element, blocking while the queue is empty.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public E take() throws InterruptedException {
        synchronized (takeLock) {
            synchronized (countLock) {
                while (count == 0) {
                    countLock.wait();
                }
            }
            E result = removeHead();
            return result;
        }
    }

    /**
     * Removes and returns the head element, or returns null if the queue is empty.
     * Does not block.
     */
    public E poll() {
        synchronized (takeLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }
            return removeHead();
        }
    }

    // Must be called while holding takeLock and with count > 0 observed.
    @SuppressWarnings("unchecked")
    private E removeHead() {
        E result = (E) items[head];
        items[head] = null;
        head = (head + 1) % capacity;
        synchronized (countLock) {
            count--;
            countLock.notifyAll();
        }
        return result;
    }

    /**
     * Returns the number of elements currently stored.
     */
    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    /**
     * Returns true if the queue currently holds no elements.
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    /**
     * Returns true if the queue currently holds capacity elements.
     */
    public boolean isFull() {
        return size() == capacity;
    }

    /**
     * Returns the fixed capacity of this queue.
     */
    public int capacity() {
        return capacity;
    }
}
