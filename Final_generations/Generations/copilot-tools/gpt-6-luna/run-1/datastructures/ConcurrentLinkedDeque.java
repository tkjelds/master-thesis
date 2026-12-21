@ConcurrentLinkedDeque.ThreadSafe
public final class ConcurrentLinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        Node<E> previous;
        Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object headLock = new Object();
    private final Object tailLock = new Object();
    private final Object countLock = new Object();

    private Node<E> head;
    private Node<E> tail;
    private int count;

    public void addFirst(E item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Node<E> node = new Node<>(item);
        for (;;) {
            boolean retry;
            synchronized (headLock) {
                retry = sizeSnapshot() <= 1;
                if (!retry) {
                    linkFirst(node);
                    incrementCount();
                    return;
                }
            }

            if (retry) {
                synchronized (headLock) {
                    synchronized (tailLock) {
                        if (sizeSnapshot() <= 1) {
                            linkFirst(node);
                            incrementCount();
                            return;
                        }
                    }
                }
            }
        }
    }

    public void addLast(E item) {
        if (item == null) {
            throw new NullPointerException();
        }

        Node<E> node = new Node<>(item);
        for (;;) {
            boolean retry;
            synchronized (tailLock) {
                retry = sizeSnapshot() <= 1;
                if (!retry) {
                    linkLast(node);
                    incrementCount();
                    return;
                }
            }

            if (retry) {
                synchronized (headLock) {
                    synchronized (tailLock) {
                        if (sizeSnapshot() <= 1) {
                            linkLast(node);
                            incrementCount();
                            return;
                        }
                    }
                }
            }
        }
    }

    public E pollFirst() {
        for (;;) {
            synchronized (headLock) {
                if (sizeSnapshot() > 2) {
                    Node<E> first = head;
                    if (first == null) {
                        return null;
                    }
                    head = first.next;
                    head.previous = null;
                    first.next = null;
                    decrementCount();
                    return first.item;
                }
            }

            synchronized (headLock) {
                synchronized (tailLock) {
                    if (sizeSnapshot() > 2) {
                        continue;
                    }
                    Node<E> first = head;
                    if (first == null) {
                        return null;
                    }
                    if (first == tail) {
                        head = null;
                        tail = null;
                    } else {
                        head = first.next;
                        head.previous = null;
                    }
                    first.next = null;
                    decrementCount();
                    return first.item;
                }
            }
        }
    }

    public E pollLast() {
        for (;;) {
            synchronized (tailLock) {
                if (sizeSnapshot() > 2) {
                    Node<E> last = tail;
                    if (last == null) {
                        return null;
                    }
                    tail = last.previous;
                    tail.next = null;
                    last.previous = null;
                    decrementCount();
                    return last.item;
                }
            }

            synchronized (headLock) {
                synchronized (tailLock) {
                    if (sizeSnapshot() > 2) {
                        continue;
                    }
                    Node<E> last = tail;
                    if (last == null) {
                        return null;
                    }
                    if (last == head) {
                        head = null;
                        tail = null;
                    } else {
                        tail = last.previous;
                        tail.next = null;
                    }
                    last.previous = null;
                    decrementCount();
                    return last.item;
                }
            }
        }
    }

    public E peekFirst() {
        synchronized (headLock) {
            Node<E> first = head;
            return first == null ? null : first.item;
        }
    }

    public E peekLast() {
        synchronized (tailLock) {
            Node<E> last = tail;
            return last == null ? null : last.item;
        }
    }

    public int size() {
        synchronized (headLock) {
            synchronized (tailLock) {
                return sizeSnapshot();
            }
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    private void linkFirst(Node<E> node) {
        Node<E> first = head;
        node.next = first;
        if (first == null) {
            tail = node;
        } else {
            first.previous = node;
        }
        head = node;
    }

    private void linkLast(Node<E> node) {
        Node<E> last = tail;
        node.previous = last;
        if (last == null) {
            head = node;
        } else {
            last.next = node;
        }
        tail = node;
    }

    private int sizeSnapshot() {
        synchronized (countLock) {
            return count;
        }
    }

    private void incrementCount() {
        synchronized (countLock) {
            count++;
        }
    }

    private void decrementCount() {
        synchronized (countLock) {
            count--;
        }
    }
}
