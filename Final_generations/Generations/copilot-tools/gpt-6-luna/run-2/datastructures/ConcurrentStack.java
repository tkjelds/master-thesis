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

    private volatile Node<E> head;
    private final Object emptyLock = new Object();

    public void push(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        while (true) {
            Node<E> observed = head;

            if (observed == null) {
                synchronized (emptyLock) {
                    if (head == null) {
                        head = new Node<E>(value, null);
                        return;
                    }
                }
            } else {
                synchronized (observed) {
                    if (head != observed) {
                        continue;
                    }
                    head = new Node<E>(value, observed);
                    return;
                }
            }
        }
    }

    public E pop() {
        while (true) {
            Node<E> observed = head;

            if (observed == null) {
                synchronized (emptyLock) {
                    if (head == null) {
                        return null;
                    }
                }
            } else {
                synchronized (observed) {
                    if (head != observed) {
                        continue;
                    }
                    head = observed.next;
                    return observed.value;
                }
            }
        }
    }

    public E peek() {
        while (true) {
            Node<E> observed = head;

            if (observed == null) {
                synchronized (emptyLock) {
                    if (head == null) {
                        return null;
                    }
                }
            } else {
                synchronized (observed) {
                    if (head != observed) {
                        continue;
                    }
                    return observed.value;
                }
            }
        }
    }

    public boolean isEmpty() {
        return head == null;
    }
}
