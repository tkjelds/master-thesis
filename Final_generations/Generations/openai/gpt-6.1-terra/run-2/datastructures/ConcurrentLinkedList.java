@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    /*
     * Null elements are not permitted. Removal and peek operations return null
     * when the list is empty; they never wait for an element.
     *
     * The head node is a dummy. Head-side operations use headLock, while
     * addLast uses tailLock, so insertion at the tail and removal at the head
     * can proceed concurrently. Operations needing both locks acquire
     * headLock first.
     */
    private static final class Node<T> {
        T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentLinkedList() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    public void addFirst(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> node = new Node<E>(value);
        synchronized (headLock) {
            synchronized (tailLock) {
                node.next = head.next;
                if (node.next == null) {
                    tail = node;
                }
                head.next = node;
            }
        }
    }

    public void addLast(E value) {
        if (value == null) {
            throw new NullPointerException("value");
        }

        Node<E> node = new Node<E>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    public E removeFirst() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            E value = first.value;
            first.value = null;
            head = first;
            return value;
        }
    }

    public E removeLast() {
        synchronized (headLock) {
            synchronized (tailLock) {
                if (head == tail) {
                    return null;
                }

                Node<E> previous = head;
                while (previous.next != tail) {
                    previous = previous.next;
                }

                E value = tail.value;
                tail.value = null;
                previous.next = null;
                tail = previous;
                return value;
            }
        }
    }

    public E peekFirst() {
        synchronized (headLock) {
            Node<E> first = head.next;
            return first == null ? null : first.value;
        }
    }

    public E peekLast() {
        synchronized (headLock) {
            synchronized (tailLock) {
                return head == tail ? null : tail.value;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    /*
     * Returns the number of elements at a single instant during the call,
     * saturating at Integer.MAX_VALUE.
     */
    public int size() {
        synchronized (headLock) {
            Node<E> boundary;
            synchronized (tailLock) {
                boundary = tail;
            }

            int count = 0;
            Node<E> current = head;
            while (current != boundary) {
                current = current.next;
                if (count == Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
                count++;
            }
            return count;
        }
    }

    /*
     * Returns an independent, ordered snapshot. The elements themselves are
     * not copied. Throws IllegalStateException if the snapshot is too large
     * to represent with an int-sized array.
     */
    public Object[] toArray() {
        synchronized (headLock) {
            Node<E> boundary;
            synchronized (tailLock) {
                boundary = tail;
            }

            int count = 0;
            Node<E> current = head;
            while (current != boundary) {
                current = current.next;
                if (count == Integer.MAX_VALUE) {
                    throw new IllegalStateException("List is too large for an array");
                }
                count++;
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

    public void clear() {
        synchronized (headLock) {
            synchronized (tailLock) {
                head.next = null;
                tail = head;
            }
        }
    }
}
