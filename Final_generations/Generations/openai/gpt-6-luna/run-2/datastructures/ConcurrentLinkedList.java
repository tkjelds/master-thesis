@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Node<E> head = new Node<E>(null);
    private Node<E> tail = head;

    /**
     * Inserts a value at the beginning of the list.
     */
    public void addFirst(E value) {
        Node<E> node = new Node<E>(value);

        synchronized (headLock) {
            synchronized (tailLock) {
                node.next = head.next;
                head.next = node;
                if (tail == head) {
                    tail = node;
                }
            }
        }
    }

    /**
     * Inserts a value at the end of the list.
     */
    public void addLast(E value) {
        Node<E> node = new Node<E>(value);

        synchronized (tailLock) {
            node.next = null;
            tail.next = node;
            tail = node;
        }
    }

    /**
     * Removes and returns the first value, or null if the list is empty.
     */
    public E removeFirst() {
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> first = head.next;
                if (first == null) {
                    return null;
                }

                head.next = first.next;
                if (tail == first) {
                    tail = head;
                }
                first.next = null;
                return first.value;
            }
        }
    }

    /**
     * Returns the first value, or null if the list is empty.
     */
    public E peekFirst() {
        Node<E> first = head.next;
        return first == null ? null : first.value;
    }

    /**
     * Returns whether the list contains a value equal to the argument.
     */
    public boolean contains(Object value) {
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> current = head.next;
                while (current != null) {
                    if (value == null ? current.value == null : value.equals(current.value)) {
                        return true;
                    }
                    current = current.next;
                }
                return false;
            }
        }
    }

    /**
     * Returns the number of values in the list.
     */
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<E> current = head.next;
                while (current != null) {
                    count++;
                    current = current.next;
                }
                return count;
            }
        }
    }

    /**
     * Returns whether the list is empty.
     */
    public boolean isEmpty() {
        return head.next == null;
    }

    /**
     * Removes all values from the list.
     */
    public void clear() {
        synchronized (headLock) {
            synchronized (tailLock) {
                Node<E> current = head.next;
                head.next = null;
                tail = head;

                while (current != null) {
                    Node<E> next = current.next;
                    current.next = null;
                    current = next;
                }
            }
        }
    }

    /**
     * Returns the values in list order as a new array.
     */
    public Object[] toArray() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<E> current = head.next;
                while (current != null) {
                    count++;
                    current = current.next;
                }

                Object[] result = new Object[count];
                current = head.next;
                for (int i = 0; i < count; i++) {
                    result[i] = current.value;
                    current = current.next;
                }
                return result;
            }
        }
    }
}
