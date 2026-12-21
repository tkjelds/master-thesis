@LinkedDeque.ThreadSafe
public final class LinkedDeque {
    @interface ThreadSafe {}


    private static final Object EMPTY = new Object();

    private static final class Node {
        Object value;
        Node prev;
        Node next;

        Node(Object value) {
            this.value = value;
        }
    }

    // Sentinels are never removed, so they are always valid lock anchors.
    private final Node head;
    private final Node tail;

    // Guards only the element count. It is always acquired after node monitors
    // and never held while acquiring a node monitor, so it cannot deadlock.
    private final Object countLock = new Object();
    private int count;

    public LinkedDeque() {
        head = new Node(null);
        tail = new Node(null);
        head.next = tail;
        tail.prev = head;
        count = 0;
    }

    /*
     * Concurrency design
     * ------------------
     * - Each node has its own intrinsic monitor. Every structural change holds the
     *   monitors of the nodes whose links it modifies.
     * - Locks are always acquired in list order (left to right): head, then the
     *   interior nodes in order, then tail. Because all acquisitions follow the same
     *   order, lock cycles cannot form.
     * - Each operation reads the neighbouring links without locks to find its
     *   target, acquires the monitors, and then re-validates the links. If validation
     *   fails because a concurrent operation changed the neighbourhood, the locks
     *   are released and the operation retries.
     * - Front operations always lock head; back operations always lock tail. Thus
     *   operations at opposite ends proceed in parallel whenever the deque is large
     *   enough that they do not touch the same nodes.
     *
     * Blocking policy
     * ---------------
     * The deque is unbounded and never blocks on insertion. Removal and peek
     * operations on an empty deque do not block: pollFirst/pollLast/peekFirst/
     * peekLast return null, and removeFirst/removeLast throw IllegalStateException.
     * Null elements are rejected with NullPointerException.
     *
     * Snapshot policy
     * ---------------
     * size() returns the count under countLock, which is updated inside the same
     * critical section as each structural change. clear() holds the head and tail
     * monitors, which every operation must also hold, so it is atomic with respect
     * to all other operations.
     */

    public void addFirst(Object e) {
        checkNotNull(e);
        Node node = new Node(e);
        while (true) {
            Node h = head;
            Node n = h.next;
            synchronized (h) {
                synchronized (n) {
                    if (h.next == n && n.prev == h) {
                        node.prev = h;
                        node.next = n;
                        h.next = node;
                        n.prev = node;
                        incrementCount();
                        return;
                    }
                }
            }
        }
    }

    public void addLast(Object e) {
        checkNotNull(e);
        Node node = new Node(e);
        while (true) {
            Node t = tail;
            Node p = t.prev;
            synchronized (p) {
                synchronized (t) {
                    if (p.next == t && t.prev == p) {
                        node.prev = p;
                        node.next = t;
                        p.next = node;
                        t.prev = node;
                        incrementCount();
                        return;
                    }
                }
            }
        }
    }

    public Object pollFirst() {
        Object v = removeFirstInternal();
        return v == EMPTY ? null : v;
    }

    public Object pollLast() {
        Object v = removeLastInternal();
        return v == EMPTY ? null : v;
    }

    public Object removeFirst() {
        Object v = removeFirstInternal();
        if (v == EMPTY) {
            throw new IllegalStateException("deque is empty");
        }
        return v;
    }

    public Object removeLast() {
        Object v = removeLastInternal();
        if (v == EMPTY) {
            throw new IllegalStateException("deque is empty");
        }
        return v;
    }

    public Object peekFirst() {
        while (true) {
            Node h = head;
            Node n = h.next;
            synchronized (h) {
                synchronized (n) {
                    if (h.next == n && n.prev == h) {
                        return (n == tail) ? null : n.value;
                    }
                }
            }
        }
    }

    public Object peekLast() {
        while (true) {
            Node t = tail;
            Node n = t.prev;
            synchronized (n) {
                synchronized (t) {
                    if (t.prev == n && n.next == t) {
                        return (n == head) ? null : n.value;
                    }
                }
            }
        }
    }

    public int size() {
        synchronized (countLock) {
            return count;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public void clear() {
        // Every operation locks either head or tail, so holding both gives
        // exclusive access to the whole chain for the duration of the clear.
        synchronized (head) {
            synchronized (tail) {
                Node n = head.next;
                while (n != tail) {
                    Node nx = n.next;
                    n.value = null;
                    n = nx;
                }
                head.next = tail;
                tail.prev = head;
                synchronized (countLock) {
                    count = 0;
                }
            }
        }
    }

    private Object removeFirstInternal() {
        while (true) {
            Node h = head;
            Node n = h.next;
            if (n == tail) {
                synchronized (h) {
                    synchronized (n) {
                        if (h.next == n) {
                            return EMPTY;
                        }
                    }
                }
                continue;
            }
            Node m = n.next;
            synchronized (h) {
                synchronized (n) {
                    synchronized (m) {
                        if (h.next == n && n.next == m && m.prev == n) {
                            Object v = n.value;
                            h.next = m;
                            m.prev = h;
                            n.value = null;
                            decrementCount();
                            return v;
                        }
                    }
                }
            }
        }
    }

    private Object removeLastInternal() {
        while (true) {
            Node t = tail;
            Node n = t.prev;
            if (n == head) {
                synchronized (head) {
                    synchronized (t) {
                        if (t.prev == head) {
                            return EMPTY;
                        }
                    }
                }
                continue;
            }
            Node p = n.prev;
            synchronized (p) {
                synchronized (n) {
                    synchronized (t) {
                        if (p.next == n && n.next == t && t.prev == n) {
                            Object v = n.value;
                            p.next = t;
                            t.prev = p;
                            n.value = null;
                            decrementCount();
                            return v;
                        }
                    }
                }
            }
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

    private static void checkNotNull(Object e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }
}
