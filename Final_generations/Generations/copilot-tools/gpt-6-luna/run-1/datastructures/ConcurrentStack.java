@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        private final E value;
        private final Node<E> next;

        private Node(E value, Node<E> next) {
            this.value = value;
            this.next = next;
        }
    }

    private final Object emptyLock = new Object();
    private volatile Node<T> head;

    public ConcurrentStack() {
    }

    public void push(T value) {
        if (value == null) {
            throw new IllegalArgumentException("null values are not supported");
        }

        while (true) {
            Node<T> observed = head;

            if (observed == null) {
                synchronized (emptyLock) {
                    if (head == null) {
                        head = new Node<>(value, null);
                        return;
                    }
                }
            } else {
                synchronized (observed) {
                    if (head == observed) {
                        head = new Node<>(value, observed);
                        return;
                    }
                }
            }
        }
    }

    public T pop() {
        while (true) {
            Node<T> observed = head;

            if (observed == null) {
                synchronized (emptyLock) {
                    if (head == null) {
                        return null;
                    }
                }
            } else {
                synchronized (observed) {
                    if (head == observed) {
                        head = observed.next;
                        return observed.value;
                    }
                }
            }
        }
    }

    public T peek() {
        Node<T> observed = head;
        return observed == null ? null : observed.value;
    }

    public boolean isEmpty() {
        return head == null;
    }
}
