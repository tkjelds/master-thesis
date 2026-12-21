/**
 * A bounded, thread-safe FIFO queue.
 *
 * Null elements are not permitted. offer and poll return immediately;
 * put and take wait interruptibly for space or an element, respectively.
 */
@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final int capacity;

    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    private int putIndex;
    private int takeIndex;
    private volatile int count;

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.elements = new Object[capacity];
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        return count;
    }

    public boolean isEmpty() {
        return count == 0;
    }

    public boolean offer(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        int previousCount;
        synchronized (putLock) {
            if (count == capacity) {
                return false;
            }

            insert(element);
            synchronized (countLock) {
                previousCount = count;
                count = previousCount + 1;
            }
            if (previousCount + 1 < capacity) {
                putLock.notifyAll();
            }
        }

        if (previousCount == 0) {
            signalNotEmpty();
        }
        return true;
    }

    public void put(E element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("element");
        }

        int previousCount;
        synchronized (putLock) {
            while (count == capacity) {
                putLock.wait();
            }

            insert(element);
            synchronized (countLock) {
                previousCount = count;
                count = previousCount + 1;
            }
            if (previousCount + 1 < capacity) {
                putLock.notifyAll();
            }
        }

        if (previousCount == 0) {
            signalNotEmpty();
        }
    }

    public E poll() {
        E result;
        int previousCount;
        synchronized (takeLock) {
            if (count == 0) {
                return null;
            }

            result = extract();
            synchronized (countLock) {
                previousCount = count;
                count = previousCount - 1;
            }
            if (previousCount - 1 > 0) {
                takeLock.notifyAll();
            }
        }

        if (previousCount == capacity) {
            signalNotFull();
        }
        return result;
    }

    public E take() throws InterruptedException {
        E result;
        int previousCount;
        synchronized (takeLock) {
            while (count == 0) {
                takeLock.wait();
            }

            result = extract();
            synchronized (countLock) {
                previousCount = count;
                count = previousCount - 1;
            }
            if (previousCount - 1 > 0) {
                takeLock.notifyAll();
            }
        }

        if (previousCount == capacity) {
            signalNotFull();
        }
        return result;
    }

    public E peek() {
        synchronized (takeLock) {
            if (count == 0) {
                return null;
            }
            return elementAt(takeIndex);
        }
    }

    // Called while holding putLock.
    private void insert(E element) {
        elements[putIndex] = element;
        putIndex++;
        if (putIndex == capacity) {
            putIndex = 0;
        }
    }

    // Called while holding takeLock.
    private E extract() {
        E element = elementAt(takeIndex);
        elements[takeIndex] = null;
        takeIndex++;
        if (takeIndex == capacity) {
            takeIndex = 0;
        }
        return element;
    }

    @SuppressWarnings("unchecked")
    private E elementAt(int index) {
        return (E) elements[index];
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
