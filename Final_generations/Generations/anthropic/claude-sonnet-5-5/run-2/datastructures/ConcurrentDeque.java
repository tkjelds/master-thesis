import java.io.*;

@ConcurrentDeque.ThreadSafe
public class ConcurrentDeque<E> {
    @interface ThreadSafe {}


    // Policy:
    //  - The deque is unbounded, so add operations never block.
    //  - pollFirst/pollLast return null immediately when the deque is empty.
    //  - takeFirst/takeLast block (wait/notifyAll) until an element is available.
    //  - null elements are rejected with NullPointerException.
    //
    // Implementation: doubly linked list with sentinel head and tail nodes and
    // fine-grained per-node locks. Every operation locks at most two adjacent
    // nodes, always in left-to-right list order, so deadlock is impossible.
    // The "prev" pointer of a node is guarded by the lock of its predecessor.
    // Operations at opposite ends of a long deque do not contend with each other.
    //
    // A small counter monitor (held only for a few instructions) tracks the
    // number of available elements and is used for blocking. An element is
    // "reserved" by decrementing the counter before the structural removal,
    // which guarantees that the removal always finds a node.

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

    private final Object countLock = new Object();
    private int count = 0; // guarded by countLock

    public ConcurrentDeque() {
        head.next = tail;
        tail.prev = head;
    }

    // ---------- insertion ----------

    public void addFirst(E e) {
        if (e == null) throw new NullPointerException();
        Node<E> node = new Node<E>(e);
        synchronized (head) {
            Node<E> first = head.next;
            node.prev = head;
            node.next = first;
            head.next = node;
            first.prev = node; // guarded by head's lock (head is first's predecessor)
        }
        published();
    }

    public void addLast(E e) {
        if (e == null) throw new NullPointerException();
        Node<E> node = new Node<E>(e);
        while (true) {
            Node<E> last = tail.prev;
            synchronized (last) {
                if (!last.removed && last.next == tail) {
                    node.prev = last;
                    node.next = tail;
                    last.next = node;
                    tail.prev = node; // guarded by last's lock
                    break;
                }
            }
        }
        published();
    }

    private void published() {
        synchronized (countLock) {
            count++;
            countLock.notifyAll();
        }
    }

    // ---------- non-blocking removal ----------

    public E pollFirst() {
        synchronized (countLock) {
            if (count == 0) return null;
            count--;
        }
        return unlinkFirst();
    }

    public E pollLast() {
        synchronized (countLock) {
            if (count == 0) return null;
            count--;
        }
        return unlinkLast();
    }

    // ---------- blocking removal ----------

    public E takeFirst() throws InterruptedException {
        synchronized (countLock) {
            while (count == 0) {
                countLock.wait();
            }
            count--;
        }
        return unlinkFirst();
    }

    public E takeLast() throws InterruptedException {
        synchronized (countLock) {
            while (count == 0) {
                countLock.wait();
            }
            count--;
        }
        return unlinkLast();
    }

    // ---------- queries ----------

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public E peekFirst() {
        synchronized (head) {
            Node<E> first = head.next;
            return first == tail ? null : first.item;
        }
    }

    public E peekLast() {
        while (true) {
            Node<E> n = tail.prev;
            if (n == head) return null;
            Node<E> p = n.prev;
            if (p == null) continue;
            synchronized (p) {
                synchronized (n) {
                    if (!p.removed && p.next == n && !n.removed && n.next == tail) {
                        return n.item;
                    }
                }
            }
        }
    }

    // ---------- structural removal (an element is already reserved) ----------

    private E unlinkFirst() {
        while (true) {
            synchronized (head) {
                Node<E> first = head.next;
                if (first == tail) continue; // cannot persist: a reserved node exists
                synchronized (first) {
                    Node<E> second = first.next;
                    head.next = second;
                    second.prev = head; // guarded by first's lock
                    first.removed = true;
                    return first.item;
                }
            }
        }
    }

    private E unlinkLast() {
        while (true) {
            Node<E> n = tail.prev;
            if (n == head) continue; // transient/stale view; retry
            Node<E> p = n.prev;
            if (p == null) continue;
            synchronized (p) {
                synchronized (n) {
                    if (!p.removed && p.next == n && !n.removed && n.next == tail) {
                        p.next = tail;
                        tail.prev = p; // guarded by n's lock
                        n.removed = true;
                        return n.item;
                    }
                }
            }
        }
    }
}
