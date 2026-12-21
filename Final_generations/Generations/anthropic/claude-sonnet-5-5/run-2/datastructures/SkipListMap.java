import java.lang.*;

@SkipListMap.ThreadSafe
public class SkipListMap<K extends Comparable<K>, V> {
    @interface ThreadSafe {}


    private static final int MAX_LEVEL = 24;
    private static final int STRIPES = 16;

    private static final class Ref<K, V> {
        volatile Node<K, V> next;
        Ref(Node<K, V> n) { next = n; }
    }

    private static final class Node<K, V> {
        final K key;
        volatile V value;
        final int topLevel;
        final Ref<K, V>[] next;
        volatile boolean marked;
        volatile boolean fullyLinked;

        @SuppressWarnings("unchecked")
        Node(K key, V value, int topLevel) {
            this.key = key;
            this.value = value;
            this.topLevel = topLevel;
            this.next = (Ref<K, V>[]) new Ref[topLevel + 1];
        }
    }

    private final Node<K, V> head;
    private final Node<K, V> tail;

    private final Object[] sizeLocks = new Object[STRIPES];
    private final long[] sizeCounts = new long[STRIPES];

    private volatile long seedMix = 0x9E3779B97F4A7C15L;

    public SkipListMap() {
        head = new Node<K, V>(null, null, MAX_LEVEL - 1);
        tail = new Node<K, V>(null, null, MAX_LEVEL - 1);
        for (int i = 0; i < MAX_LEVEL; i++) {
            head.next[i] = new Ref<K, V>(tail);
            tail.next[i] = new Ref<K, V>(null);
        }
        head.fullyLinked = true;
        tail.fullyLinked = true;
        for (int i = 0; i < STRIPES; i++) sizeLocks[i] = new Object();
    }

    // ---------- helpers ----------

    private int cmp(Node<K, V> n, K key) {
        if (n == tail) return 1;
        if (n == head) return -1;
        return n.key.compareTo(key);
    }

    private void addSize(long d) {
        int i = (int) ((Thread.currentThread().getId() * 31) & (STRIPES - 1));
        synchronized (sizeLocks[i]) {
            sizeCounts[i] += d;
        }
    }

    private int randomLevel() {
        long x = System.nanoTime() ^ (Thread.currentThread().getId() * 0x9E3779B97F4A7C15L) ^ seedMix;
        x ^= x << 13;
        x ^= x >>> 7;
        x ^= x << 17;
        seedMix = x;
        int level = 0;
        while (level < MAX_LEVEL - 1 && (x & 1L) == 1L) {
            level++;
            x >>>= 1;
        }
        return level;
    }

