@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final int capacity;

    private int head;
    private int tail;
    private int count;

    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    public ArrayQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.elements = new Object[capacity];
    }

    /**
     * Inserts an element, waiting while the queue is full.
     */
    public void put(E element) throws InterruptedException {
        requireNonNull(element);

        synchronized (putLock) {
            while (true) {
                synchronized (countLock) {
                    if (count < capacity) {
                        break;
                    }
                }
                putLock.wait();
            }

            elements[tail] = element;
            tail = next(tail);

            synchronized (countLock) {
                count++;
            }
        }

        signalNotEmpty();
    }

    /**
     * Removes and returns the head element, waiting while the queue is empty.
     */
    public E take() throws InterruptedException {
        E element;

        synchronized (takeLock) {
            while (true) {
                synchronized (countLock) {
                    if (count > 0) {
                        break;
                    }
                }
                takeLock.wait();
            }

            element = elementAt(head);
            elements[head] = null;
            head = next(head);

            synchronized (countLock) {
                count--;
            }
        }

        signalNotFull();
        return element;
    }

    /**
     * Inserts an element immediately, returning false if the queue is full.
     */
    public boolean offer(E element) {
        requireNonNull(element);

        synchronized (putLock) {
            synchronized (countLock) {
                if (count == capacity) {
                    return false;
                }
            }

            elements[tail] = element;
            tail = next(tail);

            synchronized (countLock) {
                count++;
            }
        }

        signalNotEmpty();
        return true;
    }

    /**
     * Removes and returns the head element immediately, or null if empty.
     */
    public E poll() {
        E element;

        synchronized (takeLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }

            element = elementAt(head);
            elements[head] = null;
            head = next(head);

            synchronized (countLock) {
                count--;
            }
        }

        signalNotFull();
        return element;
    }

    /**
     * Returns the head element without removing it, or null if empty.
     */
    public E peek() {
        synchronized (takeLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }
            return elementAt(head);
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public int capacity() {
        return capacity;
    }

    public boolean isEmpty() {
        synchronized (countLock) {
            return count == 0;
        }
    }

    public boolean isFull() {
        synchronized (countLock) {
            return count == capacity;
        }
    }

    private int next(int index) {
        index++;
        return index == capacity ? 0 : index;
    }

    @SuppressWarnings("unchecked")
    private E elementAt(int index) {
        return (E) elements[index];
    }

    private void requireNonNull(E element) {
        if (element == null) {
            throw new NullPointerException("null elements are not supported");
        }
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
