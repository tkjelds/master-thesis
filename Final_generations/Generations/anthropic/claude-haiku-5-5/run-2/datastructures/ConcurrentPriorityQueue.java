@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<T extends Comparable<? super T>> {
    @interface ThreadSafe {}


    /*
     * Design overview
     * ---------------
     * The queue is a bounded binary min-heap stored in nodes[1..capacity]
     * (1-based, children of i are 2i and 2i+1).
     *
     * Synchronization:
     *  - heapLock (a monitor) protects only the logical size and the slot
     *    reservation step. Every operation reserves its slot under heapLock
     *    and, while still inside heapLock, acquires the root node. Since
     *    all reservations are serialized by heapLock, root acquisition order
     *    equals reservation order.
     *  - Each node has its own lock (a "locked" flag guarded by the node's
     *    monitor) and a "full" flag indicating whether it holds a valid item.
     *    Nodes are locked with hand-over-hand (lock coupling) top-down, so
     *    no operation can overtake another on a shared path.
     *  - Insertion goes top-down along the path to the reserved slot, keeping
     *    the smaller item at each level and carrying the larger one down.
     *  - Removal takes the root item as the result, fetches the last slot's
     *    item (waiting until it is fully published), and sifts it down from
     *    the root using lock coupling.
     *
     * Lock ordering: heapLock -> root -> deeper nodes (top-down). No thread
     * holding a node lock ever waits for heapLock, so there is no cycle.
     *
     * Blocking policy:
     *  - put(item) blocks (wait/notifyAll on heapLock) while the queue is full.
     *  - take() blocks while the queue is empty.
     *  - offer(item) returns false immediately if full.
     *  - poll() returns null immediately if empty.
     *  - Null elements are rejected with NullPointerException.
     *  - Internal node-lock waits are not interruptible, so a partially
     *    completed structural update can never be abandoned.
     *
     * size() reports the logical size: elements accepted minus removals
     * that have reserved a slot.
     */

    private static final class Node {
        Object item;
        boolean full;
        boolean locked;
    }

    private final int capacity;
    private final Node[] nodes;   // index 0 unused; 1..capacity used
    private final Object heapLock = new Object();
    private int size;             // guarded by heapLock

    public ConcurrentPriorityQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.nodes = new Node[capacity + 1];
        for (int i = 1; i <= capacity; i++) {
            nodes[i] = new Node();
        }
    }

    public int capacity() {
        return capacity;
    }

    public int size() {
        synchronized (heapLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    /** Non-blocking insert. Returns false if the queue is full. */
    public boolean offer(T item) {
        checkNotNull(item);
        int s;
        synchronized (heapLock) {
            if (size == capacity) {
                return false;
            }
            s = reserveSlotLocked();
        }
        insertLocked(s, item);
        return true;
    }

    /** Blocking insert. Waits while the queue is full. */
    public void put(T item) throws InterruptedException {
        checkNotNull(item);
        int s;
        synchronized (heapLock) {
            while (size == capacity) {
                heapLock.wait();
            }
            s = reserveSlotLocked();
        }
        insertLocked(s, item);
    }

    /** Non-blocking removal of the minimum. Returns null if the queue is empty. */
    public T poll() {
        int bottom;
        synchronized (heapLock) {
            if (size == 0) {
                return null;
            }
            bottom = reserveRemovalLocked();
        }
        return removeLocked(bottom);
    }

    /** Blocking removal of the minimum. Waits while the queue is empty. */
    public T take() throws InterruptedException {
        int bottom;
        synchronized (heapLock) {
            while (size == 0) {
                heapLock.wait();
            }
            bottom = reserveRemovalLocked();
        }
        return removeLocked(bottom);
    }

    // ------------------------------------------------------------------
    // Reservation (must be called while holding heapLock)
    // ------------------------------------------------------------------

    private int reserveSlotLocked() {
        size++;
        int s = size;
        lockNode(nodes[1]);          // root is acquired in reservation order
        heapLock.notifyAll();        // wake takers waiting for non-empty
        return s;
    }

    private int reserveRemovalLocked() {
        int bottom = size;
        size--;
        lockNode(nodes[1]);          // root is acquired in reservation order
        heapLock.notifyAll();        // wake putters waiting for space
        return bottom;
    }

    // ------------------------------------------------------------------
    // Insertion (caller has reserved slot s and holds the root lock)
    // ------------------------------------------------------------------

    private void insertLocked(int s, Object item) {
        Node cur = nodes[1];
        Object carry = item;
        int depth = 31 - Integer.numberOfLeadingZeros(s); // floor(log2 s)

        for (int k = depth - 1; k >= 0; k--) {
            Node next = nodes[s >>> k];
            lockNode(next);
            if (cur.full && less(carry, cur.item)) {
                Object tmp = cur.item;
                cur.item = carry;
                carry = tmp;
            }
            unlockNode(cur);
            cur = next;
        }

        // cur is slot s, locked and empty
        cur.item = carry;
        cur.full = true;
        unlockNode(cur);
    }

    // ------------------------------------------------------------------
    // Removal (caller has reserved the bottom slot and holds the root lock)
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private T removeLocked(int bottom) {
        Node root = nodes[1];
        T result = (T) root.item;

        if (bottom == 1) {
            root.item = null;
            root.full = false;
            unlockNode(root);
            return result;
        }

        int limit = bottom - 1;   // slots 1..limit remain after removal

        Node last = nodes[bottom];
        lockFull(last);           // wait until the bottom item is published
        Object carry = last.item;
        last.item = null;
        last.full = false;
        unlockNode(last);

        root.item = null;
        root.full = false;        // root is now a hole
        Node cur = root;
        int curIdx = 1;

        while (true) {
            int l = curIdx * 2;
            if (l > limit) {
                break;
            }
            Node ln = nodes[l];
            lockNode(ln);
            Node rn = null;
            int r = l + 1;
            if (r <= limit) {
                rn = nodes[r];
                lockNode(rn);
            }

            Node chosen = ln;
            int chosenIdx = l;
            if (rn != null && less(rn.item, ln.item)) {
                chosen = rn;
                chosenIdx = r;
            }
            Node other = (chosen == ln) ? rn : ln;

            if (less(chosen.item, carry)) {
                cur.item = chosen.item;
                cur.full = true;
                unlockNode(cur);
                if (other != null) {
                    unlockNode(other);
                }
                cur = chosen;
                curIdx = chosenIdx;
            } else {
                unlockNode(ln);
                if (rn != null) {
                    unlockNode(rn);
                }
                break;
            }
        }

        cur.item = carry;
        cur.full = true;
        unlockNode(cur);
        return result;
    }

    // ------------------------------------------------------------------
    // Node locking helpers (built on intrinsic monitors)
    // ------------------------------------------------------------------

    private static void lockNode(Node n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Acquires the node only once it is both unlocked and full. */
    private static void lockFull(Node n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked || !n.full) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void unlockNode(Node n) {
        synchronized (n) {
            n.locked = false;
            n.notifyAll();
        }
    }

    // ------------------------------------------------------------------
    // Utilities
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static boolean less(Object a, Object b) {
        return ((Comparable<Object>) a).compareTo(b) < 0;
    }

    private static void checkNotNull(Object o) {
        if (o == null) {
            throw new NullPointerException("null elements are not permitted");
        }
    }
}
