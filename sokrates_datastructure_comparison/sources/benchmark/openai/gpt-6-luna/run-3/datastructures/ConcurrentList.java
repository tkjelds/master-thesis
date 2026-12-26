@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        Node<T> next;
        boolean deleted;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null);

    public boolean add(E value) {
        restart:
        while (true) {
            Node<E> current = head;

            while (true) {
                Node<E> next;

                synchronized (current) {
                    if (current.deleted) {
                        continue restart;
                    }

                    next = current.next;
                    if (next == null) {
                        current.next = new Node<E>(value);
                        return true;
                    }
                }

                current = next;
            }
        }
    }

    public boolean remove(E value) {
        restart:
        while (true) {
            Node<E> current = head;

            while (true) {
                Node<E> next;

                synchronized (current) {
                    if (current.deleted) {
                        continue restart;
                    }
                    next = current.next;
                }

                if (next == null) {
                    return false;
                }

                if (equal(next.value, value)) {
                    synchronized (current) {
                        synchronized (next) {
                            if (current.deleted || next.deleted
                                    || current.next != next) {
                                continue restart;
                            }

                            next.deleted = true;
                            current.next = next.next;
                            return true;
                        }
                    }
                }

                current = next;
            }
        }
    }

    public boolean contains(E value) {
        restart:
        while (true) {
            Node<E> current = head;

            while (true) {
                Node<E> next;

                synchronized (current) {
                    if (current.deleted) {
                        continue restart;
                    }
                    next = current.next;
                }

                if (next == null) {
                    return false;
                }

                if (equal(next.value, value)) {
                    synchronized (current) {
                        synchronized (next) {
                            if (current.deleted || next.deleted
                                    || current.next != next) {
                                continue restart;
                            }
                            return true;
                        }
                    }
                }

                current = next;
            }
        }
    }

    private static boolean equal(Object first, Object second) {
        return first == second || (first != null && first.equals(second));
    }
}
