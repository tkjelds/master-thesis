@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        final Node<E> next;

        Node(E value, Node<E> next) {
            this.value = value;
            this.next = next;
        }
    }

    private static final class State<E> {
        final Node<E> head;

        State(Node<E> head) {
            this.head = head;
        }
    }

    private volatile State<T> state = new State<T>(null);

    public void push(T value) {
        for (;;) {
            State<T> observed = state;
            synchronized (observed) {
                if (state == observed) {
                    state = new State<T>(new Node<T>(value, observed.head));
                    return;
                }
            }
            // A retry is needed only when another operation committed.
        }
    }

    public T pop() {
        for (;;) {
            State<T> observed = state;
            if (observed.head == null) {
                throw new IllegalStateException("Stack is empty");
            }
            synchronized (observed) {
                if (state == observed) {
                    state = new State<T>(observed.head.next);
                    return observed.head.value;
                }
            }
        }
    }

    public T peek() {
        State<T> observed = state;
        if (observed.head == null) {
            throw new IllegalStateException("Stack is empty");
        }
        return observed.head.value;
    }

    public boolean isEmpty() {
        return state.head == null;
    }
}