    private int find(K key, Node<K, V>[] preds, Node<K, V>[] succs) {
        int lFound = -1;
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].next;
            while (cmp(curr, key) < 0) {
                pred = curr;
                curr = pred.next[level].next;
            }
            if (lFound == -1 && cmp(curr, key) == 0) lFound = level;
            preds[level] = pred;
            succs[level] = curr;
        }
        return lFound;
    }

    private Node<K, V> findNode(K key) {
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].next;
            while (cmp(curr, key) < 0) {
                pred = curr;
                curr = pred.next[level].next;
            }
            if (cmp(curr, key) == 0) return curr;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Node<K, V>[] newNodeArray() {
        return (Node<K, V>[]) new Node[MAX_LEVEL];
    }

    private boolean live(Node<K, V> n) {
        return n.fullyLinked && !n.marked;
    }

    // ---------- insertion ----------

    private boolean insertLocked(int level, int top, Node<K, V>[] preds, Node<K, V>[] succs,
                                 Node<K, V> newNode) {
        if (level <= top) {
            synchronized (preds[level]) {
                return insertLocked(level + 1, top, preds, succs, newNode);
            }
        }
        for (int i = 0; i <= top; i++) {
            Node<K, V> p = preds[i];
            Node<K, V> s = succs[i];
            if (p.marked || s.marked || p.next[i].next != s) return false;
        }
        for (int i = 0; i <= top; i++) {
            newNode.next[i] = new Ref<K, V>(succs[i]);
        }
        for (int i = 0; i <= top; i++) {
            preds[i].next[i].next = newNode;
        }
        synchronized (newNode) {
            newNode.fullyLinked = true;
            newNode.notifyAll();
        }
        return true;
    }

    private V putInternal(K key, V value, boolean onlyIfAbsent) {
        if (key == null || value == null) throw new NullPointerException();
        Node<K, V>[] preds = newNodeArray();
        Node<K, V>[] succs = newNodeArray();
        int topLevel = randomLevel();
        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound != -1) {
                Node<K, V> found = succs[lFound];
                if (!found.marked) {
                    boolean interrupted = false;
                    synchronized (found) {
                        while (!found.fullyLinked && !found.marked) {
                            try {
                                found.wait();
                            } catch (InterruptedException e) {
                                interrupted = true;
                            }
                        }
                    }
                    if (interrupted) Thread.currentThread().interrupt();
                    synchronized (found) {
                        if (!found.marked) {
                            V old = found.value;
                            if (!onlyIfAbsent) found.value = value;
                            return old;
                        }
                    }
                }
                continue;
            }
            Node<K, V> newNode = new Node<K, V>(key, value, topLevel);
            if (insertLocked(0, topLevel, preds, succs, newNode)) {
                addSize(1);
                return null;
            }
        }
    }

    public V put(K key, V value) {
        return putInternal(key, value, false);
    }

    public V putIfAbsent(K key, V value) {
        return putInternal(key, value, true);
    }

    // ---------- removal ----------

    private boolean removeLocked(int level, int top, Node<K, V>[] preds, Node<K, V> victim) {
        if (level <= top) {
            synchronized (preds[level]) {
                return removeLocked(level + 1, top, preds, victim);
            }
        }
        for (int i = 0; i <= top; i++) {
            if (preds[i].marked || preds[i].next[i].next != victim) return false;
        }
        for (int i = top; i >= 0; i--) {
            preds[i].next[i].next = victim.next[i].next;
        }
        return true;
    }

    public V remove(K key) {
        if (key == null) throw new NullPointerException();
        Node<K, V>[] preds = newNodeArray();
        Node<K, V>[] succs = newNodeArray();
        while (true) {
            int lFound = find(key, preds, succs);
            if (lFound == -1) return null;
            Node<K, V> victim = succs[lFound];
            if (!(victim.fullyLinked && victim.topLevel == lFound && !victim.marked)) {
                if (!victim.marked && !victim.fullyLinked) return null;
                if (victim.marked) return null;
                continue;
            }
            synchronized (victim) {
                if (victim.marked) return null;
                victim.marked = true;
                V old = victim.value;
                int top = victim.topLevel;
                while (true) {
                    if (removeLocked(0, top, preds, victim)) {
                        addSize(-1);
                        return old;
                    }
                    find(key, preds, succs);
                }
            }
        }
    }

    // ---------- queries ----------

    public V get(K key) {
        if (key == null) throw new NullPointerException();
        Node<K, V> n = findNode(key);
        if (n != null && live(n)) return n.value;
        return null;
    }

    public boolean containsKey(K key) {
        return get(key) != null;
    }

    public long size() {
        long total = 0;
        for (int i = 0; i < STRIPES; i++) {
            synchronized (sizeLocks[i]) {
                total += sizeCounts[i];
            }
        }
        return total < 0 ? 0 : total;
    }

    public boolean isEmpty() {
        Node<K, V> n = head.next[0].next;
        while (n != tail) {
            if (live(n)) return false;
            n = n.next[0].next;
        }
        return true;
    }

    public K firstKey() {
        Node<K, V> n = head.next[0].next;
        while (n != tail) {
            if (live(n)) return n.key;
            n = n.next[0].next;
        }
        return null;
    }

    public K lastKey() {
        while (true) {
            Node<K, V> pred = head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                Node<K, V> curr = pred.next[level].next;
                while (curr != tail) {
                    pred = curr;
                    curr = pred.next[level].next;
                }
            }
            if (pred == head) return null;
            if (live(pred)) return pred.key;
            // pred was being removed/inserted; fall back to scan
            K last = null;
            Node<K, V> n = head.next[0].next;
            while (n != tail) {
                if (live(n)) last = n.key;
                n = n.next[0].next;
            }
            return last;
        }
    }

    // smallest live key >= key
    public K ceilingKey(K key) {
        if (key == null) throw new NullPointerException();
        Node<K, V> pred = head;
        for (int level = MAX_LEVEL - 1; level >= 0; level--) {
            Node<K, V> curr = pred.next[level].next;
            while (cmp(curr, key) < 0) {
                pred = curr;
                curr = pred.next[level].next;
            }
        }
        Node<K, V> c = pred.next[0].next;
        while (c != tail) {
            if (live(c)) return c.key;
            c = c.next[0].next;
        }
        return null;
    }

    // largest live key <= key
    public K floorKey(K key) {
        if (key == null) throw new NullPointerException();
        while (true) {
            Node<K, V> pred = head;
            for (int level = MAX_LEVEL - 1; level >= 0; level--) {
                Node<K, V> curr = pred.next[level].next;
                while (cmp(curr, key) < 0) {
                    pred = curr;
                    curr = pred.next[level].next;
                }
            }
            Node<K, V> c = pred.next[0].next;
            if (c != tail && cmp(c, key) == 0 && live(c)) return c.key;
            if (pred == head) return null;
            if (live(pred)) return pred.key;
            // pred is concurrently changing; scan from the head as a fallback
            K best = null;
            Node<K, V> n = head.next[0].next;
            while (n != tail && cmp(n, key) <= 0) {
                if (live(n)) best = n.key;
                n = n.next[0].next;
            }
            return best;
        }
    }
}
