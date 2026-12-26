@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        volatile Node<T> next;
        volatile boolean live = true;

        Node(T item) {
            this.item = item;
        }
    }

    private final Node<E> head = new Node<E>(null);

    /**
     * Inserts an element. The queue is unbounded, so this returns true unless
     * comparing elements throws an exception.
     *
     * @throws NullPointerException if element is null
     */
    public boolean offer(E element) {
        if (element == null) {
            throw new NullPointerException("element");
        }

        for (;;) {
            Node<E> predecessor = head;
            Node<E> current = predecessor.next;

            while (current != null && element.compareTo(current.item) > 0) {
                predecessor = current;
                current = current.next;
            }

            synchronized (predecessor) {
                if (!predecessor.live || predecessor.next != current) {
                    continue;
                }

                if (predecessor != head
                        && element.compareTo(predecessor.item) < 0) {
                    continue;
                }

                if (current != null && element.compareTo(current.item) > 0) {
                    continue;
                }

                Node<E> inserted = new Node<E>(element);
                inserted.next = current;
                predecessor.next = inserted;
                return true;
            }
        }
    }

    /**
     * Removes and returns the smallest element, or null if the queue is empty.
     */
    public E poll() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            synchronized (first) {
                head.next = first.next;
                first.live = false;
                return first.item;
            }
        }
    }

    /**
     * Returns the smallest element without removing it, or null if empty.
     */
    public E peek() {
        synchronized (head) {
            Node<E> first = head.next;
            return first == null ? null : first.item;
        }
    }

    public boolean isEmpty() {
        return peek() == null;
    }

    /**
     * Returns a weakly consistent count: concurrent insertions and removals
     * may be observed at different points during the traversal.
     */
    public int size() {
        int count = 0;
        Node<E> current = head.next;
        while (current != null) {
            count++;
            current = current.next;
        }
        return count;
    }
}
