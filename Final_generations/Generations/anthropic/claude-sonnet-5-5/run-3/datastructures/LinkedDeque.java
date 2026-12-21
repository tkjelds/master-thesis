import java.util.function.Consumer;

/**
 * A thread-safe doubly linked deque using fine-grained (per-node) locking.
 *
 * Design:
 *  - Sentinel head and tail nodes; real elements live between them.
 *  - Every node is its own monitor. All multi-lock acquisitions follow the
 *    list's left-to-right order, which is a consistent global order because
 *    nodes are only inserted at the ends. Hence there are no deadlocks.
 *  - Front operations always lock the head sentinel; back operations always
 *    lock the tail sentinel. Operations at opposite ends of a long deque do
 *    not contend with each other.
 *  - Size is kept as two counters: frontCount (guarded by the head lock) and
 *    backCount (guarded by the tail lock). size() locks head then tail and
 *    returns their sum, which is a linearizable snapshot.
 *
 * Policy for operations that cannot complete immediately: the deque is
 * unbounded and non-blocking. pollFirst/pollLast/peekFirst/peekLast return
 * null when the deque is empty. Null elements are rejected with
 * NullPointerException.
 */
@LinkedDeque.ThreadSafe
public class LinkedDeque<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final T value;
        volatile Node<T> prev;
        volatile Node<T> next;
        boolean removed; // guarded by this node's monitor

        Node(T value) {
            this.value = value;
        }
    }

    private final Node<T> head = new Node<T>(null);
    private final Node<T> tail = new Node<T>(null);

    private long frontCount = 0; // guarded by head
    private long backCount = 0;  // guarded by tail

    public LinkedDeque() {
        head.next = tail;
        tail.prev = head;
    }

    public void addFirst(T value) {
        if (value == null) throw new NullPointerException();
        Node<T> x = new Node<T>(value);
        synchronized (head) {
            Node<T> n = head.next;
            synchronized (n) {
                x.prev = head;
                x.next = n;
                head.next = x;
                n.prev = x;
                frontCount++;
            }
        }
    }

    public void addLast(T value) {
        if (value == null) throw new NullPointerException();
        Node<T> x = new Node<T>(value);
        while (true) {
            Node<T> p = tail.prev;
            synchronized (p) {
                synchronized (tail) {
                    if (!p.removed && tail.prev == p) {
                        x.prev = p;
                        x.next = tail;
                        p.next = x;
                        tail.prev = x;
                        backCount++;
                        return;
                    }
                }
            }
        }
    }

    public T pollFirst() {
        synchronized (head) {
            Node<T> n = head.next;
            if (n == tail) return null;
            synchronized (n) {
                Node<T> m = n.next;
                synchronized (m) {
                    head.next = m;
                    m.prev = head;
                    n.removed = true;
                    frontCount--;
                    return n.value;
                }
            }
        }
    }

    public T pollLast() {
        while (true) {
            Node<T> l = tail.prev;
            if (l == head) {
                synchronized (head) {
                    synchronized (tail) {
                        if (tail.prev == head) return null;
                    }
                }
                continue;
            }
            Node<T> p = l.prev;
            synchronized (p) {
                synchronized (l) {
                    synchronized (tail) {
                        if (!p.removed && !l.removed && tail.prev == l && l.prev == p) {
                            p.next = tail;
                            tail.prev = p;
                            l.removed = true;
                            backCount--;
                            return l.value;
                        }
                    }
                }
            }
        }
    }

    public T peekFirst() {
        synchronized (head) {
            Node<T> n = head.next;
            if (n == tail) return null;
            return n.value;
        }
    }

    public T peekLast() {
        synchronized (tail) {
            Node<T> l = tail.prev;
            if (l == head) return null;
            return l.value;
        }
    }

    public int size() {
        synchronized (head) {
            synchronized (tail) {
                long s = frontCount + backCount;
                return s > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) s;
            }
        }
    }

    public boolean isEmpty() {
        synchronized (head) {
            synchronized (tail) {
                return head.next == tail;
            }
        }
    }
}
