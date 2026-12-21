@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        final Node<T> next;

        Node(T value, Node<T> next) {
            this.value = value;
            this.next = next;
        }
    }

    private volatile Node<E> top;
    private final Object emptyMonitor = new Object();

    /**
     * Pushes a non-null value onto the stack.
     *
     * @throws IllegalArgumentException if value is null
     */
    public void push(E value) {
        if (value == null) {
            throw new IllegalArgumentException("Stack values must not be null");
        }

        for (;;) {
            Node<E> observed = top;
            Object monitor = observed == null ? emptyMonitor : observed;

            synchronized (monitor) {
                if (top != observed) {
                    continue;
                }
                top = new Node<E>(value, observed);
                return;
            }
        }
    }

    /**
     * Removes and returns the top value, or returns null if the stack is empty.
     */
    public E pop() {
        for (;;) {
            Node<E> observed = top;

            if (observed == null) {
                synchronized (emptyMonitor) {
                    if (top != null) {
                        continue;
                    }
                    return null;
                }
            }

            synchronized (observed) {
                if (top != observed) {
                    continue;
                }
                top = observed.next;
                return observed.value;
            }
        }
    }

    /**
     * Returns the top value without removing it, or null if the stack is empty.
     */
    public E peek() {
        Node<E> observed = top;
        return observed == null ? null : observed.value;
    }

    /**
     * Returns whether the stack is empty.
     */
    public boolean isEmpty() {
        return top == null;
    }

    /**
     * Returns the number of values present at the instant the top was read.
     */
    public int size() {
        Node<E> observed = top;
        int count = 0;
        for (Node<E> node = observed; node != null; node = node.next) {
            count++;
        }
        return count;
    }
}
