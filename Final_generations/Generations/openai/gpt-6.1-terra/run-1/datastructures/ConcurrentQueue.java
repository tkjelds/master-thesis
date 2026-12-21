/**
 * An unbounded concurrent FIFO queue.
 *
 * Null elements are not permitted. poll(), dequeue(), and peek() return null
 * when the queue is empty; they do not wait for an element.
 */
@ConcurrentQueue.ThreadSafe
public class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T item;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    // Accessed under headLock and tailLock, respectively.
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentQueue() {
        Node<E> sentinel = new Node<E>(null);
        head = sentinel;
        tail = sentinel;
    }

    public boolean offer(E item) {
        if (item == null) {
            throw new NullPointerException("Null elements are not permitted");
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
        return true;
    }

    public void enqueue(E item) {
        offer(item);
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

    public E dequeue() {
        return poll();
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
