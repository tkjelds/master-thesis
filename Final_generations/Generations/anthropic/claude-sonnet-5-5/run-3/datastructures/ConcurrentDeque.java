import java.io.Serializable;

@ConcurrentDeque.ThreadSafe
public class ConcurrentDeque<E> {
    @interface ThreadSafe {}


    // Policy:
    //  - The deque is unbounded, so add operations never block.
    //  - pollFirst/pollLast return null immediately when the deque is empty.
    //  - takeFirst/takeLast block (wait/notifyAll) until an element is available.
    //  - Null elements are rejected with NullPointerException.
    //
    // Implementation: doubly linked list with head/tail sentinels and per-node
    // locks. Locks are always acquired in list order (front to back) and the
    // pointers are validated after locking (optimistic hand-over-hand locking),
    // so operations at the two ends proceed in parallel when the deque is not tiny.

    private static final class Node<T> {
        final T item;
        volatile Node<T> prev;
        volatile Node<T> next;
        volatile boolean removed;

        Node(T item) {
            this.item = item;
        }
    }

    private final Node<E> head = new Node<E>(null);
    private final Node<E> tail = new Node<E>(null);

    // Used only for blocking takers and notification.
    private final Object waitLock = new Object();
    private volatile int waiters = 0; // modified only while holding waitLock

    public ConcurrentDeque() {
        head.next = tail;
        tail.prev = head;
    }

    private void signalWaiters() {
        if (waiters > 0) {
            synchronized (waitLock) {
                waitLock.notifyAll();
            }
        }
    }

    public void addFirst(E e) {
        if (e == null) throw new NullPointerException();
        Node<E> n = new Node<E>(e);
        while (true) {
            Node<E> first = head.next;
            synchronized (head) {
                synchronized (first) {
                    if (head.next == first && !first.removed) {
                        n.prev = head;
                        n.next = first;
                        first.prev = n;
                        head.next = n;
                        break;
                    }
                }
            }
        }
        signalWaiters();
    }

    public void addLast(E e) {
        if (e == null) throw new NullPointerException();
        Node<E> n = new Node<E>(e);
        while (true) {
            Node<E> last = tail.prev;
            synchronized (last) {
                synchronized (tail) {
                    if (last.next == tail && !last.removed && tail.prev == last) {
                        n.prev = last;
                        n.next = tail;
                        last.next = n;
                        tail.prev = n;
                        break;
                    }
                }
            }
        }
        signalWaiters();
    }

    public E pollFirst() {
        while (true) {
            Node<E> first = head.next;
            if (first == tail) return null;
            synchronized (head) {
                synchronized (first) {
                    if (head.next != first || first.removed) continue;
                    Node<E> second = first.next;
                    synchronized (second) {
                        if (second.removed || second.prev != first) continue;
                        head.next = second;
                        second.prev = head;
                        first.removed = true;
                        return first.item;
                    }
                }
            }
        }
    }

    public E pollLast() {
        while (true) {
            Node<E> last = tail.prev;
            if (last == head) return null;
            Node<E> prev = last.prev;
            if (prev == null) continue;
            synchronized (prev) {
                synchronized (last) {
                    synchronized (tail) {
                        if (prev.removed || last.removed
                                || prev.next != last
                                || last.next != tail
                                || last.prev != prev
                                || tail.prev != last) {
                            continue;
                        }
                        prev.next = tail;
                        tail.prev = prev;
                        last.removed = true;
                        return last.item;
                    }
                }
            }
        }
    }

    public E takeFirst() throws InterruptedException {
        E r = pollFirst();
        if (r != null) return r;
        synchronized (waitLock) {
            waiters++;
            try {
                while (true) {
                    r = pollFirst();
                    if (r != null) return r;
                    waitLock.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    public E takeLast() throws InterruptedException {
        E r = pollLast();
        if (r != null) return r;
        synchronized (waitLock) {
            waiters++;
            try {
                while (true) {
                    r = pollLast();
                    if (r != null) return r;
                    waitLock.wait();
                }
            } finally {
                waiters--;
            }
        }
    }

    public E peekFirst() {
        Node<E> first = head.next;
        return first == tail ? null : first.item;
    }

    public E peekLast() {
        Node<E> last = tail.prev;
        return last == head ? null : last.item;
    }

    public boolean isEmpty() {
        return head.next == tail;
    }
}
