@ConcurrentList.ThreadSafe
public final class ConcurrentList<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<>(null);
    private final Object sizeLock = new Object();
    private int count;

    public void add(E value) {
        Node<E> current = head;
        synchronized (current) {
            while (current.next != null) {
                Node<E> next = current.next;
                synchronized (next) {
                    // Acquire the next node before releasing the current one.
                }
                Node<E> nextNode = current.next;
                synchronized (nextNode) {
                    // Keep the next node locked while advancing.
                }
                current = nextNode;
            }

            synchronized (sizeLock) {
                current.next = new Node<>(value);
                count++;
            }
        }
    }

    public void add(int index, E value) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<E> current = head;
        synchronized (current) {
            for (int i = 0; i < index; i++) {
                Node<E> next = current.next;
                if (next == null) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }

                synchronized (next) {
                    // The next node remains locked while current is released.
                }
                Node<E> nextNode = current.next;
                synchronized (nextNode) {
                    // Lock coupling protects the position as the traversal advances.
                }
                current = nextNode;
            }

            synchronized (sizeLock) {
                Node<E> inserted = new Node<>(value);
                inserted.next = current.next;
                current.next = inserted;
                count++;
            }
        }
    }

    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<E> current = head;
        synchronized (current) {
            for (int i = 0; i <= index; i++) {
                Node<E> next = current.next;
                if (next == null) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }

                synchronized (next) {
                    // The next node remains locked while current is released.
                }
                Node<E> nextNode = current.next;
                synchronized (nextNode) {
                    // Lock coupling protects the position as the traversal advances.
                }
                current = nextNode;
            }
            return current.value;
        }
    }

    public E remove(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<E> current = head;
        synchronized (current) {
            for (int i = 0; i < index; i++) {
                Node<E> next = current.next;
                if (next == null) {
                    throw new IndexOutOfBoundsException("index: " + index);
                }

                synchronized (next) {
                    // The next node remains locked while current is released.
                }
                Node<E> nextNode = current.next;
                synchronized (nextNode) {
                    // Lock coupling protects the position as the traversal advances.
                }
                current = nextNode;
            }

            Node<E> target = current.next;
            if (target == null) {
                throw new IndexOutOfBoundsException("index: " + index);
            }

            synchronized (target) {
                E value = target.value;
                synchronized (sizeLock) {
                    current.next = target.next;
                    count--;
                }
                return value;
            }
        }
    }

    public int size() {
        synchronized (sizeLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }
}
