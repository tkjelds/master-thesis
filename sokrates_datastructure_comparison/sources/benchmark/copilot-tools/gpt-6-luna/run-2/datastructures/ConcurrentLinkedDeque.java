@ConcurrentLinkedDeque.ThreadSafe
public final class ConcurrentLinkedDeque<E> {
    @interface ThreadSafe {}

    private static final Object ORDER_LOCK = new Object();
    private static long nextOrder;

    private static final class Node {
        final Object value;
        final long order;
        volatile Node prev;
        volatile Node next;

        Node(Object value) {
            this.value = value;
            synchronized (ORDER_LOCK) {
                this.order = nextOrder++;
            }
        }
    }

    private interface Operation<T> {
        T run();
    }

    private final Node head = new Node(null);
    private final Node tail = new Node(null);

    public ConcurrentLinkedDeque() {
        head.next = tail;
        tail.prev = head;
    }

    public void addFirst(E value) {
        if (value == null) {
            throw new NullPointerException();
        }

        final Node inserted = new Node(value);
        for (;;) {
            final Node first = head.next;
            Boolean success = withLocks(
                orderedLocks(head, first, null),
                0,
                new Operation<Boolean>() {
                    public Boolean run() {
                        if (head.next != first) {
                            return false;
                        }
                        inserted.prev = head;
                        inserted.next = first;
                        first.prev = inserted;
                        head.next = inserted;
                        return true;
                    }
                }
            );
            if (success) {
                return;
            }
        }
    }

    public void addLast(E value) {
        if (value == null) {
            throw new NullPointerException();
        }

        final Node inserted = new Node(value);
        for (;;) {
            final Node last = tail.prev;
            Boolean success = withLocks(
                orderedLocks(tail, last, null),
                0,
                new Operation<Boolean>() {
                    public Boolean run() {
                        if (tail.prev != last) {
                            return false;
                        }
                        inserted.prev = last;
                        inserted.next = tail;
                        last.next = inserted;
                        tail.prev = inserted;
                        return true;
                    }
                }
            );
            if (success) {
                return;
            }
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

    public E pollFirst() {
        for (;;) {
            final Node first = head.next;
            if (first == tail) {
                Boolean empty = withLocks(
                    orderedLocks(head, tail, null),
                    0,
                    new Operation<Boolean>() {
                        public Boolean run() {
                            return head.next == tail;
                        }
                    }
                );
                if (empty) {
                    return null;
                }
                continue;
            }

            final Node next = first.next;
            if (next == null) {
                continue;
            }

            Boolean success = withLocks(
                orderedLocks(head, first, next),
                0,
                new Operation<Boolean>() {
                    public Boolean run() {
                        if (head.next != first || first.next != next) {
                            return false;
                        }
                        head.next = next;
                        next.prev = head;
                        first.prev = null;
                        first.next = null;
                        return true;
                    }
                }
            );
            if (success) {
                return element(first);
            }
        }
    }

    public E pollLast() {
        for (;;) {
            final Node last = tail.prev;
            if (last == head) {
                Boolean empty = withLocks(
                    orderedLocks(head, tail, null),
                    0,
                    new Operation<Boolean>() {
                        public Boolean run() {
                            return tail.prev == head;
                        }
                    }
                );
                if (empty) {
                    return null;
                }
                continue;
            }

            final Node prev = last.prev;
            if (prev == null) {
                continue;
            }

            Boolean success = withLocks(
                orderedLocks(tail, last, prev),
                0,
                new Operation<Boolean>() {
                    public Boolean run() {
                        if (tail.prev != last || last.prev != prev) {
                            return false;
                        }
                        prev.next = tail;
                        tail.prev = prev;
                        last.prev = null;
                        last.next = null;
                        return true;
                    }
                }
            );
            if (success) {
                return element(last);
            }
        }
    }

    public E removeFirst() {
        E value = pollFirst();
        if (value == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return value;
    }

    public E removeLast() {
        E value = pollLast();
        if (value == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return value;
    }

    public E peekFirst() {
        for (;;) {
            final Node first = head.next;
            Boolean result = withLocks(
                orderedLocks(head, first, null),
                0,
                new Operation<Boolean>() {
                    public Boolean run() {
                        if (head.next != first) {
                            return false;
                        }
                        return true;
                    }
                }
            );
            if (result) {
                return first == tail ? null : element(first);
            }
        }
    }

    public E peekLast() {
        for (;;) {
            final Node last = tail.prev;
            Boolean result = withLocks(
                orderedLocks(tail, last, null),
                0,
                new Operation<Boolean>() {
                    public Boolean run() {
                        if (tail.prev != last) {
                            return false;
                        }
                        return true;
                    }
                }
            );
            if (result) {
                return last == head ? null : element(last);
            }
        }
    }

    public E getFirst() {
        E value = peekFirst();
        if (value == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return value;
    }

    public E getLast() {
        E value = peekLast();
        if (value == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return value;
    }

    public boolean isEmpty() {
        return peekFirst() == null;
    }

    @SuppressWarnings("unchecked")
    private E element(Node node) {
        return (E) node.value;
    }

    private static Node[] orderedLocks(Node first, Node second, Node third) {
        Node[] locks = new Node[3];
        int count = 0;

        if (first != null) {
            locks[count++] = first;
        }
        if (second != null && second != first) {
            locks[count++] = second;
        }
        if (third != null && third != first && third != second) {
            locks[count++] = third;
        }

        for (int i = 1; i < count; i++) {
            Node current = locks[i];
            int j = i - 1;
            while (j >= 0 && locks[j].order > current.order) {
                locks[j + 1] = locks[j];
                j--;
            }
            locks[j + 1] = current;
        }

        Node[] result = new Node[count];
        for (int i = 0; i < count; i++) {
            result[i] = locks[i];
        }
        return result;
    }

    private <T> T withLocks(Node[] locks, int index, Operation<T> operation) {
        if (index == locks.length) {
            return operation.run();
        }
        synchronized (locks[index]) {
            return withLocks(locks, index + 1, operation);
        }
    }
}
