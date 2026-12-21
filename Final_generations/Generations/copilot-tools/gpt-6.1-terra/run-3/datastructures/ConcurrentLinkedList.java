@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        volatile Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Node<E> head = new Node<E>(null);
    private Node<E> tail = head;

    public void add(E value) {
        addLast(value);
    }

    public void addFirst(E value) {
        requireValue(value);
        Node<E> node = new Node<E>(value);

        synchronized (headLock) {
            if (head.next == null) {
                synchronized (tailLock) {
                    node.next = head.next;
                    head.next = node;
                    if (node.next == null) {
                        tail = node;
                    }
                }
            } else {
                node.next = head.next;
                head.next = node;
            }
        }
    }

    public void addLast(E value) {
        requireValue(value);
        Node<E> node = new Node<E>(value);

        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    // Empty-list removals and peeks return null; null elements are not allowed.
    public E removeFirst() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                return null;
            }

            Node<E> next = first.next;
            if (next == null) {
                synchronized (tailLock) {
                    next = first.next;
                    head.next = next;
                    if (next == null) {
                        tail = head;
                    }
                }
            } else {
                head.next = next;
            }
            return first.value;
        }
    }

    public E removeLast() {
        synchronized (headLock) {
            synchronized (tailLock) {
                if (head.next == null) {
                    return null;
                }

                Node<E> previous = head;
                while (previous.next != tail) {
                    previous = previous.next;
                }

                E value = tail.value;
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
        synchronized (tailLock) {
            return tail == head ? null : tail.value;
        }
    }

    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }

        synchronized (headLock) {
            Node<E> node = head.next;
            for (int i = 0; i < index && node != null; i++) {
                node = node.next;
            }
            if (node == null) {
                throw new IndexOutOfBoundsException();
            }
            return node.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<E> node = head.next;
                while (node != null) {
                    if (count == Integer.MAX_VALUE) {
                        return count;
                    }
                    count++;
                    node = node.next;
                }
                return count;
            }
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

    private void requireValue(E value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }
}
