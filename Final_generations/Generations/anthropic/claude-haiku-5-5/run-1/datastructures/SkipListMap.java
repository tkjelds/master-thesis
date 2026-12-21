/**
 * Thread-safe ordered map implemented as a concurrent skip list.
 *
 * Concurrency design (lazy skip list):
 *  - get / containsKey are lock-free: they traverse using volatile links and
 *    check the fullyLinked / marked flags of the candidate node.
 *  - put / remove lock only the nodes they modify (predecessors of the affected
 *    levels, plus the victim node for removal), in a consistent order
 *    (victim first, then predecessors by descending key), so no deadlock occurs.
 *    Operations on unrelated keys proceed in parallel. There is no global lock.
 *  - Size is kept under a small dedicated monitor that is held only for the
 *    increment/decrement/read itself.
 *
 * Blocking / failure policy:
 *  - The map is unbounded, so put never blocks because the structure is full.
 *  - get, containsKey, and remove never block on an empty or absent key; they
 *    return null / false immediately.
 *  - The only waits are short, guarded waits for a concurrent operation on the
 *    same key to finish linking (fully linked) or unlinking (removed). All waits
 *    are guarded by while loops and use wait/notifyAll on the node's monitor.
 *  - Null keys and null values are rejected with NullPointerException.
 *  - Keys must implement Comparable; otherwise IllegalArgumentException is thrown.
 *  - Interrupts received while waiting do not abort the operation; the interrupt
 *    status is restored before the method returns.
 */
