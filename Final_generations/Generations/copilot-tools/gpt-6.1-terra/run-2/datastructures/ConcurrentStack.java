@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        final Node<E> next;

        Node(E value, Node<E> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final Node<E> sentinel = new Node<E>(null, null);
    private volatile Node<E> top = sentinel;

    // Null values are not supported. The stack has no fixed capacity.
    public void push(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        for (;;) {
            Node<E> observed = top;
            synchronized (observed) {
                if (top == observed) {
                    top = new Node<E>(value, observed);
                    return;
                }
            }
        }
    }

    // Empty-stack operations fail immediately rather than blocking.
    public E pop() {
        for (;;) {
            Node<E> observed = top;
            if (observed == sentinel) {
                throw new IllegalStateException("Stack is empty");
            }

            synchronized (observed) {
                if (top == observed) {
                    top = observed.next;
                    return observed.value;
                }
            }
        }
    }

    public E peek() {
        Node<E> observed = top;
        if (observed == sentinel) {
            throw new IllegalStateException("Stack is empty");
        }
        return observed.value;
    }

    public boolean isEmpty() {
        return top == sentinel;
    }
}
