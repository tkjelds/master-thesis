@LinkedQueue.ThreadSafe
public final class LinkedQueue<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        private E value;
        private volatile Node<E> next;

        private Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    private Node<T> head;
    private Node<T> tail;

    public LinkedQueue() {
        Node<T> sentinel = new Node<>(null);
        head = sentinel;
        tail = sentinel;
    }

    /**
     * Adds a non-null value to the end of the queue.
     */
    public void enqueue(T value) {
        if (value == null) {
            throw new IllegalArgumentException("null values are not supported");
        }

        Node<T> node = new Node<>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    /**
     * Adds a non-null value to the end of this unbounded queue.
     */
    public boolean offer(T value) {
        enqueue(value);
        return true;
    }

    /**
     * Removes and returns the first value, or null if the queue is empty.
     */
    public T dequeue() {
        synchronized (headLock) {
            Node<T> next = head.next;
            if (next == null) {
                return null;
            }

            T value = next.value;
            next.value = null;
            head = next;
            return value;
        }
    }

    /**
     * Removes and returns the first value, or null if the queue is empty.
     */
    public T poll() {
        return dequeue();
    }

    /**
     * Returns the first value without removing it, or null if the queue is empty.
     */
    public T peek() {
        synchronized (headLock) {
            Node<T> next = head.next;
            return next == null ? null : next.value;
        }
    }

    /**
     * Returns whether the queue is empty.
     */
    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    /**
     * Returns the number of queued values, capped at Integer.MAX_VALUE.
     */
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<T> node = head.next;
                while (node != null) {
                    if (count == Integer.MAX_VALUE) {
                        return Integer.MAX_VALUE;
                    }
                    count++;
                    node = node.next;
                }
                return count;
            }
        }
    }
}
