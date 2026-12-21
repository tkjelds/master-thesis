@ArrayQueue.ThreadSafe
public class ArrayQueue<E> {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 16;

    private final Object[] elements;
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    private int head;
    private int tail;
    private volatile int count;

    public ArrayQueue() {
        this(DEFAULT_CAPACITY);
    }

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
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

    /*
     * Null elements are not permitted. offer returns false if the queue is full;
     * poll and peek return null if it is empty.
     */
    public boolean offer(E element) {
        if (element == null) {
            throw new NullPointerException("Null elements are not permitted");
        }

        int previousCount;
        synchronized (putLock) {
            if (count == elements.length) {
                return false;
            }
            previousCount = insert(element);
        }

        if (previousCount == 0) {
            signalConsumers();
        }
        return true;
    }

    public boolean enqueue(E element) {
        return offer(element);
    }

    /*
     * put waits for space, and take waits for an element. Both propagate
     * interruption while waiting without modifying the queue.
     */
    public void put(E element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("Null elements are not permitted");
        }

        int previousCount;
        synchronized (putLock) {
            while (count == elements.length) {
                putLock.wait();
            }
            previousCount = insert(element);
        }

        if (previousCount == 0) {
            signalConsumers();
        }
    }

    public E poll() {
        E result;
        int previousCount;

        synchronized (takeLock) {
            if (count == 0) {
                return null;
            }
            result = removeHead();
            synchronized (countLock) {
                previousCount = count;
                count = previousCount - 1;
            }
        }

        if (previousCount == elements.length) {
            signalProducers();
        }
        return result;
    }

    public E dequeue() {
        return poll();
    }

    public E take() throws InterruptedException {
        E result;
        int previousCount;

        synchronized (takeLock) {
            while (count == 0) {
                takeLock.wait();
            }
            result = removeHead();
            synchronized (countLock) {
                previousCount = count;
                count = previousCount - 1;
            }
        }

        if (previousCount == elements.length) {
            signalProducers();
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public E peek() {
        synchronized (takeLock) {
            return count == 0 ? null : (E) elements[head];
        }
    }

    /*
     * Returns a point-in-time snapshot in FIFO order.
     */
    public Object[] toArray() {
        synchronized (putLock) {
            synchronized (takeLock) {
                Object[] snapshot = new Object[count];
                int index = head;
                for (int i = 0; i < snapshot.length; i++) {
                    snapshot[i] = elements[index];
                    index++;
                    if (index == elements.length) {
                        index = 0;
                    }
                }
                return snapshot;
            }
        }
    }

    public void clear() {
        synchronized (putLock) {
            synchronized (takeLock) {
                int oldCount = count;
                int index = head;
                for (int i = 0; i < oldCount; i++) {
                    elements[index] = null;
                    index++;
                    if (index == elements.length) {
                        index = 0;
                    }
                }
                head = 0;
                tail = 0;
                synchronized (countLock) {
                    count = 0;
                }
                if (oldCount != 0) {
                    putLock.notifyAll();
                }
            }
        }
    }

    /* Called with putLock held. */
    private int insert(E element) {
        elements[tail] = element;
        tail++;
        if (tail == elements.length) {
            tail = 0;
        }

        synchronized (countLock) {
            int previousCount = count;
            count = previousCount + 1;
            return previousCount;
        }
    }

    /* Called with takeLock held; the caller subsequently decrements count. */
    @SuppressWarnings("unchecked")
    private E removeHead() {
        E result = (E) elements[head];
        elements[head] = null;
        head++;
        if (head == elements.length) {
            head = 0;
        }
        return result;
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
