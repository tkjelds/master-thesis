/*
 * ThreadSafeSkipListMap: a concurrent ordered map built on a skip list.
 *
 * Concurrency design (lazy skip list):
 *  - get, containsKey, isEmpty and the search phase of put/remove are lock-free.
 *    They read volatile links and flags only and never block.
 *  - Structural changes lock only the affected nodes (the predecessors at each
 *    level, plus the victim for removals). Nodes are locked in a single global
 *    order (decreasing key), which prevents deadlock. Operations on disjoint
 *    key ranges therefore proceed in parallel.
 *  - Each node's monitor provides mutual exclusion for its owner field and is
 *    also the condition variable for "fully linked" and "unlinked" state.
 *  - Every wait is guarded by a while loop. Waits are not interruptible; if an
 *    interrupt arrives while waiting, the interrupt status is re-asserted on return.
 *
 * Policy for operations that cannot complete immediately:
 *  - The map is unbounded, so put never blocks.
 *  - get, containsKey, remove, pollFirst and isEmpty never block. They return null
 *    or false when the key or entry is absent or the map is empty.
 *  - takeFirst blocks (wait/notifyAll) until at least one entry exists.
 *  - Waits on a node in the middle of insertion or removal are bounded, because
 *    those operations always complete.
 *
 * Null keys and null values are rejected with NullPointerException.
 * Keys must be mutually comparable through Comparable.
 */
