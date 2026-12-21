/**
 * A bounded FIFO queue. put and take block when the queue is full or empty,
 * respectively, and propagate interruption without changing the queue.
 * Null elements are not permitted.
 */
@ConcurrentBoundedQueue.ThreadSafe
public final class ConcurrentBoundedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final int capacity;
    private final Object putLock = new Object();
    private final Object takeLock = new Object();
    private final Object countLock = new Object();

    private volatile int count;
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentBoundedQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        head = tail = new Node<E>(null);
    }

    public void put(E item) throws InterruptedException {
        if (item == null) {
            throw new NullPointerException("item");
        }

        int previous;
        synchronized (putLock) {
            while (count == capacity) {
                putLock.wait();
            }

            Node<E> node = new Node<E>(item);
            tail.next = node;
            tail = node;

            synchronized (countLock) {
                previous = count;
                count = previous + 1;
            }

            if (previous + 1 < capacity) {
                putLock.notifyAll();
            }
        }

        if (previous == 0) {
            synchronized (takeLock) {
                takeLock.notifyAll();
            }
        }
    }

    public E take() throws InterruptedException {
        E item;
        int previous;
        synchronized (takeLock) {
            while (count == 0) {
                takeLock.wait();
            }

            Node<E> next = head.next;
            item = next.item;
            next.item = null;
            head = next;

            synchronized (countLock) {
                previous = count;
                count = previous - 1;
            }

            if (previous > 1) {
                takeLock.notifyAll();
            }
        }

        if (previous == capacity) {
            synchronized (putLock) {
                putLock.notifyAll();
            }
        }
        return item;
    }

    public int size() {
        return count;
    }

    public int capacity() {
        return capacity;
    }
}
