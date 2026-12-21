@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final Object producerLock = new Object();
    private final Object consumerLock = new Object();
    private final Object countLock = new Object();

    private int head;
    private int tail;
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
        synchronized (countLock) {
            return count == 0;
        }
    }

    public boolean isFull() {
        synchronized (countLock) {
            return count == elements.length;
        }
    }

    public void put(E element) throws InterruptedException {
        requireNonNull(element);
        synchronized (producerLock) {
            synchronized (countLock) {
                while (count == elements.length) {
                    countLock.wait();
                }
            }

            elements[tail] = element;
            tail = (tail + 1) % elements.length;

            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
        }
    }

    public E take() throws InterruptedException {
        synchronized (consumerLock) {
            synchronized (countLock) {
                while (count == 0) {
                    countLock.wait();
                }
            }

            @SuppressWarnings("unchecked")
            E element = (E) elements[head];
            elements[head] = null;
            head = (head + 1) % elements.length;

            synchronized (countLock) {
                count--;
                countLock.notifyAll();
            }
            return element;
        }
    }

    public boolean offer(E element) {
        requireNonNull(element);
        synchronized (producerLock) {
            synchronized (countLock) {
                if (count == elements.length) {
                    return false;
                }
            }

            elements[tail] = element;
            tail = (tail + 1) % elements.length;

            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
            return true;
        }
    }

    public E poll() {
        synchronized (consumerLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
            }

            @SuppressWarnings("unchecked")
            E element = (E) elements[head];
            elements[head] = null;
            head = (head + 1) % elements.length;

            synchronized (countLock) {
                count--;
                countLock.notifyAll();
            }
            return element;
        }
    }

    public E peek() {
        synchronized (consumerLock) {
            synchronized (countLock) {
                if (count == 0) {
                    return null;
                }
                @SuppressWarnings("unchecked")
                E element = (E) elements[head];
                return element;
            }
        }
    }

    public void enqueue(E element) throws InterruptedException {
        put(element);
    }

    public E dequeue() throws InterruptedException {
        return take();
    }

    private static void requireNonNull(Object element) {
        if (element == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }
}
