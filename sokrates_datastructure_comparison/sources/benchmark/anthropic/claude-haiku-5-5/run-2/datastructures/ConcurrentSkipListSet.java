/**
 * Thread-safe skip-list-based ordered set.
 *
 * Concurrency design (lazy skip list with fine-grained monitors):
 *  - Reads (contains) are lock-free. Each node's forward-pointer array is
 *    copy-on-write and published through a volatile field, so a reader always
 *    sees an immutable, fully written array.
 *  - Writers lock only the predecessor nodes they modify (plus the victim node
 *    for removal), always in non-increasing key order, which prevents deadlock.
 *    Locks are then validated; on failure the operation retries.
 *  - Insertion becomes visible to contains() only once it is fully linked.
 *  - Removal is logical (mark) followed by physical unlinking under locks.
 *
 * Capacity / blocking policy:
 *  - The set has a fixed capacity (default: Integer.MAX_VALUE).
 *  - add(x) blocks (wait/notifyAll) while the set is full, i.e. while the number
 *    of committed elements plus in-flight insertions equals the capacity. This
 *    applies even if x is already present, because the slot is reserved first.
 *  - remove(x) never blocks; it frees a slot and wakes blocked adders.
 *  - contains(x) and size() never block.
 *  - An add/remove that finds a concurrent in-flight operation on the same key
 *    waits (wait/notifyAll on that node) only until that operation completes.
 *  - Null elements are rejected with NullPointerException.
 *  - Interrupts received while blocked are deferred: the operation keeps waiting
 *    and the thread's interrupt status is restored before returning.
 */
