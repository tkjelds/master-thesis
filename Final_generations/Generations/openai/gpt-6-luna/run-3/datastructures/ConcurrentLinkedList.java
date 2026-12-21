@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    private final Node<E> head = new Node<E>(null);

    /**
     * Adds a non-null element to the front of the list.
     */
    public void addFirst(E item) {
        requireNonNull(item);
        synchronized (head) {
            Node<E> node = new Node<E>(item);
            node.next = head.next;
            head.next = node;
        }
    }

    /**
     * Adds a non-null element to the end of the list.
     */
    public void addLast(E item) {
        requireNonNull(item);
        appendFrom(head, item);
    }

    private void appendFrom(Node<E> node, E item) {
        synchronized (node) {
            Node<E> next = node.next;
            if (next == null) {
                node.next = new Node<E>(item);
            } else {
                synchronized (next) {
                    appendFrom(next, item);
                }
            }
        }
    }

    /**
     * Removes and returns the first element, or returns null if the list is empty.
     */
    public E removeFirst() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }
            synchronized (first) {
                head.next = first.next;
                return first.item;
            }
        }
    }

    /**
     * Removes and returns the last element, or returns null if the list is empty.
     */
    public E removeLast() {
        return removeLastFrom(head);
    }

    private E removeLastFrom(Node<E> predecessor) {
        synchronized (predecessor) {
            Node<E> current = predecessor.next;
            if (current == null) {
                return null;
            }
            synchronized (current) {
                if (current.next == null) {
                    predecessor.next = null;
                    return current.item;
                }
                return removeLastFrom(current);
            }
        }
    }

    /**
     * Removes the first element equal to value.
     */
    public boolean remove(E value) {
        requireNonNull(value);
        return removeFrom(head, value);
    }

    private boolean removeFrom(Node<E> predecessor, E value) {
        synchronized (predecessor) {
            Node<E> current = predecessor.next;
            if (current == null) {
                return false;
            }
            synchronized (current) {
                if (value.equals(current.item)) {
                    predecessor.next = current.next;
                    return true;
                }
                return removeFrom(current, value);
            }
        }
    }

    /**
     * Returns whether the list contains an element equal to value.
     */
    public boolean contains(E value) {
        requireNonNull(value);
        return containsFrom(head, value);
    }

    private boolean containsFrom(Node<E> node, E value) {
        synchronized (node) {
            Node<E> next = node.next;
            if (next == null) {
                return false;
            }
            synchronized (next) {
                if (value.equals(next.item)) {
                    return true;
                }
                return containsFrom(next, value);
            }
        }
    }

    /**
     * Returns the element at index, or throws IndexOutOfBoundsException.
     */
    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        return getFrom(head, index);
    }

    private E getFrom(Node<E> node, int index) {
        synchronized (node) {
            Node<E> next = node.next;
            if (next == null) {
                throw new IndexOutOfBoundsException("index: " + index);
            }
            synchronized (next) {
                if (index == 0) {
                    return next.item;
                }
                return getFrom(next, index - 1);
            }
        }
    }

    /**
     * Returns the number of elements. The count is taken while the list is
     * held stable by locking its nodes in traversal order.
     */
    public int size() {
        return countFrom(head);
    }

    private int countFrom(Node<E> node) {
        synchronized (node) {
            Node<E> next = node.next;
            if (next == null) {
                return 0;
            }
            synchronized (next) {
                return 1 + countFrom(next);
            }
        }
    }

    public boolean isEmpty() {
        synchronized (head) {
            return head.next == null;
        }
    }

    private void requireNonNull(E item) {
        if (item == null) {
            throw new NullPointerException("null elements are not supported");
        }
    }
}
