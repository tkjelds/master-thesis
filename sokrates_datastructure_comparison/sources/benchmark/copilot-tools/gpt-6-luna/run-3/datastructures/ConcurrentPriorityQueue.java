@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        volatile Node<T> next;
        boolean removed;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final Node<E> head = new Node<>(null, null);

    /**
     * Inserts a value. The queue is unbounded, and the lowest natural-order
     * value is returned first. Values must not be null or change priority
     * while queued.
     */
    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        for (;;) {
            Node<E> predecessor = head;
            Node<E> current = predecessor.next;

            while (current != null && current.value.compareTo(value) < 0) {
                predecessor = current;
                current = current.next;
            }

            synchronized (predecessor) {
                if (predecessor.removed || predecessor.next != current) {
                    continue;
                }

                predecessor.next = new Node<>(value, current);
                return true;
            }
        }
    }

    /**
     * Removes and returns the lowest-priority value, or null if empty.
     */
    public E poll() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            synchronized (first) {
                head.next = first.next;
                first.removed = true;
                return first.value;
            }
        }
    }

    /**
     * Returns the lowest-priority value without removing it, or null if empty.
     */
    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    /**
     * Returns whether the queue is empty.
     */
    public boolean isEmpty() {
        return head.next == null;
    }
}