@ConcurrentSkipListSet.ThreadSafe
public final class ConcurrentSkipListSet<T extends Comparable<? super T>> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 32;
    private static final int TRUE = 1;
    private static final int FALSE = 0;
    private static final int RETRY = 2;

    private final Node head;
    private final Node tail;
    private final int capacity;

    // Guards the element counters; held only for short counter updates.
    private final Object countLock = new Object();
    private int size;      // committed elements
    private int reserved;  // committed elements + in-flight adds

    public ConcurrentSkipListSet() {
        this(Integer.MAX_VALUE);
    }

    public ConcurrentSkipListSet(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.head = new Node(null, MAX_LEVEL - 1, MAX_LEVEL);
        this.tail = new Node(null, MAX_LEVEL - 1, MAX_LEVEL);
        this.head.fullyLinked = true;
        this.tail.fullyLinked = true;
        for (int l = 0; l < MAX_LEVEL; l++) {
            head.next[l] = tail;
        }
    }

    /**
     * Adds the element. Blocks while the set is full. Returns true if the
     * element was added, false if it was already present.
     */
    public boolean add(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        reserve();
        boolean added = false;
        try {
            added = insert(value);
        } finally {
            synchronized (countLock) {
                if (added) {
                    size++;
                } else {
                    reserved--;
                }
                countLock.notifyAll();
            }
        }
        return added;
    }

    /**
     * Removes the element. Returns true if it was present and removed.
     * Never blocks.
     */
    public boolean remove(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        boolean removed = delete(value);
        if (removed) {
            synchronized (countLock) {
                size--;
                reserved--;
                countLock.notifyAll();
            }
        }
        return removed;
    }

    /** Lock-free membership test. Never blocks. */
    public boolean contains(T value) {
        if (value == null) {
            throw new NullPointerException("null elements are not permitted");
        }
        Node pred = head;
        Node found = null;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node curr = pred.next[level];
            while (compare(curr, value) < 0) {
                pred = curr;
                curr = pred.next[level];
            }
            if (found == null && compare(curr, value) == 0) {
                found = curr;
            }
        }
        return found != null && found.fullyLinked && !found.marked;
    }

    /** Returns the number of committed elements. Never blocks. */
    public int size() {
        synchronized (countLock) {
            return size;
        }
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public int capacity() {
        return capacity;
    }

    // ------------------------------------------------------------------
    // Capacity reservation
    // ------------------------------------------------------------------

    private void reserve() {
        boolean interrupted = false;
        synchronized (countLock) {
            while (reserved >= capacity) {
                try {
                    countLock.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            reserved++;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------
    // Internal insertion / deletion
    // ------------------------------------------------------------------

    private boolean insert(T value) {
        int top = randomLevel();
        Node node = new Node(value, top, top + 1);
        Node[] preds = new Node[MAX_LEVEL];
        Node[] succs = new Node[MAX_LEVEL];

        while (true) {
            int lFound = find(value, preds, succs);
            if (lFound != -1) {
                Node found = succs[lFound];
                if (awaitLinkedOrRemoved(found)) {
                    return false; // duplicate present
                }
                continue; // found node was removed concurrently; retry
            }

            int r = lockPreds(preds, succs, 0, top, null, (p, s) -> {
                for (int l = 0; l <= top; l++) {
                    node.next[l] = s[l];
                }
                for (int l = 0; l <= top; l++) {
                    p[l].setNext(l, node);
                }
                return TRUE;
            });

            if (r == TRUE) {
                publish(node);
                return true;
            }
        }
    }

    private boolean delete(T value) {
        Node[] preds = new Node[MAX_LEVEL];
        Node[] succs = new Node[MAX_LEVEL];

        while (true) {
            int lFound = find(value, preds, succs);
            if (lFound == -1) {
                return false;
            }
            Node victim = succs[lFound];
            if (!victim.fullyLinked) {
                // Insertion not yet linearized; the key is logically absent.
                return false;
            }

            synchronized (victim) {
                if (victim.marked) {
                    return false; // another remover already logically removed it
                }
                victim.marked = true; // linearization point of removal

                while (true) {
                    find(value, preds, succs);
                    int r = lockPreds(preds, succs, 0, victim.topLayer, victim, (p, s) -> {
                        for (int l = victim.topLayer; l >= 0; l--) {
                            p[l].setNext(l, victim.next[l]);
                        }
                        victim.unlinked = true;
                        victim.notifyAll();
                        return TRUE;
                    });
                    if (r == TRUE) {
                        return true;
                    }
                }
            }
        }
    }

    /**
     * Waits until the node is fully linked, and then until it is either live
     * or unlinked by a remover. Returns true if the node is live (duplicate
     * present), false if it was removed and the caller should retry.
     */
    private boolean awaitLinkedOrRemoved(Node found) {
        boolean interrupted = false;
        boolean present;
        synchronized (found) {
            while (!found.fullyLinked) {
                try {
                    found.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            while (found.marked && !found.unlinked) {
                try {
                    found.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            present = !found.marked;
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return present;
    }

    private void publish(Node node) {
        synchronized (node) {
            node.fullyLinked = true;
            node.notifyAll();
        }
    }

    // ------------------------------------------------------------------
    // Locking and validation
    // ------------------------------------------------------------------

    /**
     * Recursively acquires the monitors of preds[level..top] in bottom-up
     * order (non-increasing key order, so deadlock-free). Once all are held,
     * validates the predecessor/successor links and, if valid, runs body while
     * still holding every lock. Returns RETRY if validation fails.
     */
    private int lockPreds(Node[] preds, Node[] succs, int level, int top,
                          Node victim, Body body) {
        if (level > top) {
            for (int l = 0; l <= top; l++) {
                Node p = preds[l];
                Node s = succs[l];
                if (p.marked || p.next[l] != s || (s != victim && s.marked)) {
                    return RETRY;
                }
            }
            return body.apply(preds, succs);
        }
        synchronized (preds[level]) {
            return lockPreds(preds, succs, level + 1, top, victim, body);
        }
    }

    // ------------------------------------------------------------------
    // Search and helpers
    // ------------------------------------------------------------------

    /**
     * Lock-free search. Fills preds/succs for every level and returns the
     * highest level at which the key was found, or -1 if absent.
     */
    private int find(T key, Node[] preds, Node[] succs) {
        int found = -1;
        Node pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node curr = pred.next[level];
            while (compare(curr, key) < 0) {
                pred = curr;
                curr = pred.next[level];
            }
            if (found == -1 && compare(curr, key) == 0) {
                found = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return found;
    }

    @SuppressWarnings("unchecked")
    private int compare(Node n, T key) {
        if (n == tail) {
            return 1;
        }
        if (n == head) {
            return -1;
        }
        return ((Comparable<? super T>) n.value).compareTo(key);
    }

    private static int randomLevel() {
        long x = System.nanoTime() + Thread.currentThread().getId() * 0x9E3779B97F4A7C15L;
        x ^= (x >>> 33);
        x *= 0xff51afd7ed558ccdL;
        x ^= (x >>> 33);
        int level = 0;
        while (level < MAX_LEVEL - 1 && (x & 1L) == 1L) {
            level++;
            x >>>= 1;
        }
        return level;
    }

    // ------------------------------------------------------------------
    // Internal types
    // ------------------------------------------------------------------

    private interface Body {
        int apply(Node[] preds, Node[] succs);
    }

    private static final class Node {
        final Object value;
        final int topLayer;
        // Copy-on-write: arrays are never mutated after being published.
        volatile Node[] next;
        volatile boolean fullyLinked;
        volatile boolean marked;
        volatile boolean unlinked;

        Node(Object value, int topLayer, int links) {
            this.value = value;
            this.topLayer = topLayer;
            this.next = new Node[links];
        }

        // Caller must hold this node's monitor.
        void setNext(int level, Node n) {
            Node[] copy = next.clone();
            copy[level] = n;
            next = copy;
        }
    }
}
