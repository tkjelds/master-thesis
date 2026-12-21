@ArrayQueue.ThreadSafe
public final class ArrayQueue<E> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object stateLock = new Object();

    private int head;
    private int tail;
    private int size;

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
        synchronized (stateLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        synchronized (stateLock) {
            return size == 0;
        }
    }

    public int remainingCapacity() {
        synchronized (stateLock) {
            return elements.length - size;
        }
    }

    public boolean offer(E element) {
        requireNonNull(element);

        synchronized (tailLock) {
            synchronized (stateLock) {
                if (size == elements.length) {
                    return false;
                }

                elements[tail] = element;
                tail = (tail + 1) % elements.length;
                size++;
                stateLock.notifyAll();
                return true;
            }
        }
    }

    public void put(E element) throws InterruptedException {
        requireNonNull(element);

        synchronized (tailLock) {
            synchronized (stateLock) {
                while (size == elements.length) {
                    stateLock.wait();
                }

                elements[tail] = element;
                tail = (tail + 1) % elements.length;
                size++;
                stateLock.notifyAll();
            }
        }
    }

    public E poll() {
        synchronized (headLock) {
            synchronized (stateLock) {
                if (size == 0) {
                    return null;
                }

                return removeHead();
            }
        }
    }

    public E take() throws InterruptedException {
        synchronized (headLock) {
            synchronized (stateLock) {
                while (size == 0) {
                    stateLock.wait();
                }

                return removeHead();
            }
        }
    }

    public Object[] snapshot() {
        synchronized (stateLock) {
            Object[] result = new Object[size];
            for (int i = 0; i < size; i++) {
                result[i] = elements[(head + i) % elements.length];
            }
            return result;
        }
    }

    private E removeHead() {
        @SuppressWarnings("unchecked")
        E element = (E) elements[head];

        elements[head] = null;
        head = (head + 1) % elements.length;
        size--;
        stateLock.notifyAll();
        return element;
    }

    private static void requireNonNull(Object element) {
        if (element == null) {
            throw new NullPointerException("element must not be null");
        }
    }
}
