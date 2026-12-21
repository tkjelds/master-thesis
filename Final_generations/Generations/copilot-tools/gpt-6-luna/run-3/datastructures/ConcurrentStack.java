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

    private final Object emptyLock = new Object();
    private volatile Node<T> top;

    public void push(T value) {
        while (true) {
            Node<T> observed = top;

            if (observed == null) {
                synchronized (emptyLock) {
                    if (top == null) {
                        top = new Node<T>(value, null);
                        return;
                    }
                }
            } else {
                synchronized (observed) {
                    if (top == observed) {
                        top = new Node<T>(value, observed);
                        return;
                    }
                }
            }
        }
    }

    public T pop() {
        while (true) {
            Node<T> observed = top;
            if (observed == null) {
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

    public T peek() {
        Node<T> observed = top;
        if (observed == null) {
            throw new IllegalStateException("Stack is empty");
        }
        return observed.value;
    }

    public boolean isEmpty() {
        return top == null;
    }

    public int size() {
        int count = 0;
        for (Node<T> node = top; node != null; node = node.next) {
            count++;
        }
        return count;
    }
}
