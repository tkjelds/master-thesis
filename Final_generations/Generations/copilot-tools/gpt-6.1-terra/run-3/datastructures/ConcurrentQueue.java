@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E value;
        volatile Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;
    private long enqueued;
    private long dequeued;

    public ConcurrentQueue() {
        head = new Node<E>(null);
        tail = head;
    }

    // Null elements are rejected; the queue has no fixed capacity.
    public boolean offer(E value) {
        if (value == null) {
            return false;
        }

        Node<E> node = new Node<E>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
            enqueued++;
        }
        return true;
    }

    public boolean enqueue(E value) {
        return offer(value);
    }

    // Returns null immediately when the queue is empty.
    public E poll() {
        synchronized (headLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }

            E value = next.value;
            next.value = null;
            head = next;
            dequeued++;
            return value;
        }
    }

    public E dequeue() {
        return poll();
    }

    public E peek() {
        synchronized (headLock) {
            Node<E> next = head.next;
            return next == null ? null : next.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    // Returns the exact size, capped at the largest int value.
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                long count = enqueued - dequeued;
                if (count < 0 || count > 2147483647L) {
                    return 2147483647;
                }
                return (int) count;
            }
        }
    }
}
