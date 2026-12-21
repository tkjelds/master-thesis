@BoundedQueue.ThreadSafe
public class BoundedQueue<T> {
    @interface ThreadSafe {}

    private final T[] elements;
    private int head = 0;
    private int tail = 0;
    private int count = 0;

    @SuppressWarnings("unchecked")
    public BoundedQueue(int capacity) {
        elements = (T[]) new Object[capacity];
    }

    public void enqueue(T item) throws InterruptedException {
        synchronized (this) {
            while (count == elements.length) {
                wait();
            }
            elements[tail] = item;
            tail = (tail + 1) % elements.length;
            count++;
            notifyAll();
        }
    }

    public T dequeue() throws InterruptedException {
        synchronized (this) {
            while (count == 0) {
                wait();
            }
            T item = elements[head];
            head = (head + 1) % elements.length;
            count--;
            notifyAll();
            return item;
        }
    }

    public int size() {
        synchronized (this) {
            return count;
        }
    }
}
