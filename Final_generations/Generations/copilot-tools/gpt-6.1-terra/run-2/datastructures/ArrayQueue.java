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
            throw new IllegalArgumentException("Capacity must be positive");
        }
        elements = new Object[capacity];
    }

    // Blocks while full. Null elements are not permitted.
    public void enqueue(E element) throws InterruptedException {
        if (element == null) {
            throw new NullPointerException("element");
        }

        synchronized (putLock) {
            synchronized (countLock) {
                while (count == elements.length) {
                    countLock.wait();
                }
            }

            elements[putIndex] = element;
            putIndex = (putIndex + 1) % elements.length;

            synchronized (countLock) {
                count++;
                countLock.notifyAll();
            }
        }
    }

    // Blocks while empty.
    @SuppressWarnings("unchecked")
    public E dequeue() throws InterruptedException {
        synchronized (takeLock) {
            synchronized (countLock) {
                while (count == 0) {
                    countLock.wait();
                }
            }

            E element = (E) elements[takeIndex];
            elements[takeIndex] = null;
            takeIndex = (takeIndex + 1) % elements.length;

            synchronized (countLock) {
                count--;
                countLock.notifyAll();
            }
            return element;
        }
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

    public int capacity() {
        return elements.length;
    }
}
