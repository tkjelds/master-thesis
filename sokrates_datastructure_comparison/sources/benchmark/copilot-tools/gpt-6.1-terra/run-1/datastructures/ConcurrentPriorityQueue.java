/**
 * Unbounded, thread-safe min-priority queue.
 *
 * Elements must be non-null and have a stable natural ordering.
 * Equal-priority elements are dequeued in insertion order.
 * Insertion takes O(n) time without contention; peek and removal take O(1).
 */
@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        volatile Node<T> next;
        volatile boolean removed;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final Node<E> head = new Node<E>(null, null);
    private final Object notEmpty = new Object();

    public boolean add(E value) {
        return offer(value);
    }

    public boolean offer(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> newNode = new Node<E>(value, null);
        for (;;) {
            Node<E> previous = head;
            Node<E> current = previous.next;

            while (current != null && current.value.compareTo(value) <= 0) {
                previous = current;
                current = current.next;
            }

            boolean inserted = false;
            synchronized (previous) {
                if (!previous.removed && previous.next == current) {
                    newNode.next = current;
                    previous.next = newNode;
                    inserted = true;
                }
            }

            if (inserted) {
                synchronized (notEmpty) {
                    notEmpty.notifyAll();
                }
                return true;
            }
        }
    }

    public E peek() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    public E poll() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            synchronized (first) {
                first.removed = true;
                head.next = first.next;
                return first.value;
            }
        }
    }

    /**
     * Waits while the queue is empty. Interruption while waiting throws
     * InterruptedException without removing an element.
     */
    public E take() throws InterruptedException {
        synchronized (notEmpty) {
            E value;
            while ((value = poll()) == null) {
                notEmpty.wait();
            }
            return value;
        }
    }

    public boolean isEmpty() {
        return head.next == null;
    }
}
