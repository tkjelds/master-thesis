/**
 * A bounded FIFO queue that does not permit null elements.
 *
 * enqueue and dequeue wait for space or an element and may be interrupted
 * while waiting. offer and poll do not wait for the queue state to change.
 * poll and peek return null when the queue is empty. Fairness is not guaranteed.
 */
@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object stateLock = new Object();
    private int putIndex;
    private int takeIndex;
    private int count;

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        elements = new Object[capacity];
    }

    public void enqueue(E element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("element");
        }
        while (!offer(element)) {
            synchronized (stateLock) {
                while (count == elements.length) {
                    stateLock.wait();
                }
            }
        }
    }

    public boolean offer(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }
        synchronized (putLock) {
            synchronized (stateLock) {
                if (count == elements.length) {
                    return false;
                }
            }
            elements[putIndex] = element;
            putIndex = (putIndex + 1) % elements.length;
            synchronized (stateLock) {
                count++;
                stateLock.notifyAll();
            }
            return true;
        }
    }

    public E dequeue() throws InterruptedException {
        for (;;) {
            E element = poll();
            if (element != null) {
                return element;
            }
            synchronized (stateLock) {
                while (count == 0) {
                    stateLock.wait();
                }
            }
        }
    }

    public E poll() {
        synchronized (takeLock) {
            synchronized (stateLock) {
                if (count == 0) {
                    return null;
                }
            }
            @SuppressWarnings("unchecked")
            E element = (E) elements[takeIndex];
            elements[takeIndex] = null;
            takeIndex = (takeIndex + 1) % elements.length;
            synchronized (stateLock) {
                count--;
                stateLock.notifyAll();
            }
            return element;
        }
    }

    public E peek() {
        synchronized (takeLock) {
            synchronized (stateLock) {
                if (count == 0) {
                    return null;
                }
            }
            @SuppressWarnings("unchecked")
            E element = (E) elements[takeIndex];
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

    public int capacity() {
        return elements.length;
    }
}
