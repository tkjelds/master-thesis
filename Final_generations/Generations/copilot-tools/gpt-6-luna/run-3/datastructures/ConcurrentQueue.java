@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E item;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object enqueueLock = new Object();
    private final Object dequeueLock = new Object();

    private Node<E> head;
    private Node<E> tail;

    public ConcurrentQueue() {
        Node<E> sentinel = new Node<>(null);
        head = sentinel;
        tail = sentinel;
    }

    /**
     * Adds an element. Null elements are not permitted.
     */
    public void enqueue(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        Node<E> node = new Node<>(element);
        synchronized (enqueueLock) {
            tail.next = node;
            tail = node;
        }
    }

    /**
     * Returns and removes the next element, or null if the queue is empty.
     */
    public E dequeue() {
        synchronized (dequeueLock) {
            Node<E> next = head.next;
            if (next == null) {
                return null;
            }

            E element = next.item;
            next.item = null;
            head = next;
            return element;
        }
    }

    /**
     * Returns the next element without removing it, or null if the queue is empty.
     */
    public E peek() {
        synchronized (dequeueLock) {
            Node<E> next = head.next;
            return next == null ? null : next.item;
        }
    }

    public boolean isEmpty() {
        synchronized (dequeueLock) {
            return head.next == null;
        }
    }

    /**
     * Adds an element and returns true. Null elements are not permitted.
     */
    public boolean offer(E element) {
        enqueue(element);
        return true;
    }

    /**
     * Returns and removes the next element, or null if the queue is empty.
     */
    public E poll() {
        return dequeue();
    }
}
