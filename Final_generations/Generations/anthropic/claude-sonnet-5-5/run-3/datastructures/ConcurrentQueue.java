@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<T> {
    @interface ThreadSafe {}


    // Unbounded FIFO queue using the two-lock algorithm (Michael & Scott style).
    // - Producers synchronize only on tailLock.
    // - Consumers synchronize only on headLock.
    // - A dummy node keeps head and tail operations on separate nodes.
    // - enqueue never blocks (the queue is unbounded).
    // - dequeue blocks while the queue is empty; poll returns null instead.

    private static final class Node<E> {
        E value;                 // read/written by the consumer under headLock after publication
        volatile Node<E> next;   // volatile publishes the node to consumers

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    private Node<T> head; // dummy node; guarded by headLock
    private Node<T> tail; // last node; guarded by tailLock

    public ConcurrentQueue() {
        Node<T> dummy = new Node<T>(null);
        head = dummy;
        tail = dummy;
    }

    public void enqueue(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> node = new Node<T>(item);
        synchronized (tailLock) {
            tail.next = node; // volatile write publishes the node
            tail = node;
        }
        // Wake any waiting consumers. Acquiring headLock here ensures a consumer
        // that has checked emptiness but not yet waited cannot miss the signal.
        synchronized (headLock) {
            headLock.notifyAll();
        }
    }

    // Blocks until an element is available.
    public T dequeue() throws InterruptedException {
        synchronized (headLock) {
            while (head.next == null) {
                headLock.wait();
            }
            return removeFirst();
        }
    }

    // Returns null immediately if the queue is empty.
    public T poll() {
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            return removeFirst();
        }
    }

    // Waits up to timeoutMillis for an element; returns null on timeout.
    public T poll(long timeoutMillis) throws InterruptedException {
        synchronized (headLock) {
            if (head.next == null) {
                long deadline = System.currentTimeMillis() + timeoutMillis;
                long remaining = timeoutMillis;
                while (head.next == null) {
                    if (remaining <= 0) {
                        return null;
                    }
                    headLock.wait(remaining);
                    remaining = deadline - System.currentTimeMillis();
                }
            }
            return removeFirst();
        }
    }

    // Returns the first element without removing it, or null if empty.
    public T peek() {
        synchronized (headLock) {
            Node<T> first = head.next;
            return first == null ? null : first.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    // Must be called with headLock held and head.next != null.
    private T removeFirst() {
        Node<T> first = head.next;
        T value = first.value;
        first.value = null; // first becomes the new dummy
        head = first;
        return value;
    }
}
