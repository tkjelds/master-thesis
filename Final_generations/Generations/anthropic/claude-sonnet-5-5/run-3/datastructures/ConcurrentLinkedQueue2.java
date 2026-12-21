@ConcurrentLinkedQueue2.ThreadSafe
public class ConcurrentLinkedQueue2<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    // Two-lock queue: head and tail are protected by separate monitors,
    // so producers and consumers do not block each other in the common case.
    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    private Node<T> head; // dummy node; guarded by headLock
    private Node<T> tail; // last node; guarded by tailLock

    // Number of consumers blocked (or about to block) in take(); modified under headLock.
    private volatile int waiters = 0;

    public ConcurrentLinkedQueue2() {
        Node<T> dummy = new Node<T>(null);
        head = dummy;
        tail = dummy;
    }

    // Appends the element to the tail. Never blocks (unbounded queue).
    public void enqueue(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node<T> node = new Node<T>(value);
        synchronized (tailLock) {
            tail.next = node; // volatile write publishes the node
            tail = node;
        }
        // Volatile read after volatile write: either a consumer sees the new node
        // or we see the consumer's waiter registration.
        if (waiters > 0) {
            synchronized (headLock) {
                headLock.notifyAll();
            }
        }
    }

    public void offer(T value) {
        enqueue(value);
    }

    // Removes and returns the head element, or returns null if the queue is empty.
    public T dequeue() {
        synchronized (headLock) {
            return removeFirstLocked();
        }
    }

    public T poll() {
        return dequeue();
    }

    // Removes and returns the head element, blocking while the queue is empty.
    public T take() throws InterruptedException {
        synchronized (headLock) {
            T result = removeFirstLocked();
            if (result != null) {
                return result;
            }
            waiters++;
            try {
                while (head.next == null) {
                    headLock.wait();
                }
                return removeFirstLocked();
            } finally {
                waiters--;
            }
        }
    }

    // Returns the head element without removing it, or null if empty.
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

    // Must be called while holding headLock.
    private T removeFirstLocked() {
        Node<T> first = head.next;
        if (first == null) {
            return null;
        }
        T value = first.value;
        first.value = null; // first becomes the new dummy
        head = first;
        return value;
    }
}
