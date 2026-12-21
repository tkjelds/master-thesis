import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

@DelayQueue.ThreadSafe
public class DelayQueue<E> {
    @interface ThreadSafe {}

    private static final int DEFAULT_CAPACITY = 10;
    private E[] items;
    private int head;
    private int tail;
    private int size;
    private ReentrantLock lock = new ReentrantLock();
    private Condition notEmpty = lock.newCondition();

    @SuppressWarnings("unchecked")
    public DelayQueue() {
        items = (E[]) new Object[DEFAULT_CAPACITY];
    }

    public void put(E item) throws InterruptedException {
        lock.lock();
        try {
            while (isFull()) {
                notEmpty.await();
            }
            enqueue(item);
        } finally {
            lock.unlock();
        }
    }

    public E take() throws InterruptedException {
        lock.lock();
        try {
            while (isEmpty()) {
                notEmpty.await();
            }
            return dequeue();
        } finally {
            lock.unlock();
        }
    }

    @SuppressWarnings("unchecked")
    private void enqueue(E item) {
        items[tail] = item;
        tail = (tail + 1) % items.length;
        size++;
    }

    private E dequeue() {
        E item = items[head];
        items[head] = null;
        head = (head + 1) % items.length;
        size--;
        notEmpty.signalAll();
        return item;
    }

    private boolean isFull() {
        return size == items.length;
    }

    private boolean isEmpty() {
        return size == 0;
    }
}
