@ConcurrentLinkedList.ThreadSafe
public final class ConcurrentLinkedList<E> {
    @interface ThreadSafe {}

    private static final Object ORDER_LOCK = new Object();
    private static long nextOrder;

    private static long newOrder() {
        synchronized (ORDER_LOCK) {
            return nextOrder++;
        }
    }

    private static final class Node<T> {
        final long order = newOrder();
        final T value;
        volatile Node<T> next;
        volatile Node<T> prev;

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<E> head = new Node<E>(null);
    private final Node<E> tail = new Node<E>(null);
    private final Object sizeLock = new Object();
    private int count;

    public ConcurrentLinkedList() {
        head.next = tail;
        tail.prev = head;
    }

    private static void runWithLocks(Node<?>[] nodes, int length, int index,
                                     Runnable action) {
        if (index == length) {
            action.run();
            return;
        }
        synchronized (nodes[index]) {
            runWithLocks(nodes, length, index + 1, action);
        }
    }

    private static void runWithLocks(Node<?>[] nodes, Runnable action) {
        int length = 0;
        for (Node<?> node : nodes) {
            if (node == null) {
                continue;
            }
            boolean duplicate = false;
            for (int i = 0; i < length; i++) {
                if (nodes[i] == node) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                nodes[length++] = node;
            }
        }

        for (int i = 1; i < length; i++) {
            Node<?> node = nodes[i];
            int j = i - 1;
            while (j >= 0 && nodes[j].order > node.order) {
                nodes[j + 1] = nodes[j];
                j--;
            }
            nodes[j + 1] = node;
        }

        runWithLocks(nodes, length, 0, action);
    }

    private void incrementCount() {
        synchronized (sizeLock) {
            count++;
        }
    }

    private void decrementCount() {
        synchronized (sizeLock) {
            count--;
        }
    }

    public void addFirst(E value) {
        Node<E> added = new Node<E>(value);
        for (;;) {
            Node<E> first = head.next;
            final Node<E> observedFirst = first;
            final boolean[] completed = { false };

            runWithLocks(new Node<?>[] { head, observedFirst }, new Runnable() {
                public void run() {
                    if (head.next != observedFirst) {
                        return;
                    }
                    added.prev = head;
                    added.next = observedFirst;
                    observedFirst.prev = added;
                    head.next = added;
                    incrementCount();
                    completed[0] = true;
                }
            });

            if (completed[0]) {
                return;
            }
        }
    }

    public void addLast(E value) {
        Node<E> added = new Node<E>(value);
        for (;;) {
            Node<E> last = tail.prev;
            final Node<E> observedLast = last;
            final boolean[] completed = { false };

            runWithLocks(new Node<?>[] { observedLast, tail }, new Runnable() {
                public void run() {
                    if (tail.prev != observedLast) {
                        return;
                    }
                    added.prev = observedLast;
                    added.next = tail;
                    observedLast.next = added;
                    tail.prev = added;
                    incrementCount();
                    completed[0] = true;
                }
            });

            if (completed[0]) {
                return;
            }
        }
    }

    public E removeFirst() {
        for (;;) {
            Node<E> first = head.next;
            if (first == tail) {
                return null;
            }
            Node<E> next = first.next;
            final Node<E> observedFirst = first;
            final Node<E> observedNext = next;
            final Object[] result = new Object[1];
            final boolean[] completed = { false };

            runWithLocks(new Node<?>[] { head, observedFirst, observedNext },
                    new Runnable() {
                public void run() {
                    if (head.next != observedFirst
                            || observedFirst.next != observedNext) {
                        return;
                    }
                    head.next = observedNext;
                    observedNext.prev = head;
                    observedFirst.next = null;
                    observedFirst.prev = null;
                    result[0] = observedFirst.value;
                    decrementCount();
                    completed[0] = true;
                }
            });

            if (completed[0]) {
                @SuppressWarnings("unchecked")
                E value = (E) result[0];
                return value;
            }
        }
    }

    public E removeLast() {
        for (;;) {
            Node<E> last = tail.prev;
            if (last == head) {
                return null;
            }
            final Node<E> observedLast = last;
            final Object[] result = new Object[1];
            final boolean[] completed = { false };

            runWithLocks(new Node<?>[] { observedLast, tail }, new Runnable() {
                public void run() {
                    if (tail.prev != observedLast
                            || observedLast.next != tail) {
                        return;
                    }
                    Node<E> previous = observedLast.prev;
                    observedLast.prev = null;
                    observedLast.next = null;
                    previous.next = tail;
                    tail.prev = previous;
                    result[0] = observedLast.value;
                    decrementCount();
                    completed[0] = true;
                }
            });

            if (completed[0]) {
                @SuppressWarnings("unchecked")
                E value = (E) result[0];
                return value;
            }
        }
    }

    public E peekFirst() {
        Node<E> first = head.next;
        if (first == tail) {
            return null;
        }
        final Object[] result = new Object[1];
        runWithLocks(new Node<?>[] { head, first }, new Runnable() {
            public void run() {
                if (head.next != tail) {
                    result[0] = head.next.value;
                }
            }
        });
        @SuppressWarnings("unchecked")
        E value = (E) result[0];
        return value;
    }

    public E peekLast() {
        Node<E> last = tail.prev;
        if (last == head) {
            return null;
        }
        final Object[] result = new Object[1];
        runWithLocks(new Node<?>[] { last, tail }, new Runnable() {
            public void run() {
                if (tail.prev != head) {
                    result[0] = tail.prev.value;
                }
            }
        });
        @SuppressWarnings("unchecked")
        E value = (E) result[0];
        return value;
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
