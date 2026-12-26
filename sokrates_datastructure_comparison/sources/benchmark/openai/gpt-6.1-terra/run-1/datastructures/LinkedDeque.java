@LinkedDeque.ThreadSafe
public class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        volatile Node<E> prev;
        volatile Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();

    private volatile Node<E> head;
    private volatile Node<E> tail;

    /*
     * The deque is unbounded and does not accept null elements.
     * Poll and peek operations return null when the deque is empty.
     *
     * Ordinary operations at opposite ends use separate endpoint locks.
     * When two node locks are needed, they are acquired from left to right.
     * Operations needing both endpoint locks acquire headLock first.
     */

    public LinkedDeque() {
    }

    public void addFirst(E value) {
        requireNonNull(value);
        Node<E> node = new Node<E>(value);

        synchronized (headLock) {
            Node<E> first = head;
            if (first == null) {
                synchronized (tailLock) {
                    head = node;
                    tail = node;
                }
            } else {
                synchronized (first) {
                    node.next = first;
                    first.prev = node;
                    head = node;
                }
            }
        }
    }

    public void addLast(E value) {
        requireNonNull(value);
        Node<E> node = new Node<E>(value);

        for (;;) {
            synchronized (tailLock) {
                Node<E> last = tail;
                if (last != null) {
                    synchronized (last) {
                        node.prev = last;
                        last.next = node;
                        tail = node;
                    }
                    return;
                }
            }

            synchronized (headLock) {
                synchronized (tailLock) {
                    if (tail == null) {
                        head = node;
                        tail = node;
                        return;
                    }
                }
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
        synchronized (headLock) {
            for (;;) {
                Node<E> first = head;
                if (first == null) {
                    return null;
                }

                synchronized (first) {
                    Node<E> next = first.next;
                    if (next != null) {
                        synchronized (next) {
                            next.prev = null;
                            head = next;
                            first.next = null;
                            return first.value;
                        }
                    }
                }

                // Release the node lock before acquiring the other endpoint lock.
                synchronized (tailLock) {
                    if (head == tail) {
                        head = null;
                        tail = null;
                        return first.value;
                    }
                }
            }
        }
    }

    public E pollLast() {
        for (;;) {
            synchronized (tailLock) {
                Node<E> last = tail;
                if (last == null) {
                    return null;
                }

                Node<E> previous = last.prev;
                if (previous != null) {
                    synchronized (previous) {
                        synchronized (last) {
                            // The head may have removed previous before it
                            // could be locked.
                            if (last.prev == previous && previous.next == last) {
                                previous.next = null;
                                tail = previous;
                                last.prev = null;
                                return last.value;
                            }
                        }
                    }
                    continue;
                }
            }

            // Reacquire endpoint locks in their fixed order for the
            // empty or singleton case.
            synchronized (headLock) {
                synchronized (tailLock) {
                    Node<E> last = tail;
                    if (last == null) {
                        return null;
                    }
                    if (head == last) {
                        head = null;
                        tail = null;
                        return last.value;
                    }
                }
            }
        }
    }

    public E peekFirst() {
        synchronized (headLock) {
            return head == null ? null : head.value;
        }
    }

    public E peekLast() {
        synchronized (tailLock) {
            return tail == null ? null : tail.value;
        }
    }

    public E removeFirst() {
        E value = pollFirst();
        if (value == null) {
            throw new java.util.NoSuchElementException();
        }
        return value;
    }

    public E removeLast() {
        E value = pollLast();
        if (value == null) {
            throw new java.util.NoSuchElementException();
        }
        return value;
    }

    public E getFirst() {
        E value = peekFirst();
        if (value == null) {
            throw new java.util.NoSuchElementException();
        }
        return value;
    }

    public E getLast() {
        E value = peekLast();
        if (value == null) {
            throw new java.util.NoSuchElementException();
        }
        return value;
    }

    public boolean add(E value) {
        addLast(value);
        return true;
    }

    public boolean offer(E value) {
        return offerLast(value);
    }

    public E remove() {
        return removeFirst();
    }

    public E poll() {
        return pollFirst();
    }

    public E element() {
        return getFirst();
    }

    public E peek() {
        return peekFirst();
    }

    public void push(E value) {
        addFirst(value);
    }

    public E pop() {
        return removeFirst();
    }

    public boolean isEmpty() {
        synchronized (headLock) {
            return head == null;
        }
    }

    /*
     * Takes a consistent snapshot while both ends are locked.
     * Like the standard collection size convention, the result saturates
     * at Integer.MAX_VALUE.
     */
    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                int count = 0;
                Node<E> node = head;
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
                head = null;
                tail = null;
            }
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }
}
