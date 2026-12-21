@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        E value;
        volatile Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private Node<E> head = new Node<E>(null);
    private Node<E> tail = head;

    public void addFirst(E value) {
        add(0, value);
    }

    public void addLast(E value) {
        Node<E> node = new Node<E>(value);
        synchronized (tailLock) {
            tail.next = node;
            tail = node;
        }
    }

    public void add(int index, E value) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }

        synchronized (headLock) {
            Node<E> previous = head;
            for (int i = 0; i < index; i++) {
                previous = previous.next;
                if (previous == null) {
                    throw new IndexOutOfBoundsException();
                }
            }

            Node<E> node = new Node<E>(value);
            synchronized (tailLock) {
                node.next = previous.next;
                previous.next = node;
                if (tail == previous) {
                    tail = node;
                }
            }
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

    public E set(int index, E value) {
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
            E oldValue = node.value;
            node.value = value;
            return oldValue;
        }
    }

    public E removeFirst() {
        synchronized (headLock) {
            Node<E> first = head.next;
            if (first == null) {
                throw new IllegalStateException("List is empty");
            }
            E value = first.value;
            first.value = null;
            head = first;
            return value;
        }
    }

    public E remove(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException();
        }

        synchronized (headLock) {
            Node<E> previous = head;
            for (int i = 0; i < index; i++) {
                previous = previous.next;
                if (previous == null) {
                    throw new IndexOutOfBoundsException();
                }
            }

            Node<E> node = previous.next;
            if (node == null) {
                throw new IndexOutOfBoundsException();
            }

            synchronized (tailLock) {
                previous.next = node.next;
                if (tail == node) {
                    tail = previous;
                }
            }
            return node.value;
        }
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head.next == null;
        }
    }

    // Returns Integer.MAX_VALUE if the list contains more elements.
    public int size() {
        synchronized (headLock) {
            int count = 0;
            Node<E> node = head.next;
            while (node != null && count < Integer.MAX_VALUE) {
                count++;
                node = node.next;
            }
            return count;
        }
    }
}
