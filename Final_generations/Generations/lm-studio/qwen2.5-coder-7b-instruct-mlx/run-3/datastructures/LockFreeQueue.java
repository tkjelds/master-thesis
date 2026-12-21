@LockFreeQueue.ThreadSafe
public class LockFreeQueue {
    @interface ThreadSafe {}

    private final Object[] elements;
    private int head = 0;
    private int tail = 0;

    public LockFreeQueue(int capacity) {
        elements = new Object[capacity];
    }

    public boolean enqueue(Object element) throws InterruptedException {
        while (true) {
            synchronized (this) {
                if (tail - head == elements.length) {
                    wait();
                } else {
                    break;
                }
            }
        }

        synchronized (this) {
            elements[tail % elements.length] = element;
            tail++;
            notifyAll();
        }

        return true;
    }

    public Object dequeue() throws InterruptedException {
        while (true) {
            synchronized (this) {
                if (head == tail) {
                    wait();
                } else {
                    break;
                }
            }
        }

        synchronized (this) {
            Object element = elements[head % elements.length];
            head++;
            notifyAll();
            return element;
        }
    }

    public int size() {
        synchronized (this) {
            return tail - head;
        }
    }

    public boolean isEmpty() {
        synchronized (this) {
            return head == tail;
        }
    }
}
