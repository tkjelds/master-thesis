@ThreadSafeQueue.ThreadSafe
public class ThreadSafeQueue {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 16;
    private Object[] elements;
    private int head, tail, count;

    public ThreadSafeQueue() {
        this(DEFAULT_CAPACITY);
    }

    public ThreadSafeQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        elements = new Object[capacity];
    }

    public synchronized void enqueue(Object item) throws InterruptedException {
        while (isFull()) {
            wait();
        }
        elements[tail] = item;
        tail = (tail + 1) % elements.length;
        count++;
        notifyAll();
    }

    public synchronized Object dequeue() throws InterruptedException {
        while (isEmpty()) {
            wait();
        }
        Object item = elements[head];
        head = (head + 1) % elements.length;
        count--;
        notifyAll();
        return item;
    }

    public synchronized int size() {
        return count;
    }

    private boolean isFull() {
        return count == elements.length;
    }

    private boolean isEmpty() {
        return count == 0;
    }
}
