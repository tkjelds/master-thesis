import java.lang.Comparable;

@ConcurrentSkipListMap.ThreadSafe
public class ConcurrentSkipListMap<K extends Comparable<? super K>, V> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 24;
    private static final int STRIPES = 16;

    private static final class Ref {
        volatile Node node;
    }

    private static final class Node {
        final Object key;
        volatile Object value;
        final Ref[] next;
        final int topLevel;
        final boolean isHead;
        final boolean isTail;
        volatile boolean marked;
        volatile boolean fullyLinked;

        Node(Object key, Object value, int topLevel, boolean isHead, boolean isTail) {
            this.key = key;
            this.value = value;
            this.topLevel = topLevel;
            this.isHead = isHead;
            this.isTail = isTail;
            this.next = new Ref[topLevel + 1];
            for (int i = 0; i <= topLevel; i++) {
                next[i] = new Ref();
            }
        }
    }

    private static final class Stripe {
        long count;
    }

    private final Node head;
    private final Node tail;
    private final Stripe[] stripes;

    public ConcurrentSkipListMap() {
        head = new Node(null, null, MAX_LEVEL - 1, true, false);
        tail = new Node(null, null, MAX_LEVEL - 1, false, true);
        for (int i = 0; i < MAX_LEVEL; i++) {
            head.next[i].node = tail;
        }
        head.fullyLinked = true;
        tail.fullyLinked = true;
        stripes = new Stripe[STRIPES];
        for (int i = 0; i < STRIPES; i++) {
            stripes[i] = new Stripe();
        }
    }

    // ---------- helpers ----------

    @SuppressWarnings("unchecked")
    private int cmp(Node n, K key) {
        if (n.isHead) return -1;
        if (n.isTail) return 1;
        return ((K) n.key).compareTo(key);
    }

    private int randomLevel() {
        int level = 0;
        while (level < MAX_LEVEL - 1 && Math.random() < 0.5) {
            level++;
        }
        return level;
    }

    private void addCount(long delta) {
        Stripe s = stripes[Thread.currentThread().hashCode() & (STRIPES - 1)];
        synchronized (s) {
            s.count += delta;
        }
    }

    private int find(K key, Node[] preds, Node[] succs) {
        int lFound = -1;
        Node pred = head;
        for (int lvl = MAX_LEVEL - 1; lvl >= 0; lvl--) {
            Node curr = pred.next[lvl].node;
            while (cmp(curr, key) < 0) {
                pred = curr;
                curr = pred.next[lvl].node;
            }
            if (lFound == -1 && cmp(curr, key) == 0) {
                lFound = lvl;
            }
            if (preds != null) {
                preds[lvl] = pred;
                succs[lvl] = curr;
            }
        }
        return lFound;
    }

    private void awaitLinked(Node node) {
        boolean interrupted = false;
        synchronized (node) {
            while (!node.fullyLinked) {
                try {
                    node.wait();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // Locks distinct preds from level 0 upward (descending key order), validates, then
    // links (insert) or unlinks (remove) the node.
    private boolean lockedApply(Node[] preds, Node[] succs, int lvl, int top, Node node, boolean insert) {
        if (lvl > top) {
            for (int i = 0; i <= top; i++) {
                Node p = preds[i];
                if (p.marked) return false;
                if (insert) {
                    if (succs[i].marked || p.next[i].node != succs[i]) return false;
                } else {
                    if (p.next[i].node != node) return false;
                }
            }
            if (insert) {
                for (int i = 0; i <= top; i++) {
                    node.next[i].node = succs[i];
                }
                for (int i = 0; i <= top; i++) {
                    preds[i].next[i].node = node;
                }
                synchronized (node) {
                    node.fullyLinked = true;
                    node.notifyAll();
                }
            } else {
                for (int i = top; i >= 0; i--) {
                    preds[i].next[i].node = node.next[i].node;
                }
            }
            return true;
        }
        if (lvl > 0 && preds[lvl] == preds[lvl - 1]) {
            return lockedApply(preds, succs, lvl + 1, top, node, insert);
        }
        synchronized (preds[lvl]) {
            return lockedApply(preds, succs, lvl + 1, top, node, insert);
        }
    }

    @SuppressWarnings("unchecked")
    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        if (key == null || value == null) throw new NullPointerException();
        Node[] preds = new Node[MAX_LEVEL];
        Node[] succs = new Node[MAX_LEVEL];
        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound != -1) {
                Node n = succs[lFound];
                if (!n.fullyLinked) {
                    awaitLinked(n);
                }
                synchronized (n) {
                    if (!n.marked) {
                        Object old = n.value;
                        if (!onlyIfAbsent) {
                            n.value = value;
                        }
                        return (V) old;
                    }
                }
                // node was being removed; removal finished once we acquired its lock; retry
                continue;
            }
            int top = randomLevel();
            Node node = new Node(key, value, top, false, false);
            if (lockedApply(preds, succs, 0, top, node, true)) {
                addCount(1);
                return null;
            }
        }
    }

    // ---------- public API ----------

    /** Associates value with key; returns previous value or null. */
    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    /** Inserts only if absent; returns existing value or null if inserted. */
    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    @SuppressWarnings("unchecked")
    public V get(K key) {
        if (key == null) throw new NullPointerException();
        Node[] preds = new Node[MAX_LEVEL];
        Node[] succs = new Node[MAX_LEVEL];
        int lFound = find(key, preds, succs);
        if (lFound == -1) return null;
        Node n = succs[lFound];
        if (n.fullyLinked && !n.marked) {
            return (V) n.value;
        }
        return null;
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    /** Removes the mapping; returns the removed value or null if absent. */
    @SuppressWarnings("unchecked")
    public V remove(K key) {
        if (key == null) throw new NullPointerException();
        Node[] preds = new Node[MAX_LEVEL];
        Node[] succs = new Node[MAX_LEVEL];
        int lFound = find(key, preds, succs);
        if (lFound == -1) return null;
        Node victim = succs[lFound];
        if (!victim.fullyLinked || victim.topLevel != lFound || victim.marked) {
            return null;
        }
        int top = victim.topLevel;
        Object old;
        synchronized (victim) {
            if (victim.marked) return null;
            victim.marked = true;
            old = victim.value;
            while (true) {
                find(key, preds, succs);
                if (lockedApply(preds, succs, 0, top, victim, false)) {
                    break;
                }
            }
        }
        addCount(-1);
        return (V) old;
    }

    public int size() {
        long total = 0;
        for (int i = 0; i < STRIPES; i++) {
            synchronized (stripes[i]) {
                total += stripes[i].count;
            }
        }
        if (total < 0) total = 0;
        if (total > Integer.MAX_VALUE) total = Integer.MAX_VALUE;
        return (int) total;
    }

    public boolean isEmpty() {
        Node n = head.next[0].node;
        while (!n.isTail) {
            if (n.fullyLinked && !n.marked) return false;
            n = n.next[0].node;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    public K firstKey() {
        Node n = head.next[0].node;
        while (!n.isTail) {
            if (n.fullyLinked && !n.marked) return (K) n.key;
            n = n.next[0].node;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public K lastKey() {
        Node pred = head;
        for (int lvl = MAX_LEVEL - 1; lvl >= 0; lvl--) {
            Node curr = pred.next[lvl].node;
            while (!curr.isTail) {
                pred = curr;
                curr = pred.next[lvl].node;
            }
        }
        if (!pred.isHead && pred.fullyLinked && !pred.marked) {
            return (K) pred.key;
        }
        Node last = null;
        Node n = head.next[0].node;
        while (!n.isTail) {
            if (n.fullyLinked && !n.marked) last = n;
            n = n.next[0].node;
        }
        return last == null ? null : (K) last.key;
    }

    /** Least key greater than or equal to the given key, or null. */
    @SuppressWarnings("unchecked")
    public K ceilingKey(K key) {
        if (key == null) throw new NullPointerException();
        Node[] preds = new Node[MAX_LEVEL];
        Node[] succs = new Node[MAX_LEVEL];
        find(key, preds, succs);
        Node n = succs[0];
        while (!n.isTail) {
            if (n.fullyLinked && !n.marked) return (K) n.key;
            n = n.next[0].node;
        }
        return null;
    }
}
