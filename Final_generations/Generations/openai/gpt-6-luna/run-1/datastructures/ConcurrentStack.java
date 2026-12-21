@ConcurrentStack.ThreadSafe
public final class ConcurrentStack<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        final Node<E> next;
        final boolean sentinel;

        Node(E value, Node<E> next, boolean sentinel) {
            this.value = value;
            this.next = next;
            this.sentinel = sentinel;
        }
    }

    private final Node<T> emptyNode = new Node<T>(null, null, true);
    private volatile Node<T> head = emptyNode;

    public ConcurrentStack() {
    }

    public void push(T value) {
        for (;;) {
            Node<T> observed = head;
            synchronized (observed) {
                if (head != observed) {
                    continue;
                }
                head = new Node<T>(value, observed, false);
                return;
            }
        }
    }

    public T pop() {
        for (;;) {
            Node<T> observed = head;
            synchronized (observed) {
                if (head != observed) {
                    continue;
                }
                if (observed.sentinel) {
                    throw new IllegalStateException("Stack is empty");
                }
                head = observed.next;
                return observed.value;
            }
        }
    }

    public T peek() {
        Node<T> observed = head;
        if (observed.sentinel) {
            throw new IllegalStateException("Stack is empty");
        }
        return observed.value;
    }

    public boolean isEmpty() {
        return head.sentinel;
    }

    public int size() {
        Node<T> observed = head;
        int count = 0;
        while (!observed.sentinel) {
            count++;
            observed = observed.next;
        }
        return count;
    }
}
