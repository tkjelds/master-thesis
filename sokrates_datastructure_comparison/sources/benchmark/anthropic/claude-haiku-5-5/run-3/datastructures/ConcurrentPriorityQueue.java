@ConcurrentPriorityQueue.ThreadSafe
public final class ConcurrentPriorityQueue<E extends Comparable<? super E>> {
    @interface ThreadSafe {}


    // Node states. Written only while holding the node's logical lock.
    private static final int EMPTY = 0;
    private static final int INSERTING = 1;
    private static final int AVAILABLE = 2;

    /**
     * A heap slot. The logical lock is the 'locked' flag, acquired and released
     * with the node's intrinsic monitor (wait/notifyAll). Item and state are
     * guarded by that logical lock; the state is volatile so it may also be
     * read by threads waiting for an insertion to finish.
     */
    private static final class Node {
        boolean locked;          // guarded by this node's monitor
        volatile int state = EMPTY;
        Object item;             // guarded by the logical lock
    }

    private final int capacity;
    private final Node[] nodes;          // indices 1..capacity; index 0 unused
    private final Object stateMonitor = new Object();
    private volatile int size;           // written only under the root's logical lock

    /*
     * Concurrency design
     * ------------------
     * The queue is a binary max-heap (largest element first, like C++ std::priority_queue)
     * stored in an array. Each slot has its own logical lock, and operations use
     * hand-over-hand (lock-coupling) locking that always proceeds from the root downward,
     * so no deadlock cycles are possible. Every operation first acquires the root's
     * logical lock, which orders operations and protects 'size'. An operation releases
     * the root as soon as it has locked the next node on its path. Operations on
     * disjoint subtrees therefore proceed concurrently.
     *
     * An insertion allocates slot t = size + 1 under the root lock and marks it INSERTING.
     * It then pushes its element down the path from the root to t, swapping with larger
     * ancestors as needed. A removal takes the last slot, waits (without holding any
     * node lock other than the root) until that slot is no longer INSERTING, moves its
     * element to the root, and sifts it down. A sift treats INSERTING or EMPTY children
     * as absent; any such child is filled later by an insertion that is ordered after it.
     *
     * Blocking policy: put() blocks while the queue is full, take() blocks while it is
     * empty. offer(), poll() and peek() never block. Blocking waits are guarded by while
     * loops on a dedicated monitor and are never performed while holding a node lock.
     * Null elements are rejected with NullPointerException. The capacity must be at least 1.
     */