@SkipListMap.ThreadSafe
public final class SkipListMap<K, V> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 32;

    private static final class Ref<K, V> {
        volatile Node<K, V> node;
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final int topLevel;
        final Ref<K, V>[] next;
        volatile boolean marked;
        volatile boolean fullyLinked;
        volatile boolean unlinked;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int topLevel) {
            this.key = key;
            this.value = value;
            this.topLevel = topLevel;
            this.next = (Ref<K, V>[]) new Ref[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                this.next[i] = new Ref<K, V>();
            }
        }
    }

    private final Node<K, V> head;
    private final Object sizeLock = new Object();
    private int size; // guarded by sizeLock

    public SkipListMap() {
        this.head = new Node<K, V>(null, null, MAX_LEVEL - 1);
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /**
     * Associates value with key. Returns the previous value, or null if the key
     * was absent.
     */
    public V put(K key, V value) {
        checkKey(key);
        if (value == null) {
            throw new NullPointerException("value must not be null");
        }
        Node<K, V>[] preds = newPathArray();
        Node<K, V>[] succs = newPathArray();
        int topLevel = randomLevel();
        Node<K, V> node = null;
        boolean interrupted = false;
        try {
            while (true) {
                int lFound = find(key, preds, succs);
                if (lFound != -1) {
                    Node<K, V> found = succs[lFound];
                    synchronized (found) {
                        while (!found.fullyLinked && !found.marked) {
                            interrupted = awaitMonitor(found, interrupted);
                        }
                        if (!found.marked) {
                            V old = found.value;
                            found.value = value;
                            return old;
                        }
                        // Node is being removed: wait until it is unlinked, then retry.
                        while (!found.unlinked) {
                            interrupted = awaitMonitor(found, interrupted);
                        }
                    }
                    continue;
                }
                if (node == null) {
                    node = new Node<K, V>(key, value, topLevel);
                }
                if (lockPredsAndLink(0, topLevel, preds, succs, node)) {
                    synchronized (node) {
                        node.notifyAll();
                    }
                    synchronized (sizeLock) {
                        size++;
                    }
                    return null;
                }
                // Validation failed due to a concurrent modification; retry.
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Returns the value mapped to key, or null if absent. Lock-free.
     */
    public V get(K key) {
        checkKey(key);
        Node<K, V> n = liveNode(key);
        return n == null ? null : n.value;
    }

    /**
     * Returns true if the key is present. Lock-free.
     */
    public boolean containsKey(K key) {
        checkKey(key);
        return liveNode(key) != null;
    }

    /**
     * Removes key. Returns the removed value, or null if the key was absent
     * (or was concurrently removed by another thread).
     */
    public V remove(K key) {
        checkKey(key);
        Node<K, V>[] preds = newPathArray();
        Node<K, V>[] succs = newPathArray();
        int lFound = find(key, preds, succs);
        if (lFound == -1) {
            return null;
        }
        Node<K, V> victim = succs[lFound];
        if (!okToDelete(victim, lFound)) {
            return null;
        }
        V old;
        synchronized (victim) {
            if (victim.marked) {
                return null;
            }
            victim.marked = true;
            while (true) {
                find(key, preds, succs);
                if (unlinkRec(0, victim.topLevel, preds, victim)) {
                    break;
                }
            }
            old = victim.value;
            victim.unlinked = true;
            victim.notifyAll();
        }
        synchronized (sizeLock) {
            size--;
        }
        return old;
    }

    /**
     * Returns the number of mappings. The value is a point-in-time count
     * maintained under a short dedicated monitor.
     */
    public int size() {
        synchronized (sizeLock) {
            return size;
        }
    }

    /**
     * Returns true if the map currently has no mappings.
     */
    public boolean isEmpty() {
        return size() == 0;
    }

    // ------------------------------------------------------------------
    // Internal helpers
    // ------------------------------------------------------------------

    private static void checkKey(Object key) {
        if (key == null) {
            throw new NullPointerException("key must not be null");
        }
        if (!(key instanceof Comparable)) {
            throw new IllegalArgumentException("key must implement Comparable");
        }
    }

    @SuppressWarnings("unchecked")
    private int compare(K a, K b) {
        return ((Comparable<Object>) a).compareTo(b);
    }

    @SuppressWarnings("unchecked")
    private static <K, V> Node<K, V>[] newPathArray() {
        return (Node<K, V>[]) new Node[MAX_LEVEL];
    }

    private static int randomLevel() {
        int lvl = 0;
        while (lvl < MAX_LEVEL - 1 && Math.random() < 0.5) {
            lvl++;
        }
        return lvl;
    }

    private static boolean okToDelete(Node<?, ?> node, int lFound) {
        return node.fullyLinked && node.topLevel == lFound && !node.marked;
    }

    private static boolean awaitMonitor(Object monitor, boolean interrupted) {
        try {
            monitor.wait();
        } catch (InterruptedException e) {
            return true;
        }
        return interrupted;
    }

    /**
     * Lock-free search. Fills preds/succs for every level and returns the
     * highest level at which the key was found, or -1 if absent.
     */
    private int find(K key, Node<K, V>[] preds, Node<K, V>[] succs) {
        int lFound = -1;
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].node;
            while (curr != null && compare(curr.key, key) < 0) {
                pred = curr;
                curr = pred.next[level].node;
            }
            if (lFound == -1 && curr != null && compare(curr.key, key) == 0) {
                lFound = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    /** Lock-free lookup returning a fully linked, unmarked node, or null. */
    private Node<K, V> liveNode(K key) {
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].node;
            while (curr != null && compare(curr.key, key) < 0) {
                pred = curr;
                curr = pred.next[level].node;
            }
            if (curr != null && compare(curr.key, key) == 0) {
                if (curr.fullyLinked && !curr.marked) {
                    return curr;
                }
                return null;
            }
        }
        return null;
    }

    /**
     * Locks predecessors bottom-up (recursively, so monitors are released in
     * proper nesting order), validates them, and links the node if valid.
     */
    private boolean lockPredsAndLink(int level, int top, Node<K, V>[] preds,
                                     Node<K, V>[] succs, Node<K, V> node) {
        if (level > top) {
            for (int l = 0; l <= top; l++) {
                Node<K, V> pred = preds[l];
                Node<K, V> succ = succs[l];
                if (pred.marked || (succ != null && succ.marked) || pred.next[l].node != succ) {
                    return false;
                }
            }
            for (int l = 0; l <= top; l++) {
                node.next[l].node = succs[l];
            }
            for (int l = 0; l <= top; l++) {
                preds[l].next[l].node = node;
            }
            node.fullyLinked = true;
            return true;
        }
        synchronized (preds[level]) {
            return lockPredsAndLink(level + 1, top, preds, succs, node);
        }
    }

    /**
     * Locks predecessors bottom-up (recursively), validates them against the
     * marked victim, and unlinks the victim from levels 0..top if valid.
     */
    private boolean unlinkRec(int level, int top, Node<K, V>[] preds, Node<K, V> victim) {
        if (level > top) {
            for (int l = 0; l <= top; l++) {
                Node<K, V> pred = preds[l];
                if (pred.marked || pred.next[l].node != victim) {
                    return false;
                }
            }
            for (int l = 0; l <= top; l++) {
                preds[l].next[l].node = victim.next[l].node;
            }
            return true;
        }
        synchronized (preds[level]) {
            return unlinkRec(level + 1, top, preds, victim);
        }
    }
}
