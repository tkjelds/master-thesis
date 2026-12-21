@LinkedQueue.ThreadSafe
public final class LinkedQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        volatile Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;

    public LinkedQueue() {
        Node<E> sentinel = new Node<E>(null);
        head = sentinel;
        tail = sentinel;
    }

    // The queue is unbounded; null elements are not permitted.
    public void enqueue(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> node = new Node<E>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    // Returns null immediately if the queue is empty.
    public E dequeue() {
        synchronized (headLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }
            head = next;
            return next.value;
        }
    }

    // Returns null immediately if the queue is empty.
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
}
