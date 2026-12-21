/**
 * An unbounded, thread-safe singly linked list.
 *
 * Null elements are not permitted. pollFirst, pollLast, and peekFirst return
 * null when the list is empty. removeFirst and removeLast instead throw
 * IllegalStateException when empty.
 *
 * Appending and removing from the front use separate locks and can proceed
 * concurrently. Operations that require a traversal or modification at an
 * arbitrary position obtain exclusive access to provide a consistent view.
 * Element equality methods must not call back into this list.
 */
@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        T value;
        volatile Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    /*
     * The gate permits multiple end operations at once, but excludes them
     * while a traversal or other exclusive operation is in progress.
     */
    private final Object gate = new Object();
    private int activeOperations;
    private int waitingExclusive;
    private boolean exclusive;

    // head is a dummy node; the first element, if any, is head.next.
    private Node<E> head;
    private Node<E> tail;

    public ConcurrentLinkedList() {
        Node<E> dummy = new Node<E>(null);
        head = dummy;
        tail = dummy;
    }

    private void enterOperation() {
        boolean interrupted = false;
        synchronized (gate) {
            while (exclusive || waitingExclusive != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            activeOperations++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveOperation() {
        synchronized (gate) {
            activeOperations--;
            if (activeOperations == 0) {
                gate.notifyAll();
            }
        }
    }

    private void enterExclusive() {
        boolean interrupted = false;
        synchronized (gate) {
            waitingExclusive++;
            while (exclusive || activeOperations != 0) {
                try {
                    gate.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            waitingExclusive--;
            exclusive = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void leaveExclusive() {
        synchronized (gate) {
            exclusive = false;
            gate.notifyAll();
        }
    }

    private void requireElement(E value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }

    public boolean add(E value) {
        addLast(value);
        return true;
    }

    public void addLast(E value) {
        requireElement(value);
        Node<E> node = new Node<E>(value);
        enterOperation();
        try {
            synchronized (tailLock) {
                tail.next = node;
                tail = node;
            }
        } finally {
            leaveOperation();
        }
    }

    public void addFirst(E value) {
        requireElement(value);
        Node<E> node = new Node<E>(value);
        enterExclusive();
        try {
            node.next = head.next;
            head.next = node;
            if (tail == head) {
                tail = node;
            }
        } finally {
            leaveExclusive();
        }
    }

    public E pollFirst() {
        enterOperation();
        try {
            synchronized (headLock) {
                Node<E> first = head.next;
                if (first == null) {
                    return null;
                }
                E value = first.value;
                head = first;
                first.value = null;
                return value;
            }
        } finally {
            leaveOperation();
        }
    }

    public E removeFirst() {
        E value = pollFirst();
        if (value == null) {
            throw new IllegalStateException("list is empty");
        }
        return value;
    }

    public E peekFirst() {
        enterOperation();
        try {
            synchronized (headLock) {
                Node<E> first = head.next;
                return first == null ? null : first.value;
            }
        } finally {
            leaveOperation();
        }
    }

    public E pollLast() {
        enterExclusive();
        try {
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
        } finally {
            leaveExclusive();
        }
    }

    public E removeLast() {
        E value = pollLast();
        if (value == null) {
            throw new IllegalStateException("list is empty");
        }
        return value;
    }

    public boolean isEmpty() {
        return peekFirst() == null;
    }

    public boolean contains(Object value) {
        if (value == null) {
            return false;
        }
        enterExclusive();
        try {
            Node<E> current = head.next;
            while (current != null) {
                if (value.equals(current.value)) {
                    return true;
                }
                current = current.next;
            }
            return false;
        } finally {
            leaveExclusive();
        }
    }

    /** Removes the first element equal to value, if one exists. */
    public boolean remove(Object value) {
        if (value == null) {
            return false;
        }
        enterExclusive();
        try {
            Node<E> previous = head;
            Node<E> current = previous.next;
            while (current != null) {
                if (value.equals(current.value)) {
                    previous.next = current.next;
                    if (tail == current) {
                        tail = previous;
                    }
                    return true;
                }
                previous = current;
                current = current.next;
            }
            return false;
        } finally {
            leaveExclusive();
        }
    }

    public E get(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("negative index");
        }
        enterExclusive();
        try {
            Node<E> current = head.next;
            int position = 0;
            while (current != null && position < index) {
                current = current.next;
                position++;
            }
            if (current == null) {
                throw new IndexOutOfBoundsException("index: " + index);
            }
            return current.value;
        } finally {
            leaveExclusive();
        }
    }

    /** Returns the number of elements, capped at Integer.MAX_VALUE. */
    public int size() {
        enterExclusive();
        try {
            int count = 0;
            Node<E> current = head.next;
            while (current != null) {
                if (count == Integer.MAX_VALUE) {
                    return count;
                }
                count++;
                current = current.next;
            }
            return count;
        } finally {
            leaveExclusive();
        }
    }

    /** Returns an atomic snapshot in list order. */
    public Object[] toArray() {
        enterExclusive();
        try {
            int count = 0;
            Node<E> current = head.next;
            while (current != null) {
                if (count == Integer.MAX_VALUE) {
                    throw new IllegalStateException("list is too large for an array");
                }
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
        } finally {
            leaveExclusive();
        }
    }

    public void clear() {
        Node<E> dummy = new Node<E>(null);
        enterExclusive();
        try {
            head = dummy;
            tail = dummy;
        } finally {
            leaveExclusive();
        }
    }
}
