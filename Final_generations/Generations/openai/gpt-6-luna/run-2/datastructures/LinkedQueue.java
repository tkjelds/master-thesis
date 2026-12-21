@LinkedQueue.ThreadSafe
public final class LinkedQueue<E> {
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

    private Node<E> head;
    private Node<E> tail;

    public LinkedQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    public void enqueue(E item) {
        if (item == null) {
            throw new IllegalArgumentException("null elements are not permitted");
        }

        Node<E> node = new Node<E>(item);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    public boolean offer(E item) {
        enqueue(item);
        return true;
    }

    /**
     * Removes and returns the front element, or null if the queue is empty.
     */
    public E dequeue() {
        synchronized (headLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }

            E item = next.item;
            head = next;
            next.item = null;
            return item;
        }
    }

    public E poll() {
        return dequeue();
    }

    /**
     * Returns the front element without removing it, or null if the queue is empty.
     */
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
