@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    private int putIndex;
    private int takeIndex;
    private int count;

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
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public boolean isFull() {
        return size() == elements.length;
    }

    /**
     * Inserts an element without waiting. Returns false if the queue is full.
     * Null elements are not permitted.
     */
    public boolean offer(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        boolean inserted = false;
        synchronized (putLock) {
            synchronized (countLock) {
                if (count < elements.length) {
                    elements[putIndex] = element;
                    putIndex = nextIndex(putIndex);
                    count++;
                    inserted = true;
                }
            }
        }

        if (inserted) {
            synchronized (takeLock) {
                takeLock.notifyAll();
            }
        }
        return inserted;
    }

    /**
     * Inserts an element, waiting while the queue is full.
     * Null elements are not permitted.
     */
    public void put(E element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("element");
        }

        synchronized (putLock) {
            while (currentCount() == elements.length) {
                putLock.wait();
            }

            synchronized (countLock) {
                elements[putIndex] = element;
                putIndex = nextIndex(putIndex);
                count++;
            }
        }

        synchronized (takeLock) {
            takeLock.notifyAll();
        }
    }

    /**
     * Removes and returns an element without waiting, or returns null if empty.
     */
    @SuppressWarnings("unchecked")
    public E poll() {
        E element = null;
        boolean removed = false;

        synchronized (takeLock) {
            synchronized (countLock) {
                if (count > 0) {
                    element = (E) elements[takeIndex];
                    elements[takeIndex] = null;
                    takeIndex = nextIndex(takeIndex);
                    count--;
                    removed = true;
                }
            }
        }

        if (removed) {
            synchronized (putLock) {
                putLock.notifyAll();
            }
        }
        return element;
    }

    /**
     * Removes and returns an element, waiting while the queue is empty.
     */
    @SuppressWarnings("unchecked")
    public E take() throws InterruptedException {
        E element;

        synchronized (takeLock) {
            while (currentCount() == 0) {
                takeLock.wait();
            }

            synchronized (countLock) {
                element = (E) elements[takeIndex];
                elements[takeIndex] = null;
                takeIndex = nextIndex(takeIndex);
                count--;
            }
        }

        synchronized (putLock) {
            putLock.notifyAll();
        }
        return element;
    }

    /**
     * Returns an ordered snapshot from the head of the queue to its tail.
     * The returned array is independent of the queue.
     */
    public Object[] snapshot() {
        synchronized (putLock) {
            synchronized (takeLock) {
                synchronized (countLock) {
                    Object[] result = new Object[count];
                    for (int i = 0; i < count; i++) {
                        result[i] = elements[(takeIndex + i) % elements.length];
                    }
                    return result;
                }
            }
        }
    }

    private int currentCount() {
        synchronized (countLock) {
            return count;
        }
    }

    private int nextIndex(int index) {
        index++;
        return index == elements.length ? 0 : index;
    }
}