@ThreadSafeSkipListMap.ThreadSafe
public final class ThreadSafeSkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 32;

    private final Node<K, V> head;
    private final Object emptyMonitor = new Object();
    private volatile int waiters;

    /** Immutable key/value pair returned by pollFirst and takeFirst. */
    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public K getKey() {
            return key;
        }

        public V getValue() {
            return value;
        }
    }

    private static final class Node<K, V> {
        final K key;
        final int topLevel;
        volatile V value;
        // Copy-on-write array: a writer holding this node's lock replaces the array.
        volatile Node<K, V>[] next;
        volatile boolean marked;
        volatile boolean fullyLinked;
        volatile boolean unlinked;
        // Lock ownership for this node. Guarded by the node's monitor.
        Thread owner;

        Node(K key, V value, Node<K, V>[] next) {
            this.key = key;
            this.value = value;
            this.next = next;
            this.topLevel = next.length - 1;
        }

        Node<K, V> next(int level) {
            return next[level];
        }

        // Caller must hold this node's lock, or the node must be unpublished.
        void setNext(int level, Node<K, V> n) {
            Node<K, V>[] copy = next.clone();
            copy[level] = n;
            next = copy;
        }

        void lock() {
            synchronized (this) {
                while (owner != null) {
                    waitNoInterrupt(this);
                }
                owner = Thread.currentThread();
            }
        }

        void unlock() {
            synchronized (this) {
                owner = null;
                notifyAll();
            }
        }

        void publish() {
            synchronized (this) {
                fullyLinked = true;
                notifyAll();
            }
        }

        void awaitFullyLinked() {
            synchronized (this) {
                while (!fullyLinked) {
                    waitNoInterrupt(this);
                }
            }
        }

        void awaitUnlinked() {
            synchronized (this) {
                while (!unlinked) {
                    waitNoInterrupt(this);
                }
            }
        }
    }

    public ThreadSafeSkipListMap() {
        this.head = new Node<K, V>(null, null, ThreadSafeSkipListMap.<K, V>newNodeArray(MAX_LEVEL));
    }

    /**
     * Associates value with key. Returns the previous value, or null if the key was absent.
     */
    public V put(K key, V value) {
        checkKey(key);
        checkValue(value);
        Node<K, V>[] preds = newNodeArray(MAX_LEVEL);
        Node<K, V>[] succs = newNodeArray(MAX_LEVEL);
        retry:
        while (true) {
            int lFound = findNode(key, preds, succs);
            if (lFound != -1) {
                Node<K, V> found = succs[lFound];
                found.awaitFullyLinked();
                found.lock();
                if (!found.marked) {
                    V old = found.value;
                    found.value = value;
                    found.unlock();
                    return old;
                }
                found.unlock();
                found.awaitUnlinked();
                continue retry;
            }

            int top = randomLevel();
            Node<K, V>[] locked = newNodeArray(top + 1);
            int nLocked = 0;
            boolean valid = true;
            Node<K, V> prevPred = null;
            for (int level = 0; valid && level <= top; level++) {
                Node<K, V> pred = preds[level];
                Node<K, V> succ = succs[level];
                if (pred != prevPred) {
                    pred.lock();
                    locked[nLocked++] = pred;
                    prevPred = pred;
                }
                valid = !pred.marked && (succ == null || !succ.marked) && pred.next(level) == succ;
            }
            if (!valid) {
                unlockAll(locked, nLocked);
                continue retry;
            }

            Node<K, V>[] nextArr = newNodeArray(top + 1);
            for (int level = 0; level <= top; level++) {
                nextArr[level] = succs[level];
            }
            Node<K, V> node = new Node<K, V>(key, value, nextArr);
            for (int level = 0; level <= top; level++) {
                preds[level].setNext(level, node);
            }
            node.publish();
            unlockAll(locked, nLocked);
            signalIfWaiters();
            return null;
        }
    }

    /** Returns the value mapped to key, or null if absent. Lock-free. */
    public V get(K key) {
        checkKey(key);
        Node<K, V> n = searchNode(key);
        if (n != null && n.fullyLinked && !n.marked) {
            return n.value;
        }
        return null;
    }

    /** Returns true if key is present. Lock-free. */
    public boolean containsKey(K key) {
        checkKey(key);
        Node<K, V> n = searchNode(key);
        return n != null && n.fullyLinked && !n.marked;
    }

    /**
     * Removes key. Returns the removed value, or null if the key was absent.
     */
    public V remove(K key) {
        checkKey(key);
        Node<K, V>[] preds = newNodeArray(MAX_LEVEL);
        Node<K, V>[] succs = newNodeArray(MAX_LEVEL);
        Node<K, V> victim = null;
        while (true) {
            int lFound = findNode(key, preds, succs);
            if (victim == null) {
                if (lFound == -1) {
                    return null;
                }
                Node<K, V> cand = succs[lFound];
                if (!cand.fullyLinked || cand.marked || cand.topLevel != lFound) {
                    return null;
                }
                cand.lock();
                if (cand.marked) {
                    cand.unlock();
                    return null;
                }
                cand.marked = true;
                victim = cand;
            }

            int top = victim.topLevel;
            Node<K, V>[] locked = newNodeArray(top + 1);
            int nLocked = 0;
            boolean valid = true;
            Node<K, V> prevPred = null;
            for (int level = 0; valid && level <= top; level++) {
                Node<K, V> pred = preds[level];
                if (pred != prevPred) {
                    pred.lock();
                    locked[nLocked++] = pred;
                    prevPred = pred;
                }
                valid = !pred.marked && pred.next(level) == victim;
            }
            if (valid) {
                for (int level = top; level >= 0; level--) {
                    preds[level].setNext(level, victim.next(level));
                }
            }
            unlockAll(locked, nLocked);
            if (valid) {
                V old = victim.value;
                victim.unlinked = true;
                victim.unlock();
                return old;
            }
            // Validation failed: the victim stays claimed and locked; search again.
        }
    }

    /**
     * Removes and returns the entry with the smallest key that is visible at the time
     * of the scan, or null if the map is empty. Never blocks.
     */
    public Entry<K, V> pollFirst() {
        while (true) {
            Node<K, V> first = firstLive();
            if (first == null) {
                return null;
            }
            K k = first.key;
            V v = remove(k);
            if (v != null) {
                return new Entry<K, V>(k, v);
            }
            // The node was removed concurrently; scan again.
        }
    }

    /**
     * Removes and returns the first entry, blocking while the map is empty.
     */
    public Entry<K, V> takeFirst() {
        while (true) {
            Entry<K, V> e = pollFirst();
            if (e != null) {
                return e;
            }
            awaitNonEmpty();
        }
    }

    /** Returns true if no entries are visible. Weakly consistent under concurrency. */
    public boolean isEmpty() {
        return firstLive() == null;
    }

    // ---------------------------------------------------------------- internals

    private Node<K, V> firstLive() {
        Node<K, V> n = head.next(0);
        while (n != null && (!n.fullyLinked || n.marked)) {
            n = n.next(0);
        }
        return n;
    }

    private Node<K, V> searchNode(K key) {
        Node<K, V> pred = head;
        Node<K, V> found = null;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next(level);
            while (curr != null && key.compareTo(curr.key) > 0) {
                pred = curr;
                curr = pred.next(level);
            }
            if (found == null && curr != null && key.compareTo(curr.key) == 0) {
                found = curr;
            }
        }
        return found;
    }

    /**
     * Fills preds and succs for every level. Returns the highest level at which
     * a node with the key was found, or -1 if none.
     */
    private int findNode(K key, Node<K, V>[] preds, Node<K, V>[] succs) {
        int lFound = -1;
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next(level);
            while (curr != null && key.compareTo(curr.key) > 0) {
                pred = curr;
                curr = pred.next(level);
            }
            if (lFound == -1 && curr != null && key.compareTo(curr.key) == 0) {
                lFound = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    private void awaitNonEmpty() {
        synchronized (emptyMonitor) {
            waiters++;
            try {
                while (firstLive() == null) {
                    waitNoInterrupt(emptyMonitor);
                }
            } finally {
                waiters--;
            }
        }
    }

    private void signalIfWaiters() {
        if (waiters > 0) {
            synchronized (emptyMonitor) {
                emptyMonitor.notifyAll();
            }
        }
    }

    private static int randomLevel() {
        int level = 0;
        while (level < MAX_LEVEL - 1 && Math.random() < 0.5) {
            level++;
        }
        return level;
    }

    private static <K, V> void unlockAll(Node<K, V>[] nodes, int count) {
        for (int i = 0; i < count; i++) {
            nodes[i].unlock();
        }
    }

    /**
     * Waits once on the monitor, which the caller must hold. Interrupts are absorbed
     * during the wait and re-asserted on return, so callers can loop safely.
     */
    private static void waitNoInterrupt(Object monitor) {
        boolean interrupted = false;
        while (true) {
            try {
                monitor.wait();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V>[] newNodeArray(int n) {
        return (Node<K, V>[]) new Node[n];
    }

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key must not be null");
        }
    }

    private static void checkValue(Object value) {
        if (value == null) {
            throw new NullPointerException("value must not be null");
        }
    }
}
