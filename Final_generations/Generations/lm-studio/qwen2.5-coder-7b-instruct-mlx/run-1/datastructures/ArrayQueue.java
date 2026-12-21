@ArrayQueue.ThreadSafe
public class ArrayQueue {
    @interface ThreadSafe {}

    private final Object[] queue;
    private int head, tail, size;

    public ArrayQueue(int capacity) {
        this.queue = new Object[capacity];
        this.head = 0;
        this.tail = 0;
        this.size = 0;
    }

    public synchronized void enqueue(Object item) throws InterruptedException {
        while (isFull()) {
            wait();
        }
        queue[tail] = item;
        tail = (tail + 1) % queue.length;
        size++;
        notifyAll();
    }

    public synchronized Object dequeue() throws InterruptedException {
        while (isEmpty()) {
            wait();
        }
        Object item = queue[head];
        head = (head + 1) % queue.length;
        size--;
        notifyAll();
        return item;
    }

    public synchronized int size() {
        return size;
    }

    private boolean isFull() {
        return size == queue.length;
    }

    private boolean isEmpty() {
        return size == 0;
    }
}
