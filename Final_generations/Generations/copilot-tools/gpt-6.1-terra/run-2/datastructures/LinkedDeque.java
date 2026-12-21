/**
 * A bounded, thread-safe deque. Null elements are not permitted.
 *
 * Offers return false when full; polls and peeks return null when empty.
 * Other operations may wait for internal coordination, but do not wait for
 * elements or capacity. Waiting preserves the caller's interrupt status.
 * No fairness guarantee is made.
 */
@LinkedDeque.ThreadSafe
public final class LinkedDeque<E> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E value;
        Node<E> previous;
        Node<E> next;

        Node(E value) {
            this.value = value;
        }
    }

    private final Object monitor = new Object();
    private final int capacity;
    private Node<E> first;
    private Node<E> last;
    private int size;
    private boolean firstBusy;
    private boolean lastBusy;

    public LinkedDeque() {
        this(Integer.MAX_VALUE);
    }

    public LinkedDeque(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    /*
     * Opposite ends can operate concurrently except near empty or full, where
     * their node updates or capacity decisions could interfere.
     */
    private int acquire(boolean atFirst) {
        boolean interrupted = false;
        int observedSize;
        synchronized (monitor) {
            while ((atFirst ? firstBusy : lastBusy)
                    || ((atFirst ? lastBusy : firstBusy)
                        && (size < 3 || size >= capacity - 1))) {
                try {
                    monitor.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (atFirst) {
                firstBusy = true;
            } else {
                lastBusy = true;
            }
            observedSize = size;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return observedSize;
    }

    private void release(boolean atFirst, int sizeChange) {
        synchronized (monitor) {
            size += sizeChange;
            if (atFirst) {
                firstBusy = false;
            } else {
                lastBusy = false;
            }
            monitor.notifyAll();
        }
    }

    public boolean offerFirst(E value) {
        return offer(value, true);
    }

    public boolean offerLast(E value) {
        return offer(value, false);
    }

    public void addFirst(E value) {
        if (!offerFirst(value)) {
            throw new IllegalStateException("deque is full");
        }
    }

    public void addLast(E value) {
        if (!offerLast(value)) {
            throw new IllegalStateException("deque is full");
        }
    }

    private boolean offer(E value, boolean atFirst) {
        if (value == null) {
            throw new NullPointerException("value");
        }
        int observedSize = acquire(atFirst);
        int change = 0;
        try {
            if (observedSize == capacity) {
                return false;
            }
            Node<E> node = new Node<E>(value);
            if (observedSize == 0) {
                first = node;
                last = node;
            } else if (atFirst) {
                node.next = first;
                first.previous = node;
                first = node;
            } else {
                node.previous = last;
                last.next = node;
                last = node;
            }
            change = 1;
            return true;
        } finally {
            release(atFirst, change);
        }
    }

    public E pollFirst() {
        return poll(true);
    }

    public E pollLast() {
        return poll(false);
    }

    private E poll(boolean atFirst) {
        int observedSize = acquire(atFirst);
        int change = 0;
        try {
            if (observedSize == 0) {
                return null;
            }
            Node<E> node = atFirst ? first : last;
            if (observedSize == 1) {
                first = null;
                last = null;
            } else if (atFirst) {
                first = node.next;
                first.previous = null;
                node.next = null;
            } else {
                last = node.previous;
                last.next = null;
                node.previous = null;
            }
            change = -1;
            return node.value;
        } finally {
            release(atFirst, change);
        }
    }

    public E peekFirst() {
        return peek(true);
    }

    public E peekLast() {
        return peek(false);
    }

    private E peek(boolean atFirst) {
        int observedSize = acquire(atFirst);
        try {
            if (observedSize == 0) {
                return null;
            }
            return (atFirst ? first : last).value;
        } finally {
            release(atFirst, 0);
        }
    }

    public E removeFirst() {
        E value = pollFirst();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public E removeLast() {
        E value = pollLast();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public E getFirst() {
        E value = peekFirst();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public E getLast() {
        E value = peekLast();
        if (value == null) {
            throw new IllegalStateException("deque is empty");
        }
        return value;
    }

    public int size() {
        synchronized (monitor) {
            return size;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public int capacity() {
        return capacity;
    }

    public void clear() {
        boolean interrupted = false;
        try {
            synchronized (monitor) {
                while (firstBusy || lastBusy) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                first = null;
                last = null;
                size = 0;
                monitor.notifyAll();
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Returns an atomic snapshot in first-to-last order. */
    public Object[] toArray() {
        boolean interrupted = false;
        try {
            synchronized (monitor) {
                while (firstBusy || lastBusy) {
                    try {
                        monitor.wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                Object[] result = new Object[size];
                Node<E> node = first;
                for (int i = 0; i < result.length; i++) {
                    result[i] = node.value;
                    node = node.next;
                }
                return result;
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
