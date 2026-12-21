/**
 * A bounded, array-backed FIFO queue.
 *
 * Null elements are not permitted. offer and poll return immediately when the
 * queue is full or empty, respectively. put and take wait for space or an
 * element, respectively, and respond to interruption.
 */
@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 16;

    private final Object[] elements;
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    // Accessed under putLock and takeLock, respectively.
    private int tail;
    private int head;

    // Updates are protected by countLock; reads also publish slot changes.
    private volatile int count;

    public ArrayQueue() {
        this(DEFAULT_CAPACITY);
    }

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        elements = new Object[capacity];
    }

    public int capacity() {
        return elements.length;
    }

    public int size() {
        return count;
    }

    public boolean isEmpty() {
        return count == 0;
    }

    public boolean isFull() {
        return count == elements.length;
    }

    /**
     * Adds an element if space is available.
     *
     * @return false if the queue is full
     * @throws NullPointerException if element is null
     */
    public boolean offer(E element) {
        requireElement(element);
        boolean signalConsumers;

        synchronized (putLock) {
            if (count == elements.length) {
                return false;
            }
            insert(element);
            signalConsumers = incrementCount() == 0;
        }

        if (signalConsumers) {
            signalConsumers();
        }
        return true;
    }

    /**
     * Waits until space is available, then adds the element.
     *
     * @throws NullPointerException if element is null
     * @throws InterruptedException if interrupted while waiting
     */
    public void put(E element) throws InterruptedException {
        requireElement(element);
        boolean signalConsumers;

        synchronized (putLock) {
            while (count == elements.length) {
                putLock.wait();
            }
            insert(element);
            signalConsumers = incrementCount() == 0;
        }

        if (signalConsumers) {
            signalConsumers();
        }
    }

    /**
     * Removes and returns the head, or null if the queue is empty.
     */
    public E poll() {
        E result;
        boolean signalProducers;

        synchronized (takeLock) {
            if (count == 0) {
                return null;
            }
            result = extract();
            signalProducers = decrementCount() == elements.length;
        }

        if (signalProducers) {
            signalProducers();
        }
        return result;
    }

    /**
     * Waits until an element is available, then removes and returns it.
     *
     * @throws InterruptedException if interrupted while waiting
     */
    public E take() throws InterruptedException {
        E result;
        boolean signalProducers;

        synchronized (takeLock) {
            while (count == 0) {
                takeLock.wait();
            }
            result = extract();
            signalProducers = decrementCount() == elements.length;
        }

        if (signalProducers) {
            signalProducers();
        }
        return result;
    }

    /**
     * Returns the head without removing it, or null if the queue is empty.
     */
    @SuppressWarnings("unchecked")
    public E peek() {
        synchronized (takeLock) {
            if (count == 0) {
                return null;
            }
            return (E) elements[head];
        }
    }

    /**
     * Returns an atomic snapshot in FIFO order.
     */
    public Object[] toArray() {
        synchronized (putLock) {
            synchronized (takeLock) {
                int n = count;
                Object[] snapshot = new Object[n];
                int index = head;
                for (int i = 0; i < n; i++) {
                    snapshot[i] = elements[index];
                    index = next(index);
                }
                return snapshot;
            }
        }
    }

    /**
     * Removes all elements atomically and wakes waiting producers.
     */
    public void clear() {
        synchronized (putLock) {
            synchronized (takeLock) {
                int n = count;
                for (int i = 0; i < n; i++) {
                    elements[head] = null;
                    head = next(head);
                }
                tail = head;
                synchronized (countLock) {
                    count = 0;
                }
                if (n != 0) {
                    putLock.notifyAll();
                }
            }
        }
    }

    private void requireElement(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }
    }

    // Caller holds putLock.
    private void insert(E element) {
        elements[tail] = element;
        tail = next(tail);
    }

    // Caller holds takeLock.
    @SuppressWarnings("unchecked")
    private E extract() {
        E result = (E) elements[head];
        elements[head] = null;
        head = next(head);
        return result;
    }

    private int next(int index) {
        index++;
        return index == elements.length ? 0 : index;
    }

    // Returns the count before the update.
    private int incrementCount() {
        synchronized (countLock) {
            int previous = count;
            count = previous + 1;
            return previous;
        }
    }

    // Returns the count before the update.
    private int decrementCount() {
        synchronized (countLock) {
            int previous = count;
            count = previous - 1;
            return previous;
        }
    }

    private void signalConsumers() {
        synchronized (takeLock) {
            takeLock.notifyAll();
        }
    }

    private void signalProducers() {
        synchronized (putLock) {
            putLock.notifyAll();
        }
    }
}
