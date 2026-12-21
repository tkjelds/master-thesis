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

    private final Object firstLock = new Object();
    private final Object lastLock = new Object();
    private volatile Node<E> first;
    private volatile Node<E> last;

    public void addFirst(E item) {
        if (item == null) {
            throw new NullPointerException("null elements are not supported");
        }

        Node<E> node = new Node<E>(item);
        synchronized (firstLock) {
            Node<E> current = first;
            if (current != null) {
                node.next = current;
                current.prev = node;
                first = node;
                return;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                if (first == null) {
                    first = node;
                    last = node;
                    return;
                }
            }
        }
        addFirst(item);
    }

    public void addLast(E item) {
        if (item == null) {
            throw new NullPointerException("null elements are not supported");
        }

        Node<E> node = new Node<E>(item);
        synchronized (lastLock) {
            Node<E> current = last;
            if (current != null) {
                node.prev = current;
                current.next = node;
                last = node;
                return;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                if (last == null) {
                    first = node;
                    last = node;
                    return;
                }
            }
        }
        addLast(item);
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
            Node<E> current = first;
            if (current == null) {
                return null;
            }
            if (current.next != last) {
                Node<E> next = current.next;
                first = next;
                next.prev = null;
                current.next = null;
                return current.item;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                Node<E> current = first;
                if (current == null) {
                    return null;
                }
                Node<E> next = current.next;
                if (next == null) {
                    first = null;
                    last = null;
                } else {
                    first = next;
                    next.prev = null;
                    current.next = null;
                }
                return current.item;
            }
        }
    }

    public E pollLast() {
        synchronized (lastLock) {
            Node<E> current = last;
            if (current == null) {
                return null;
            }
            if (current.prev != first) {
                Node<E> prev = current.prev;
                last = prev;
                prev.next = null;
                current.prev = null;
                return current.item;
            }
        }

        synchronized (firstLock) {
            synchronized (lastLock) {
                Node<E> current = last;
                if (current == null) {
                    return null;
                }
                Node<E> prev = current.prev;
                if (prev == null) {
                    first = null;
                    last = null;
                } else {
                    last = prev;
                    prev.next = null;
                    current.prev = null;
                }
                return current.item;
            }
        }
    }

    public E removeFirst() {
        E item = pollFirst();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public E removeLast() {
        E item = pollLast();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public E peekFirst() {
        synchronized (firstLock) {
            Node<E> current = first;
            return current == null ? null : current.item;
        }
    }

    public E peekLast() {
        synchronized (lastLock) {
            Node<E> current = last;
            return current == null ? null : current.item;
        }
    }

    public E getFirst() {
        E item = peekFirst();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public E getLast() {
        E item = peekLast();
        if (item == null) {
            throw new IllegalStateException("deque is empty");
        }
        return item;
    }

    public boolean isEmpty() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                return first == null;
            }
        }
    }

    public int size() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                int count = 0;
                Node<E> current = first;
                while (current != null) {
                    count++;
                    current = current.next;
                }
                return count;
            }
        }
    }

    public Object[] snapshot() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                int count = 0;
                for (Node<E> current = first; current != null; current = current.next) {
                    count++;
                }

                Object[] result = new Object[count];
                int index = 0;
                for (Node<E> current = first; current != null; current = current.next) {
                    result[index++] = current.item;
                }
                return result;
            }
        }
    }

    public void clear() {
        synchronized (firstLock) {
            synchronized (lastLock) {
                Node<E> current = first;
                while (current != null) {
                    Node<E> next = current.next;
                    current.prev = null;
                    current.next = null;
                    current = next;
                }
                first = null;
                last = null;
            }
        }
    }
}
