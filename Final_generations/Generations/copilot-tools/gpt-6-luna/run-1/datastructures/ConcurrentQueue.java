@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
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
        Node<E> sentinel = new Node<>(null);
        head = sentinel;
        tail = sentinel;
    }

    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException("Queue does not accept null elements");
        }

        Node<E> node = new Node<>(item);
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

            head = next;
            return next.item;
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
