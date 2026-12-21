@ConcurrentStack.ThreadSafe
public class ConcurrentStack {
    @interface ThreadSafe {}


    private final Object[] elements;
    private int size = 0;

    public ConcurrentStack(int capacity) {
        this.elements = new Object[capacity];
    }

    public synchronized void push(Object item) throws InterruptedException {
        while (isFull()) {
            wait();
        }
        elements[size++] = item;
        notifyAll();
    }

    public synchronized Object pop() throws InterruptedException {
        while (isEmpty()) {
            wait();
        }
        return elements[--size];
    }

    public synchronized boolean isEmpty() {
        return size == 0;
    }

    public synchronized int size() {
        return size;
    }

    private boolean isFull() {
        return size == elements.length;
    }
}
