/**
 * An unbounded concurrent stack. Null elements are not permitted.
 *
 * pop() and peek() return null when the stack is empty; they do not wait
 * for an element. Operations may contend for a node's monitor and may
 * retry after concurrent changes. No fairness guarantee is provided.
 */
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

    private final Node<E> empty = new Node<E>(null, null);
    private volatile Node<E> head = empty;

    public void push(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        for (;;) {
            Node<E> observed = head;
            synchronized (observed) {
                if (head == observed) {
                    head = new Node<E>(value, observed);
                    return;
                }
            }
        }
    }

    public E pop() {
        for (;;) {
            Node<E> observed = head;
            if (observed == empty) {
                return null;
            }

            synchronized (observed) {
                if (head == observed) {
                    head = observed.next;
                    return observed.value;
                }
            }
        }
    }

    public E peek() {
        Node<E> observed = head;
        return observed == empty ? null : observed.value;
    }

    public boolean isEmpty() {
        return head == empty;
    }
}
