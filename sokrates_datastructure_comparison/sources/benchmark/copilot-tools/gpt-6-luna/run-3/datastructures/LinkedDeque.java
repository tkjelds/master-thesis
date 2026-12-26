@LinkedDeque.ThreadSafe
public final class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final Object ID_LOCK = new Object();
    private static long nextId;

    private final Object emptyLock = new Object();
    private volatile Node<E> head;
    private volatile Node<E> tail;

    private static final class Node<E> {
        final long id;
        final E item;
        volatile Node<E> previous;
        volatile Node<E> next;

        Node(long id, E item) {
            this.id = id;
            this.item = item;
        }
    }

    private static long allocateId() {
        synchronized (ID_LOCK) {
            if (nextId == Long.MAX_VALUE) {
                throw new IllegalStateException("Deque node identifier space exhausted");
            }
            return nextId++;
        }
    }

    private Node<E> newNode(E item) {
        return new Node<E>(allocateId(), item);
    }

    public void addFirst(E item) {
        if (item == null) {
            throw new IllegalArgumentException("Null elements are not supported");
        }

        Node<E> node = newNode(item);
        for (;;) {
            Node<E> first = head;
            if (first == null) {
                synchronized (emptyLock) {
                    if (head == null) {
                        tail = node;
                        head = node;
                        return;
                    }
                }
                continue;
            }

            synchronized (first) {
                if (head != first) {
                    continue;
                }
                node.next = first;
                first.previous = node;
                head = node;
                return;
            }
        }
    }

    public void addLast(E item) {
        if (item == null) {
            throw new IllegalArgumentException("Null elements are not supported");
        }

        Node<E> node = newNode(item);
        for (;;) {
            Node<E> last = tail;
            if (last == null) {
                synchronized (emptyLock) {
                    if (head == null) {
                        tail = node;
                        head = node;
                        return;
                    }
                }
                continue;
            }

            synchronized (last) {
                if (tail != last) {
                    continue;
                }
                node.previous = last;
                last.next = node;
                tail = node;
                return;
            }
        }
    }

    public E removeFirst() {
        for (;;) {
            Node<E> first = head;
            if (first == null) {
                throw new IllegalStateException("Deque is empty");
            }

            Node<E> next = first.next;
            if (next == null) {
                synchronized (first) {
                    if (head != first || first.next != null) {
                        continue;
                    }
                    tail = null;
                    head = null;
                    return first.item;
                }
            }

            Node<E> lowerId = first.id < next.id ? first : next;
            Node<E> higherId = first.id < next.id ? next : first;
            synchronized (lowerId) {
                synchronized (higherId) {
                    if (head != first || first.next != next) {
                        continue;
                    }
                    next.previous = null;
                    first.next = null;
                    head = next;
                    return first.item;
                }
            }
        }
    }

    public E removeLast() {
        for (;;) {
            Node<E> last = tail;
            if (last == null) {
                throw new IllegalStateException("Deque is empty");
            }

            Node<E> previous = last.previous;
            if (previous == null) {
                synchronized (last) {
                    if (tail != last || last.previous != null) {
                        continue;
                    }
                    tail = null;
                    head = null;
                    return last.item;
                }
            }

            Node<E> lowerId = previous.id < last.id ? previous : last;
            Node<E> higherId = previous.id < last.id ? last : previous;
            synchronized (lowerId) {
                synchronized (higherId) {
                    if (tail != last || last.previous != previous) {
                        continue;
                    }
                    previous.next = null;
                    last.previous = null;
                    tail = previous;
                    return last.item;
                }
            }
        }
    }

    public E peekFirst() {
        for (;;) {
            Node<E> first = head;
            if (first == null) {
                return null;
            }
            synchronized (first) {
                if (head == first) {
                    return first.item;
                }
            }
        }
    }

    public E peekLast() {
        for (;;) {
            Node<E> last = tail;
            if (last == null) {
                return null;
            }
            synchronized (last) {
                if (tail == last) {
                    return last.item;
                }
            }
        }
    }

    public boolean isEmpty() {
        return head == null;
    }
}
