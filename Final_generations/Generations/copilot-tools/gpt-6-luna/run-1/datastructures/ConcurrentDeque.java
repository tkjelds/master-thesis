@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        volatile Node<E> previous;
        volatile Node<E> next;

        Node(E item) {
            this.item = item;
        }
    }

    private final Object firstEndLock = new Object();
    private final Object lastEndLock = new Object();
    private final Object emptyLock = new Object();

    private volatile Node<E> first;
    private volatile Node<E> last;

    public void addFirst(E item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (firstEndLock) {
            while (true) {
                Node<E> currentFirst = first;
                if (currentFirst == null) {
                    synchronized (emptyLock) {
                        if (first == null && last == null) {
                            Node<E> node = new Node<>(item);
                            last = node;
                            first = node;
                            return;
                        }
                    }
                    continue;
                }

                synchronized (currentFirst) {
                    if (first != currentFirst) {
                        continue;
                    }
                    Node<E> node = new Node<>(item);
                    node.next = currentFirst;
                    currentFirst.previous = node;
                    first = node;
                    return;
                }
            }
        }
    }

    public void addLast(E item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (lastEndLock) {
            while (true) {
                Node<E> currentLast = last;
                if (currentLast == null) {
                    synchronized (emptyLock) {
                        if (first == null && last == null) {
                            Node<E> node = new Node<>(item);
                            first = node;
                            last = node;
                            return;
                        }
                    }
                    continue;
                }

                synchronized (currentLast) {
                    if (last != currentLast) {
                        continue;
                    }
                    Node<E> node = new Node<>(item);
                    node.previous = currentLast;
                    currentLast.next = node;
                    last = node;
                    return;
                }
            }
        }
    }

    public boolean offerFirst(E item) {
        addFirst(item);
        return true;
    }

    public boolean offerLast(E item) {
        addLast(item);
        return true;
    }

    public E pollFirst() {
        synchronized (firstEndLock) {
            while (true) {
                Node<E> currentFirst = first;
                if (currentFirst == null) {
                    return null;
                }

                Node<E> next = currentFirst.next;
                if (next == null) {
                    synchronized (emptyLock) {
                        synchronized (currentFirst) {
                            if (first != currentFirst || last != currentFirst) {
                                continue;
                            }
                            first = null;
                            last = null;
                            currentFirst.previous = null;
                            currentFirst.next = null;
                            return currentFirst.item;
                        }
                    }
                }

                synchronized (currentFirst) {
                    synchronized (next) {
                        if (first != currentFirst || currentFirst.next != next) {
                            continue;
                        }
                        first = next;
                        next.previous = null;
                        currentFirst.next = null;
                        return currentFirst.item;
                    }
                }
            }
        }
    }

    public E pollLast() {
        synchronized (lastEndLock) {
            while (true) {
                Node<E> currentLast = last;
                if (currentLast == null) {
                    return null;
                }

                Node<E> previous = currentLast.previous;
                if (previous == null) {
                    synchronized (emptyLock) {
                        synchronized (currentLast) {
                            if (last != currentLast || first != currentLast) {
                                continue;
                            }
                            first = null;
                            last = null;
                            currentLast.previous = null;
                            currentLast.next = null;
                            return currentLast.item;
                        }
                    }
                }

                synchronized (previous) {
                    synchronized (currentLast) {
                        if (last != currentLast || currentLast.previous != previous) {
                            continue;
                        }
                        last = previous;
                        previous.next = null;
                        currentLast.previous = null;
                        return currentLast.item;
                    }
                }
            }
        }
    }

    public E peekFirst() {
        Node<E> node = first;
        return node == null ? null : node.item;
    }

    public E peekLast() {
        Node<E> node = last;
        return node == null ? null : node.item;
    }

    public E removeFirst() {
        E item = pollFirst();
        if (item == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return item;
    }

    public E removeLast() {
        E item = pollLast();
        if (item == null) {
            throw new IllegalStateException("Deque is empty");
        }
        return item;
    }

    public boolean isEmpty() {
        return first == null;
    }
}
