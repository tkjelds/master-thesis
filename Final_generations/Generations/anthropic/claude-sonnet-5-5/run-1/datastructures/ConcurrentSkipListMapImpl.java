@ConcurrentSkipListMapImpl.ThreadSafe
public class ConcurrentSkipListMapImpl<K extends Comparable<K>, V> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 16;

    private static final class Link<K, V> {
        volatile Node<K, V> node;
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final int topLevel;
        final Link<K, V>[] next;
        volatile boolean marked;
        volatile boolean fullyLinked;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int topLevel) {
            this.key = key;
            this.value = value;
            this.topLevel = topLevel;
            this.next = (Link<K, V>[]) new Link[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                next[i] = new Link<K, V>();
            }
        }
    }

    private final Node<K, V> head;
    private final Node<K, V> tail;
    private volatile long seed = 0x2545F4914F6CDD1DL;

    public ConcurrentSkipListMapImpl() {
        head = new Node<K, V>(null, null, MAX_LEVEL - 1);
        tail = new Node<K, V>(null, null, MAX_LEVEL - 1);
        for (int i = 0; i < MAX_LEVEL; i++) {
            head.next[i].node = tail;
        }
        head.fullyLinked = true;
        tail.fullyLinked = true;
    }

    // ---------- helpers ----------

    private int randomLevel() {
        long x = seed ^ System.nanoTime();
        if (x == 0) {
            x = 0x9E3779B97F4A7C15L;
        }
        x ^= (x << 13);
        x ^= (x >>> 7);
        x ^= (x << 17);
        seed = x;
        int level = 0;
        while (level < MAX_LEVEL - 1 && (x & 1L) != 0) {
            level++;
            x >>>= 1;
        }
        return level;
    }

    // compares node's key to the given key: <0 if node before key
    private int cmp(Node<K, V> n, K key) {
        if (n == head) return -1;
        if (n == tail) return 1;
        return n.key.compareTo(key);
    }

    private int find(K key, Node<K, V>[] preds, Node<K, V>[] succs) {
        int lFound = -1;
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].node;
            while (cmp(curr, key) < 0) {
                pred = curr;
                curr = pred.next[level].node;
            }
            if (lFound == -1 && cmp(curr, key) == 0) {
                lFound = level;
            }
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    private void awaitFullyLinked(Node<K, V> n) {
        boolean interrupted = false;
        synchronized (n) {
            while (!n.fullyLinked) {
                try {
                    n.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean live(Node<K, V> n) {
        return n != head && n != tail && n.fullyLinked && !n.marked;
    }

    private boolean linkLevels(Node<K, V>[] preds, Node<K, V>[] succs,
                               Node<K, V> nn, int top, int level) {
        if (level > top) {
            for (int l = 0; l <= top; l++) {
                Node<K, V> p = preds[l];
                Node<K, V> s = succs[l];
                if (p.marked || s.marked || p.next[l].node != s) {
                    return false;
                }
            }
            for (int l = 0; l <= top; l++) {
                nn.next[l].node = succs[l];
            }
            for (int l = 0; l <= top; l++) {
                preds[l].next[l].node = nn;
            }
            return true;
        }
        synchronized (preds[level]) {
            return linkLevels(preds, succs, nn, top, level + 1);
        }
    }

    private boolean unlinkLevels(Node<K, V>[] preds, Node<K, V> victim, int top, int level) {
        if (level > top) {
            for (int l = 0; l <= top; l++) {
                Node<K, V> p = preds[l];
                if (p.marked || p.next[l].node != victim) {
                    return false;
                }
            }
            for (int l = top; l >= 0; l--) {
                preds[l].next[l].node = victim.next[l].node;
            }
            return true;
        }
        synchronized (preds[level]) {
            return unlinkLevels(preds, victim, top, level + 1);
        }
    }

    // ---------- public API ----------

    public V put(K key, V value) {
        return doPut(key, value, false);
    }

    public V putIfAbsent(K key, V value) {
        return doPut(key, value, true);
    }

    @SuppressWarnings("unchecked")
    private V doPut(K key, V value, boolean onlyIfAbsent) {
        if (key == null || value == null) {
            throw new NullPointerException();
        }
        int top = randomLevel();
        Node<K, V>[] preds = (Node<K, V>[]) new Node[MAX_LEVEL];
        Node<K, V>[] succs = (Node<K, V>[]) new Node[MAX_LEVEL];
        Node<K, V> nn = null;
        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound != -1) {
                Node<K, V> f = succs[lFound];
                if (!f.marked) {
                    awaitFullyLinked(f);
                    synchronized (f) {
                        if (!f.marked) {
                            V old = f.value;
                            if (!onlyIfAbsent) {
                                f.value = value;
                            }
                            return old;
                        }
                    }
                }
                // Node is being removed; the remover holds its monitor until
                // it has been unlinked, so wait for that, then retry.
                synchronized (f) {
                    // intentionally empty: blocks until removal finished
                }
                continue;
            }
            if (nn == null) {
                nn = new Node<K, V>(key, value, top);
            }
            if (linkLevels(preds, succs, nn, top, 0)) {
                synchronized (nn) {
                    nn.fullyLinked = true;
                    nn.notifyAll();
                }
                return null;
            }
        }
    }

    public V get(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].node;
            while (cmp(curr, key) < 0) {
                pred = curr;
                curr = pred.next[level].node;
            }
            if (cmp(curr, key) == 0) {
                if (curr.fullyLinked && !curr.marked) {
                    return curr.value;
                }
                return null;
            }
        }
        return null;
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    @SuppressWarnings("unchecked")
    public V remove(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        Node<K, V>[] preds = (Node<K, V>[]) new Node[MAX_LEVEL];
        Node<K, V>[] succs = (Node<K, V>[]) new Node[MAX_LEVEL];
        int lFound = find(key, preds, succs);
        if (lFound == -1) {
            return null;
        }
        Node<K, V> victim = succs[lFound];
        if (!(victim.fullyLinked && victim.topLevel == lFound && !victim.marked)) {
            return null;
        }
        int top = victim.topLevel;
        synchronized (victim) {
            if (victim.marked) {
                return null;
            }
            victim.marked = true;
            V old = victim.value;
            while (true) {
                if (unlinkLevels(preds, victim, top, 0)) {
                    return old;
                }
                find(key, preds, succs);
            }
        }
    }

    public int size() {
        int count = 0;
        Node<K, V> curr = head.next[0].node;
        while (curr != tail) {
            if (live(curr)) {
                count++;
            }
            curr = curr.next[0].node;
        }
        return count;
    }

    public boolean isEmpty() {
        return firstKey() == null;
    }

    // Returns last node strictly before key (or <= key if inclusive); key == null means last node.
    private Node<K, V> descend(K key, boolean inclusive) {
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].node;
            while (curr != tail && before(curr, key, inclusive)) {
                pred = curr;
                curr = pred.next[level].node;
            }
        }
        if (pred == head || live(pred)) {
            return pred == head ? null : pred;
        }
        Node<K, V> best = null;
        Node<K, V> curr = head.next[0].node;
        while (curr != tail && before(curr, key, inclusive)) {
            if (live(curr)) {
                best = curr;
            }
            curr = curr.next[0].node;
        }
        return best;
    }

    private boolean before(Node<K, V> n, K key, boolean inclusive) {
        if (key == null) return true;
        int c = n.key.compareTo(key);
        return inclusive ? c <= 0 : c < 0;
    }

    private K successorKey(Node<K, V> pred, K key, boolean inclusive) {
        // pred may be null (meaning head); we recompute a safe start point
        Node<K, V> curr;
        if (pred == null) {
            curr = head.next[0].node;
        } else {
            curr = pred.next[0].node;
        }
        while (curr != tail) {
            if (live(curr) && (key == null || !before(curr, key, inclusive))) {
                return curr.key;
            }
            curr = curr.next[0].node;
        }
        return null;
    }

    public K firstKey() {
        return successorKey(null, null, false);
    }

    public K lastKey() {
        Node<K, V> n = descend(null, true);
        return n == null ? null : n.key;
    }

    public K floorKey(K key) {
        if (key == null) throw new NullPointerException();
        Node<K, V> n = descend(key, true);
        return n == null ? null : n.key;
    }

    public K lowerKey(K key) {
        if (key == null) throw new NullPointerException();
        Node<K, V> n = descend(key, false);
        return n == null ? null : n.key;
    }

    public K ceilingKey(K key) {
        if (key == null) throw new NullPointerException();
        Node<K, V> pred = descendRaw(key, false);
        return successorKey(pred, key, false);
    }

    public K higherKey(K key) {
        if (key == null) throw new NullPointerException();
        Node<K, V> pred = descendRaw(key, true);
        return successorKey(pred, key, true);
    }

    // Like descend but returns the raw predecessor (may be non-live); null means head.
    private Node<K, V> descendRaw(K key, boolean inclusive) {
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].node;
            while (curr != tail && before(curr, key, inclusive)) {
                pred = curr;
                curr = pred.next[level].node;
            }
        }
        return pred == head ? null : pred;
    }
}
