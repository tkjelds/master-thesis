@ConcurrentCollection.ThreadSafe
public class ConcurrentCollection {
    @interface ThreadSafe {}

    private final Object[] elements;
    private int size;

    public ConcurrentCollection(int capacity) {
        elements = new Object[capacity];
        size = 0;
    }

    public synchronized boolean add(Object element) {
        if (size == elements.length) {
            return false;
        }
        elements[size++] = element;
        notifyAll();
        return true;
    }

    public synchronized Object remove() throws InterruptedException {
        while (size == 0) {
            wait();
        }
        Object element = elements[0];
        System.arraycopy(elements, 1, elements, 0, --size);
        return element;
    }

    public synchronized int size() {
        return size;
    }
}
