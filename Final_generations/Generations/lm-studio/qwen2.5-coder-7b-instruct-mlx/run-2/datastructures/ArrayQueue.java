@ArrayQueue.ThreadSafe
public class ArrayQueue {
    @interface ThreadSafe {}

    private final Object[] items;
    private int takeIndex, putIndex, count;

    public ArrayQueue(int capacity) {
        items = new Object[capacity];
    }

    public synchronized void put(Object item) throws InterruptedException {
        while (count == items.length) {
            wait();
        }
        enqueue(item);
    }

    public synchronized Object take() throws InterruptedException {
        while (count == 0) {
            wait();
        }
        return dequeue();
    }

    private void enqueue(Object x) {
        items[putIndex] = x;
        putIndex = (putIndex + 1) % items.length;
        count++;
        notifyAll();
    }

    private Object dequeue() {
        Object x = items[takeIndex];
        items[takeIndex] = null;
        takeIndex = (takeIndex + 1) % items.length;
        count--;
        notifyAll();
        return x;
    }
}
