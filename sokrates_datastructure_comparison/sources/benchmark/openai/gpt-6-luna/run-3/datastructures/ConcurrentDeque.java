@ConcurrentDeque.ThreadSafe
public final class ConcurrentDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T item;
        volatile Node<T> prev;
        volatile Node<T> next;

        Node(T item) {
            this.item = item;
        }
    }

    public static final class NoSuchElementException extends RuntimeException {
        public NoSuchElementException() {
            super("deque is empty");
        }
    }

    private final Object firstLock = new Object();
    private final Object lastLock = new Object();

    private final Node<E> head = new Node<E>(null);
    private final Node<E> tail = new Node<E>(null);

    public ConcurrentDeque() {
        head.next = tail;
        tail.prev = head;
    }

    public void addFirst(E item) {
        if (item == null) {
            throw new NullPointerException("null elements are not supported");
        }

        synchronized (firstLock) {
            Node<E> first = head.next;
            if (first != tail && first.next != tail) {
                linkFirst(item, first);
                return;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                linkFirst(item, head.next);
            }
        }
    }

    public void addLast(E item) {
        if (item == null) {
            throw new NullPointerException("null elements are not supported");
        }

        synchronized (lastLock) {
            Node<E> last = tail.prev;
            if (last != head && last.prev != head) {
                linkLast(item, last);
                return;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                linkLast(item, tail.prev);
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
        synchronized (firstLock) {
            Node<E> first = head.next;
            if (first == tail) {
                return null;
            }
            if (first.next != tail) {
                return unlinkFirst(first);
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                Node<E> first = head.next;
                if (first == tail) {
                    return null;
                }
                return unlinkFirst(first);
            }
        }
    }

    public E pollLast() {
        synchronized (lastLock) {
            Node<E> last = tail.prev;
            if (last == head) {
                return null;
            }
            if (last.prev != head) {
                return unlinkLast(last);
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                Node<E> last = tail.prev;
                if (last == head) {
                    return null;
                }
                return unlinkLast(last);
            }
        }
    }

    public E peekFirst() {
        synchronized (firstLock) {
            Node<E> first = head.next;
            return first == tail ? null : first.item;
        }
    }

    public E peekLast() {
        synchronized (lastLock) {
            Node<E> last = tail.prev;
            return last == head ? null : last.item;
        }
    }

    public E removeFirst() {
        E item = pollFirst();
        if (item == null) {
            throw new NoSuchElementException();
        }
        return item;
    }

    public E removeLast() {
        E item = pollLast();
        if (item == null) {
            throw new NoSuchElementException();
        }
        return item;
    }

    public E getFirst() {
        E item = peekFirst();
        if (item == null) {
            throw new NoSuchElementException();
        }
        return item;
    }

    public E getLast() {
        E item = peekLast();
        if (item == null) {
            throw new NoSuchElementException();
        }
        return item;
    }

    public boolean isEmpty() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                return head.next == tail;
            }
        }
    }

    public int size() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                int count = 0;
                Node<E> current = head.next;
                while (current != tail) {
                    if (count == Integer.MAX_VALUE) {
                        return Integer.MAX_VALUE;
                    }
                    count++;
                    current = current.next;
                }
                return count;
            }
        }
    }

    public void clear() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                head.next = tail;
                tail.prev = head;
            }
        }
    }

    private void linkFirst(E item, Node<E> first) {
        Node<E> node = new Node<E>(item);
        node.prev = head;
        node.next = first;
        first.prev = node;
        head.next = node;
    }

    private void linkLast(E item, Node<E> last) {
        Node<E> node = new Node<E>(item);
        node.prev = last;
        node.next = tail;
        last.next = node;
        tail.prev = node;
    }

    private E unlinkFirst(Node<E> first) {
        Node<E> next = first.next;
        head.next = next;
        next.prev = head;
        return first.item;
    }

    private E unlinkLast(Node<E> last) {
        Node<E> prev = last.prev;
        tail.prev = prev;
        prev.next = tail;
        return last.item;
    }
}