    public ConcurrentPriorityQueue(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1");
        }
        this.capacity = capacity;
        this.nodes = new Node[capacity + 1];
        for (int i = 1; i <= capacity; i++) {
            nodes[i] = new Node();
        }
        this.size = 0;
    }

    /** Inserts the element, blocking while the queue is full. */
    public void put(E e) throws InterruptedException {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        while (true) {
            Node root = nodes[1];
            lock(root);
            if (size < capacity) {
                insertLocked(e);          // releases root
                signalStateChange();
                return;
            }
            unlock(root);
            synchronized (stateMonitor) {
                while (size >= capacity) {
                    stateMonitor.wait();
                }
            }
        }
    }

    /** Removes and returns the largest element, blocking while the queue is empty. */
    public E take() throws InterruptedException {
        while (true) {
            Node root = nodes[1];
            lock(root);
            if (size > 0) {
                E result = removeLocked();   // releases root
                signalStateChange();
                return result;
            }
            unlock(root);
            synchronized (stateMonitor) {
                while (size == 0) {
                    stateMonitor.wait();
                }
            }
        }
    }

    /** Inserts the element if there is room; never blocks. Returns false if full. */
    public boolean offer(E e) {
        if (e == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node root = nodes[1];
        lock(root);
        if (size < capacity) {
            insertLocked(e);                 // releases root
            signalStateChange();
            return true;
        }
        unlock(root);
        return false;
    }

    /** Removes and returns the largest element, or null if empty; never blocks. */
    public E poll() {
        Node root = nodes[1];
        lock(root);
        if (size == 0) {
            unlock(root);
            return null;
        }
        E result = removeLocked();           // releases root
        signalStateChange();
        return result;
    }

    /** Returns the largest element without removing it, or null if empty. */
    public E peek() {
        Node root = nodes[1];
        lock(root);
        try {
            if (size == 0) {
                return null;
            }
            return cast(root.item);
        } finally {
            unlock(root);
        }
    }

    /** Returns a consistent snapshot of the number of elements. */
    public int size() {
        Node root = nodes[1];
        lock(root);
        try {
            return size;
        } finally {
            unlock(root);
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public int capacity() {
        return capacity;
    }

    // ------------------------------------------------------------------
    // Internal operations. The caller must hold the root's logical lock on entry.
    // Each of these releases the root's logical lock before returning.
    // ------------------------------------------------------------------

    private void insertLocked(E value) {
        int t = size + 1;
        Node root = nodes[1];

        if (t == 1) {
            root.item = value;
            root.state = AVAILABLE;
            size = 1;
            unlock(root);
            return;
        }

        // Allocate the slot under the root lock and mark it as being filled.
        Node target = nodes[t];
        lock(target);
        target.state = INSERTING;
        unlock(target);
        size = t;

        // Push the element down the path from the root to the target, hand over hand.
        int d = depth(t);
        Object carry = value;
        Node cur = root;                     // root logical lock is held
        for (int j = 1; j <= d; j++) {
            if (cmp(carry, cur.item) > 0) {  // carry has higher priority: keep it at cur
                Object tmp = cur.item;
                cur.item = carry;
                carry = tmp;
            }
            Node next = nodes[t >> (d - j)];
            lock(next);
            unlock(cur);
            cur = next;
        }
        // cur is the target node.
        cur.item = carry;
        cur.state = AVAILABLE;
        unlock(cur);
    }

    private E removeLocked() {
        // Precondition: size > 0 and the root's logical lock is held.
        int b = size;
        size = b - 1;
        Node root = nodes[1];

        if (b == 1) {
            Object result = root.item;
            root.item = null;
            root.state = EMPTY;
            unlock(root);
            return cast(result);
        }

        // Take the last slot. Wait for its insertion to finish if necessary.
        // The root lock is held during this wait; the inserting thread has already
        // passed the root and needs no root lock to finish.
        Node bottom = nodes[b];
        lock(bottom);
        while (bottom.state == INSERTING) {
            unlock(bottom);
            awaitNotInserting(bottom);
            lock(bottom);
        }
        Object moving = bottom.item;
        bottom.item = null;
        bottom.state = EMPTY;
        unlock(bottom);

        Object result = root.item;
        root.item = moving;
        siftDown();                          // releases the root lock
        return cast(result);
    }

    /** Sifts the root's item down. The root's logical lock is held on entry and released on exit. */
    private void siftDown() {
        Node cur = nodes[1];
        int i = 1;
        while (true) {
            int l = i << 1;
            int r = l + 1;
            Node left = null;
            Node right = null;

            if (l <= capacity) {
                lock(nodes[l]);
                if (nodes[l].state == AVAILABLE) {
                    left = nodes[l];
                } else {
                    unlock(nodes[l]);
                }
            }
            if (r <= capacity) {
                lock(nodes[r]);
                if (nodes[r].state == AVAILABLE) {
                    right = nodes[r];
                } else {
                    unlock(nodes[r]);
                }
            }

            Node best;
            if (left != null && right != null) {
                best = cmp(left.item, right.item) >= 0 ? left : right;
            } else if (left != null) {
                best = left;
            } else {
                best = right;
            }

            if (best == null || cmp(best.item, cur.item) <= 0) {
                if (left != null) {
                    unlock(left);
                }
                if (right != null) {
                    unlock(right);
                }
                unlock(cur);
                return;
            }

            Node other = (best == left) ? right : left;
            if (other != null) {
                unlock(other);
            }
            Object tmp = cur.item;
            cur.item = best.item;
            best.item = tmp;
            unlock(cur);

            cur = best;
            i = (best == left) ? l : r;
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Acquires the logical lock of a node. Waits are uninterruptible; the interrupt is restored. */
    private static void lock(Node n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.locked) {
                try {
                    n.wait();
                } catch (InterruptedException ie) {
                    interrupted = true;
                }
            }
            n.locked = true;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Releases the logical lock of a node and wakes all threads waiting on it. */
    private static void unlock(Node n) {
        synchronized (n) {
            n.locked = false;
            n.notifyAll();
        }
    }

    /** Waits until the node is no longer INSERTING. Does not hold the node's logical lock. */
    private static void awaitNotInserting(Node n) {
        boolean interrupted = false;
        synchronized (n) {
            while (n.state == INSERTING) {
                try {
                    n.wait();
                } catch (InterruptedException ie) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void signalStateChange() {
        synchronized (stateMonitor) {
            stateMonitor.notifyAll();
        }
    }

    private static int depth(int t) {
        int d = 0;
        while ((t >> (d + 1)) > 0) {
            d++;
        }
        return d;
    }

    @SuppressWarnings("unchecked")
    private static int cmp(Object a, Object b) {
        return ((Comparable<Object>) a).compareTo(b);
    }

    @SuppressWarnings("unchecked")
    private E cast(Object o) {
        return (E) o;
    }
}
