@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    // Two-lock queue: enqueuers contend only on tailLock, dequeuers only on headLock.
    // head always points to a dummy node; the first real element is head.next.
    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<T> head; // guarded by headLock
    private Node<T> tail; // guarded by tailLock

    // Number of consumers currently blocked in dequeue(); modified only while holding headLock.
    private volatile int waiting = 0;

    public ConcurrentQueue() {
        Node<T> dummy = new Node<T>(null);
        head = dummy;
        tail = dummy;
    }

    /**
     * Appends an element to the tail of the queue. Never blocks (unbounded queue).
     * Null elements are rejected.
     */
    public void enqueue(T item) {
        if (item == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> node = new Node<T>(item);
        synchronized (tailLock) {
            tail.next = node; // volatile write publishes the node
            tail = node;
        }
        // Wake blocked consumers, if any. A consumer increments 'waiting' (under headLock)
        // before checking head.next, so either it sees our node or we see waiting > 0.
        if (waiting > 0) {
            synchronized (headLock) {
                headLock.notifyAll();
            }
        }
    }

    /**
     * Removes and returns the head element, blocking while the queue is empty.
     */
    public T dequeue() throws InterruptedException {
        synchronized (headLock) {
            waiting++;
            try {
                while (head.next == null) {
                    headLock.wait();
                }
            } finally {
                waiting--;
            }
            return removeFirst();
        }
    }

    /**
     * Removes and returns the head element, or returns null immediately if the queue is empty.
     */
    public T poll() {
        synchronized (headLock) {
            if (head.next == null) {
                return null;
            }
            return removeFirst();
        }
    }

    /**
     * Returns the head element without removing it, or null if the queue is empty.
     */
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

    // Must be called holding headLock with head.next != null.
    private T removeFirst() {
        Node<T> first = head.next;
        T value = first.value;
        first.value = null; // first becomes the new dummy
        head = first;
        return value;
    }
}
