@ConcurrentQueue.ThreadSafe
public final class ConcurrentQueue<T> {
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

    // head and tail refer to the queue's dummy node when the queue is empty.
    private Node<T> head;
    private Node<T> tail;

    public ConcurrentQueue() {
        Node<T> dummy = new Node<>(null);
        head = dummy;
        tail = dummy;
    }

    /**
     * Adds an element to the end of this unbounded queue.
     *
     * @throws NullPointerException if element is null
     */
    public void enqueue(T element) {
        if (element == null) {
            throw new NullPointerException("null elements are not supported");
        }

        Node<T> node = new Node<>(element);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    /**
     * Adds an element to the end of this unbounded queue.
     *
     * @return true
     * @throws NullPointerException if element is null
     */
    public boolean offer(T element) {
        enqueue(element);
        return true;
    }

    /**
     * Removes and returns the first element, or null if the queue is empty.
     */
    public T dequeue() {
        synchronized (headLock) {
            Node<T> next = head.next;
            if (next == null) {
                return null;
            }

            head = next;
            return next.value;
        }
    }

    /**
     * Removes and returns the first element, or null if the queue is empty.
     */
    public T poll() {
        return dequeue();
    }

    /**
     * Returns the first element without removing it, or null if the queue is empty.
     */
    public T peek() {
        synchronized (headLock) {
            Node<T> next = head.next;
            return next == null ? null : next.value;
        }
    }

    /**
     * Returns the number of elements present at one instant during this call.
     */
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<T> current = head.next;
                while (current != null) {
                    if (count < Integer.MAX_VALUE) {
                        count++;
                    }
                    current = current.next;
                }
                return count;
            }
        }
    }

    /**
     * Returns whether the queue is empty at one instant during this call.
     */
    public boolean isEmpty() {
        synchronized (headLock) {
            synchronized (tailLock) {
                return head.next == null;
            }
        }
    }
}
