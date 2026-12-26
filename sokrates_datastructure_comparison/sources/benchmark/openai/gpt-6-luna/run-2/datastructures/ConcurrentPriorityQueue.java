@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<E>> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        volatile Node<T> next;
        volatile boolean removed;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null);

    /**
     * Inserts a value in natural order. Equal values are placed after values
     * already present when the insertion position is found.
     */
    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> inserted = new Node<E>(value);

        for (;;) {
            Node<E> predecessor = head;
            Node<E> current = predecessor.next;

            while (current != null && current.value.compareTo(value) <= 0) {
                predecessor = current;
                current = current.next;
            }

            synchronized (predecessor) {
                if (predecessor.removed || predecessor.next != current) {
                    continue;
                }

                inserted.next = current;
                predecessor.next = inserted;
                return true;
            }
        }
    }

    /**
     * Removes and returns the smallest value, or null if the queue is empty.
     */
    public E poll() {
        for (;;) {
            synchronized (head) {
                Node<E> first = head.next;
                if (first == null) {
                    return null;
                }

                synchronized (first) {
                    if (head.next != first || first.removed) {
                        continue;
                    }

                    first.removed = true;
                    head.next = first.next;
                    return first.value;
                }
            }
        }
    }

    /**
     * Returns the smallest value without removing it, or null if empty.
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
