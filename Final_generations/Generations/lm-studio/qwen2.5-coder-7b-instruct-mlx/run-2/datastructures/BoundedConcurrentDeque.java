@BoundedConcurrentDeque.ThreadSafe
public class BoundedConcurrentDeque<T> {
    @interface ThreadSafe {}

    private final T[] elements;
    private int head = 0;
    private int tail = -1;
    private int size = 0;

    @SuppressWarnings("unchecked")
    public BoundedConcurrentDeque(int capacity) {
        elements = (T[]) new Object[capacity];
    }

    public synchronized boolean add(T element) {
        if (isFull()) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        tail = (tail + 1) % elements.length;
        elements[tail] = element;
        size++;
        notifyAll();
        return true;
    }

    public synchronized T remove() {
        if (isEmpty()) {
            try {
                wait();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }

        T element = elements[head];
        head = (head + 1) % elements.length;
        size--;
        notifyAll();
        return element;
    }

    public synchronized boolean offer(T element) {
        if (isFull()) {
            return false;
        }

        tail = (tail + 1) % elements.length;
        elements[tail] = element;
        size++;
        notifyAll();
        return true;
    }

    public synchronized T poll() {
        if (isEmpty()) {
            return null;
        }

        T element = elements[head];
        head = (head + 1) % elements.length;
        size--;
        notifyAll();
        return element;
    }

    public synchronized int size() {
        return size;
    }

    private boolean isFull() {
        return size == elements.length;
    }

    private boolean isEmpty() {
        return size == 0;
    }
}
