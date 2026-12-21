/**
 * An unbounded, thread-safe FIFO queue.
 *
 * Null elements are not allowed. Dequeue and peek return null when the queue
 * is empty; they do not wait for an element. Enqueue operations do not wait
 * for capacity, although allocation can fail with OutOfMemoryError.
 *
 * Enqueues and dequeues use separate locks, so they can proceed concurrently.
 */
@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T item;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Object enqueueLock = new Object();
    private final Object dequeueLock = new Object();

    // Head is a dummy node and is accessed only under dequeueLock.
    private Node<E> head;

    // Tail is accessed only under enqueueLock.
    private Node<E> tail;

    public ConcurrentQueue() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    /**
     * Appends an element to the queue.
     *
     * @throws NullPointerException if element is null
     */
    public void enqueue(E element) {
        if (element == null) {
            throw new NullPointerException("Null elements are not allowed");
        }

        Node<E> node = new Node<E>(element);
        synchronized (enqueueLock) {
            // The volatile write publishes the node to dequeuers.
            tail.next = node;
            tail = node;
        }
    }

    /**
     * Appends an element to the queue and returns true.
     *
     * @throws NullPointerException if element is null
     */
    public boolean offer(E element) {
        enqueue(element);
        return true;
    }

    /**
     * Removes and returns the oldest element, or null if the queue is empty.
     */
    public E dequeue() {
        synchronized (dequeueLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            E result = first.item;
            first.item = null;
            head = first;
            return result;
        }
    }

    /**
     * Removes and returns the oldest element, or null if the queue is empty.
     */
    public E poll() {
        return dequeue();
    }

    /**
     * Returns the oldest element without removing it, or null if empty.
     */
    public E peek() {
        synchronized (dequeueLock) {
            Node<E> first = head.next;
            return first == null ? null : first.item;
        }
    }

    /**
     * Returns whether the queue is empty at the time of the check.
     */
    public boolean isEmpty() {
        synchronized (dequeueLock) {
            return head.next == null;
        }
    }
}
