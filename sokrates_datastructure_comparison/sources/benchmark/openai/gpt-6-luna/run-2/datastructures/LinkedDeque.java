@LinkedDeque.ThreadSafe
public final class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        Node<T> previous;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    public static final class EmptyDequeException extends RuntimeException {
        public EmptyDequeException() {
            super("The deque is empty");
        }
    }

    private final Object lock = new Object();
    private final Node<E> head = new Node<E>(null);
    private final Node<E> tail = new Node<E>(null);
    private int count;

    public LinkedDeque() {
        head.next = tail;
        tail.previous = head;
    }

    public void addFirst(E value) {
        requireNonNull(value);
        synchronized (lock) {
            Node<E> node = new Node<E>(value);
            Node<E> first = head.next;

            node.previous = head;
            node.next = first;
            head.next = node;
            first.previous = node;
            count++;
        }
    }

    public void addLast(E value) {
        requireNonNull(value);
        synchronized (lock) {
            Node<E> node = new Node<E>(value);
            Node<E> last = tail.previous;

            node.previous = last;
            node.next = tail;
            last.next = node;
            tail.previous = node;
            count++;
        }
    }

    public boolean offerFirst(E value) {
        addFirst(value);
        return true;
    }

    public boolean offerLast(E value) {
        addLast(value);
        return true;
    }

    public E removeFirst() {
        synchronized (lock) {
            if (count == 0) {
                throw new EmptyDequeException();
            }
            return unlink(head.next);
        }
    }

    public E removeLast() {
        synchronized (lock) {
            if (count == 0) {
                throw new EmptyDequeException();
            }
            return unlink(tail.previous);
        }
    }

    public E pollFirst() {
        synchronized (lock) {
            return count == 0 ? null : unlink(head.next);
        }
    }

    public E pollLast() {
        synchronized (lock) {
            return count == 0 ? null : unlink(tail.previous);
        }
    }

    public E getFirst() {
        synchronized (lock) {
            if (count == 0) {
                throw new EmptyDequeException();
            }
            return head.next.value;
        }
    }

    public E getLast() {
        synchronized (lock) {
            if (count == 0) {
                throw new EmptyDequeException();
            }
            return tail.previous.value;
        }
    }

    public E peekFirst() {
        synchronized (lock) {
            return count == 0 ? null : head.next.value;
        }
    }

    public E peekLast() {
        synchronized (lock) {
            return count == 0 ? null : tail.previous.value;
        }
    }

    public int size() {
        synchronized (lock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (lock) {
            return count == 0;
        }
    }

    public void clear() {
        synchronized (lock) {
            head.next = tail;
            tail.previous = head;
            count = 0;
        }
    }

    public Object[] toArray() {
        synchronized (lock) {
            Object[] result = new Object[count];
            Node<E> current = head.next;
            int index = 0;

            while (current != tail) {
                result[index++] = current.value;
                current = current.next;
            }
            return result;
        }
    }

    private E unlink(Node<E> node) {
        Node<E> previous = node.previous;
        Node<E> next = node.next;

        previous.next = next;
        next.previous = previous;
        node.previous = null;
        node.next = null;
        count--;
        return node.value;
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException("Null elements are not supported");
        }
    }
}
