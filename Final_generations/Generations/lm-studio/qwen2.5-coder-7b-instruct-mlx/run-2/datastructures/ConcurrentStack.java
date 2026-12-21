@ConcurrentStack.ThreadSafe
public class ConcurrentStack<T> {
    @interface ThreadSafe {}

    private Object[] elements;
    private int size;

    public ConcurrentStack() {
        this(10);
    }

    public ConcurrentStack(int initialCapacity) {
        elements = new Object[initialCapacity];
        size = 0;
    }

    public synchronized void push(T element) {
        ensureCapacity();
        elements[size++] = element;
        notifyAll();
    }

    public synchronized T pop() throws InterruptedException {
        while (size == 0) {
            wait();
        }
        T element = (T) elements[--size];
        notifyAll();
        return element;
    }

    public synchronized T peek() throws InterruptedException {
        while (size == 0) {
            wait();
        }
        return (T) elements[size - 1];
    }

    public synchronized int size() {
        return size;
    }

    private synchronized void ensureCapacity() {
        if (size == elements.length) {
            Object[] newElements = new Object[elements.length * 2];
            System.arraycopy(elements, 0, newElements, 0, size);
            elements = newElements;
        }
    }
}
