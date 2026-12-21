@SynchronizedList.ThreadSafe
public class SynchronizedList<T> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private int size = 0;

    public SynchronizedList(int capacity) {
        this.elements = new Object[capacity];
    }

    public synchronized void add(T element) throws InterruptedException {
        while (size == elements.length) {
            wait();
        }
        elements[size++] = element;
        notifyAll();
    }

    public synchronized T remove() throws InterruptedException {
        while (size == 0) {
            wait();
        }
        T element = (T) elements[--size];
        notifyAll();
        return element;
    }

    public synchronized int size() {
        return size;
    }
}
