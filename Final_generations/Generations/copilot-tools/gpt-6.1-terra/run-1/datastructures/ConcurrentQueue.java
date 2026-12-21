/**
 * An unbounded FIFO queue. Null elements are not permitted.
 * Empty polls and peeks return null immediately.
 */
@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentQueue() {
        head = new Node<E>(null);
        tail = head;
    }

    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
        return true;
    }

    public E poll() {
        synchronized (headLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }
            E item = next.item;
            next.item = null;
            head = next;
            return item;
        }
    }

    public E peek() {
        synchronized (headLock) {
            Node<E> next = head.next;
            return next == null ? null : next.item;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }
}
