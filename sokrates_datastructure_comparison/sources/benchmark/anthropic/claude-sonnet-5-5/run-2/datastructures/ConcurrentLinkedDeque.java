import java.lang.InterruptedException;

@ConcurrentLinkedDeque.ThreadSafe
public class ConcurrentLinkedDeque<E> {
    @interface ThreadSafe {}


    private static final class Node<E> {
        final E item;
        volatile Node<E> prev;
        volatile Node<E> next;
        volatile boolean removed;

        Node(E item) {
            this.item = item;
        }
    }

    // Sentinels. Locking order is always from head toward tail (list order).
    private final Node<E> head = new Node<E>(null);
    private final Node<E> tail = new Node<E>(null);

    // Small monitor protecting the element count and used for blocking waits.
    private final Object stateLock = new Object();
    private int count = 0;

    public ConcurrentLinkedDeque() {
        head.next = tail;
        tail.prev = head;
    }

    private void changeCount(int delta) {
        synchronized (stateLock) {
            count += delta;
            if (delta > 0) {
                stateLock.notifyAll();
            }
        }
    }

    /** Inserts element at the front. */
    public void addFirst(E e) {
        if (e == null) {
            throw new NullPointerException();
        }
        Node<E> n = new Node<E>(e);
        synchronized (head) {
            Node<E> first = head.next;
            synchronized (first) {
                n.prev = head;
                n.next = first;
                first.prev = n;
                head.next = n;
                changeCount(1);
            }
        }
    }

    /** Inserts element at the back. */
    public void addLast(E e) {
        if (e == null) {
            throw new NullPointerException();
        }
        Node<E> n = new Node<E>(e);
        while (true) {
            Node<E> last = tail.prev;
            synchronized (last) {
                synchronized (tail) {
                    if (!last.removed && last.next == tail && tail.prev == last) {
                        n.prev = last;
                        n.next = tail;
                        last.next = n;
                        tail.prev = n;
                        changeCount(1);
                        return;
                    }
                }
            }
            // validation failed; retry
        }
    }

    /** Removes and returns the first element, or null if empty. */
    public E pollFirst() {
        synchronized (head) {
            Node<E> first = head.next;
            if (first == tail) {
                return null;
            }
            synchronized (first) {
                Node<E> second = first.next;
                synchronized (second) {
                    head.next = second;
                    second.prev = head;
                    first.removed = true;
                    changeCount(-1);
                    return first.item;
                }
            }
        }
    }

    /** Removes and returns the last element, or null if empty. */
    public E pollLast() {
        while (true) {
            Node<E> last = tail.prev;
            if (last == head) {
                return null;
            }
            Node<E> p = last.prev;
            synchronized (p) {
                synchronized (last) {
                    synchronized (tail) {
                        if (!p.removed && !last.removed
                                && p.next == last && last.next == tail
                                && tail.prev == last) {
                            p.next = tail;
                            tail.prev = p;
                            last.removed = true;
                            changeCount(-1);
                            return last.item;
                        }
                    }
                }
            }
            // validation failed; retry
        }
    }

    /** Removes and returns the first element, waiting while the deque is empty. */
    public E takeFirst() throws InterruptedException {
        while (true) {
            E v = pollFirst();
            if (v != null) {
                return v;
            }
            synchronized (stateLock) {
                while (count == 0) {
                    stateLock.wait();
                }
            }
        }
    }

    /** Removes and returns the last element, waiting while the deque is empty. */
    public E takeLast() throws InterruptedException {
        while (true) {
            E v = pollLast();
            if (v != null) {
                return v;
            }
            synchronized (stateLock) {
                while (count == 0) {
                    stateLock.wait();
                }
            }
        }
    }

    /** Returns the first element without removing it, or null if empty. */
    public E peekFirst() {
        Node<E> n = head.next;
        return n == tail ? null : n.item;
    }

    /** Returns the last element without removing it, or null if empty. */
    public E peekLast() {
        Node<E> n = tail.prev;
        return n == head ? null : n.item;
    }

    public int size() {
        synchronized (stateLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }
}
