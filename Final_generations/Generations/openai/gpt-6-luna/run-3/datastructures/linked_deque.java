@LinkedDeque.ThreadSafe
class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<T> {
        final T value;
        Node<T> previous;
        Node<T> next;

        Node(T value) {
            this.value = value;
        }
    }

    private final Object firstEndLock = new Object();
    private final Object lastEndLock = new Object();
    private final Object structureLock = new Object();

    private Node<E> first;
    private Node<E> last;
    private int count;

    public void addFirst(E value) {
        synchronized (firstEndLock) {
            Node<E> node = new Node<E>(value);
            synchronized (structureLock) {
                if (first == null) {
                    first = last = node;
                } else {
                    node.next = first;
                    first.previous = node;
                    first = node;
                }
                count++;
            }
        }
    }

    public void addLast(E value) {
        synchronized (lastEndLock) {
            Node<E> node = new Node<E>(value);
            synchronized (structureLock) {
                if (last == null) {
                    first = last = node;
                } else {
                    node.previous = last;
                    last.next = node;
                    last = node;
                }
                count++;
            }
        }
    }

    public E removeFirst() {
        synchronized (firstEndLock) {
            synchronized (structureLock) {
                if (first == null) {
                    throw new IllegalStateException("Deque is empty");
                }

                Node<E> removed = first;
                Node<E> next = removed.next;
                first = next;
                if (next == null) {
                    last = null;
                } else {
                    next.previous = null;
                }
                removed.next = null;
                count--;
                return removed.value;
            }
        }
    }

    public E removeLast() {
        synchronized (lastEndLock) {
            synchronized (structureLock) {
                if (last == null) {
                    throw new IllegalStateException("Deque is empty");
                }

                Node<E> removed = last;
                Node<E> previous = removed.previous;
                last = previous;
                if (previous == null) {
                    first = null;
                } else {
                    previous.next = null;
                }
                removed.previous = null;
                count--;
                return removed.value;
            }
        }
    }

    public E peekFirst() {
        synchronized (structureLock) {
            return first == null ? null : first.value;
        }
    }

    public E peekLast() {
        synchronized (structureLock) {
            return last == null ? null : last.value;
        }
    }

    public int size() {
        synchronized (structureLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        synchronized (structureLock) {
            return count == 0;
        }
    }

    public void clear() {
        synchronized (firstEndLock) {
            synchronized (lastEndLock) {
                synchronized (structureLock) {
                    Node<E> node = first;
                    while (node != null) {
                        Node<E> next = node.next;
                        node.previous = null;
                        node.next = null;
                        node = next;
                    }
                    first = null;
                    last = null;
                    count = 0;
                }
            }
        }
    }

    public Object[] toArray() {
        synchronized (structureLock) {
            Object[] result = new Object[count];
            Node<E> node = first;
            int index = 0;
            while (node != null) {
                result[index++] = node.value;
                node = node.next;
            }
            return result;
        }
    }
}
