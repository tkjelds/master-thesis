@ArrayQueue.ThreadSafe
public class ArrayQueue {
    @interface ThreadSafe {}

    private final int capacity;
    private final Object[] queue;
    private int head = 0;
    private int tail = 0;
    private final Object lock = new Object();

    public ArrayQueue(int capacity) {
        this.capacity = capacity;
        this.queue = new Object[capacity];
    }

    public void enqueue(Object item) throws InterruptedException {
        synchronized (lock) {
            while (isFull()) {
                lock.wait();
            }
            queue[tail] = item;
            tail = (tail + 1) % capacity;
            lock.notifyAll();
        }
    }

    public Object dequeue() throws InterruptedException {
        synchronized (lock) {
            while (isEmpty()) {
                lock.wait();
            }
            Object item = queue[head];
            head = (head + 1) % capacity;
            lock.notifyAll();
            return item;
        }
    }

    public boolean isFull() {
        return (tail + 1) % capacity == head;
    }

    public boolean isEmpty() {
        return head == tail;
    }
}
