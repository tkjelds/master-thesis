@ConcurrentStack.ThreadSafe
public class ConcurrentStack<T> {
    @interface ThreadSafe {}

    private final Object[] elements;
    private int size;

    public ConcurrentStack(int capacity) {
        this.elements = new Object[capacity];
        this.size = 0;
    }

    public synchronized void push(T item) throws InterruptedException {
        while (isFull()) {
            wait();
        }
        elements[size++] = item;
        notifyAll();
    }

    public synchronized T pop() throws InterruptedException {
        while (isEmpty()) {
            wait();
        }
        T item = (T) elements[--size];
        notifyAll();
        return item;
    }

    public synchronized boolean isEmpty() {
        return size == 0;
    }

    public synchronized boolean isFull() {
        return size == elements.length;
    }
}
