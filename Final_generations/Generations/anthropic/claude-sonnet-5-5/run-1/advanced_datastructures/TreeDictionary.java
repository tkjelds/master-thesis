import java.lang.*;

interface Order<K> {
    int compare(K left, K right);
}

interface Entry<K, V> {
    K key();
    V value();
}

interface Snapshot<K, V> {
    int size();
    V get(K key);
    Entry<K, V> entryAt(int index);
}

/*
 * Concurrent sorted map backed by a persistent (immutable, path-copying)
 * red-black tree with subtree counts.
 *
 * Concurrency design:
 *  - The tree nodes are immutable. The current version is published through a
 *    single volatile root reference; the write to it is the linearization point
 *    of an update.
 *  - Readers (get, containsKey, size, entryAt, rank, snapshot) never lock: they
 *    read the volatile root once and work on that immutable version, so they are
 *    wait-free and linearizable. snapshot() is O(1): it just captures the root.
 *  - Updates (put/remove) are serialized only against each other by a private
 *    writer monitor; they never block readers. Failed updates (exceptions from
 *    null arguments or the comparator) never publish anything.
 *  - No operation ever waits for a condition; nothing blocks other than the
 *    brief mutual exclusion among writers.
 */
@TreeDictionary.ThreadSafe
public class TreeDictionary<K, V> {
    @interface ThreadSafe {}


    private static final class Node<K, V> {
        final boolean red;
        final Node<K, V> left;
        final K key;
        final V value;
        final Node<K, V> right;
        final int size;

        Node(boolean red, Node<K, V> left, K key, V value, Node<K, V> right) {
            this.red = red;
            this.left = left;
            this.key = key;
            this.value = value;
            this.right = right;
            this.size = 1 + sz(left) + sz(right);
        }
    }

    private static final class EntryImpl<K, V> implements Entry<K, V> {
        private final K k;
        private final V v;

        EntryImpl(K k, V v) {
            this.k = k;
            this.v = v;
        }

        public K key() {
            return k;
        }

        public V value() {
            return v;
        }

        public String toString() {
            return k + "=" + v;
        }
    }

    private static final class SnapshotImpl<K, V> implements Snapshot<K, V> {
        private final Node<K, V> root;
        private final Order<K> order;

        SnapshotImpl(Node<K, V> root, Order<K> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return sz(root);
        }

        public V get(K key) {
            if (key == null) throw new NullPointerException("key");
            Node<K, V> n = find(root, order, key);
            return n == null ? null : n.value;
        }

        public Entry<K, V> entryAt(int index) {
            return at(root, index);
        }
    }

    private final Order<K> order;
    private final Object writeLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
        this.root = null;
    }

    // ---------------------------------------------------------------- helpers

    private static <K, V> int sz(Node<K, V> n) {
        return n == null ? 0 : n.size;
    }

    private static <K, V> Node<K, V> mk(boolean red, Node<K, V> l, K k, V v, Node<K, V> r) {
        return new Node<K, V>(red, l, k, v, r);
    }

    private static <K, V> boolean isRed(Node<K, V> n) {
        return n != null && n.red;
    }

    private static <K, V> boolean isBlackNode(Node<K, V> n) {
        return n != null && !n.red;
    }

    private static <K, V> Node<K, V> blacken(Node<K, V> n) {
        if (n == null || !n.red) return n;
        return mk(false, n.left, n.key, n.value, n.right);
    }

    private static <K, V> Node<K, V> redden(Node<K, V> n) {
        return mk(true, n.left, n.key, n.value, n.right);
    }

    private static <K, V> Node<K, V> find(Node<K, V> n, Order<K> order, K key) {
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c == 0) return n;
            n = c < 0 ? n.left : n.right;
        }
        return null;
    }

    private static <K, V> Entry<K, V> at(Node<K, V> n, int index) {
        if (index < 0 || index >= sz(n)) {
            throw new IndexOutOfBoundsException("index " + index + ", size " + sz(n));
        }
        while (true) {
            int ls = sz(n.left);
            if (index < ls) {
                n = n.left;
            } else if (index == ls) {
                return new EntryImpl<K, V>(n.key, n.value);
            } else {
                index -= ls + 1;
                n = n.right;
            }
        }
    }

    // Okasaki balance for a black node
    private static <K, V> Node<K, V> balance(Node<K, V> l, K k, V v, Node<K, V> r) {
        if (isRed(l)) {
            if (isRed(l.left)) {
                Node<K, V> x = l.left;
                return mk(true,
                        mk(false, x.left, x.key, x.value, x.right),
                        l.key, l.value,
                        mk(false, l.right, k, v, r));
            }
            if (isRed(l.right)) {
                Node<K, V> z = l.right;
                return mk(true,
                        mk(false, l.left, l.key, l.value, z.left),
                        z.key, z.value,
                        mk(false, z.right, k, v, r));
            }
        }
        if (isRed(r)) {
            if (isRed(r.left)) {
                Node<K, V> z = r.left;
                return mk(true,
                        mk(false, l, k, v, z.left),
                        z.key, z.value,
                        mk(false, z.right, r.key, r.value, r.right));
            }
            if (isRed(r.right)) {
                Node<K, V> y = r.right;
                return mk(true,
                        mk(false, l, k, v, r.left),
                        r.key, r.value,
                        mk(false, y.left, y.key, y.value, y.right));
            }
        }
        return mk(false, l, k, v, r);
    }

    // ----------------------------------------------------------------- insert

    private Node<K, V> ins(Node<K, V> t, K k, V v, Object[] prev) {
        if (t == null) return mk(true, null, k, v, null);
        int c = order.compare(k, t.key);
        if (c < 0) {
            Node<K, V> nl = ins(t.left, k, v, prev);
            return t.red ? mk(true, nl, t.key, t.value, t.right)
                    : balance(nl, t.key, t.value, t.right);
        }
        if (c > 0) {
            Node<K, V> nr = ins(t.right, k, v, prev);
            return t.red ? mk(true, t.left, t.key, t.value, nr)
                    : balance(t.left, t.key, t.value, nr);
        }
        prev[0] = t.value;
        return mk(t.red, t.left, t.key, t.value, v); // retain original key
    }

    // ----------------------------------------------------------------- delete (Kahrs)

    private Node<K, V> del(Node<K, V> t, K k) {
        if (t == null) return null;
        int c = order.compare(k, t.key);
        if (c < 0) {
            Node<K, V> nl = del(t.left, k);
            if (isBlackNode(t.left)) return balleft(nl, t.key, t.value, t.right);
            return mk(true, nl, t.key, t.value, t.right);
        }
        if (c > 0) {
            Node<K, V> nr = del(t.right, k);
            if (isBlackNode(t.right)) return balright(t.left, t.key, t.value, nr);
            return mk(true, t.left, t.key, t.value, nr);
        }
        return app(t.left, t.right);
    }

    private static <K, V> Node<K, V> balleft(Node<K, V> bl, K k, V v, Node<K, V> c) {
        if (isRed(bl)) {
            return mk(true, blacken(bl), k, v, c);
        }
        if (!c.red) {
            return balance(bl, k, v, redden(c));
        }
        Node<K, V> a = c.left; // black
        return mk(true,
                mk(false, bl, k, v, a.left),
                a.key, a.value,
                balance(a.right, c.key, c.value, redden(c.right)));
    }

    private static <K, V> Node<K, V> balright(Node<K, V> a, K k, V v, Node<K, V> bl) {
        if (isRed(bl)) {
            return mk(true, a, k, v, blacken(bl));
        }
        if (!a.red) {
            return balance(redden(a), k, v, bl);
        }
        Node<K, V> r = a.right; // black
        return mk(true,
                balance(redden(a.left), a.key, a.value, r.left),
                r.key, r.value,
                mk(false, r.right, k, v, bl));
    }

    private static <K, V> Node<K, V> app(Node<K, V> a, Node<K, V> b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.red && b.red) {
            Node<K, V> bc = app(a.right, b.left);
            if (isRed(bc)) {
                return mk(true,
                        mk(true, a.left, a.key, a.value, bc.left),
                        bc.key, bc.value,
                        mk(true, bc.right, b.key, b.value, b.right));
            }
            return mk(true, a.left, a.key, a.value,
                    mk(true, bc, b.key, b.value, b.right));
        }
        if (!a.red && !b.red) {
            Node<K, V> bc = app(a.right, b.left);
            if (isRed(bc)) {
                return mk(true,
                        mk(false, a.left, a.key, a.value, bc.left),
                        bc.key, bc.value,
                        mk(false, bc.right, b.key, b.value, b.right));
            }
            return balleft(a.left, a.key, a.value,
                    mk(false, bc, b.key, b.value, b.right));
        }
        if (b.red) {
            return mk(true, app(a, b.left), b.key, b.value, b.right);
        }
        return mk(true, a.left, a.key, a.value, app(a.right, b));
    }

    // ------------------------------------------------------------- public API

    public V put(K key, V value) {
        if (key == null) throw new NullPointerException("key");
        if (value == null) throw new NullPointerException("value");
        synchronized (writeLock) {
            Object[] prev = new Object[1];
            Node<K, V> nr = blacken(ins(root, key, value, prev));
            root = nr; // linearization point
            @SuppressWarnings("unchecked")
            V old = (V) prev[0];
            return old;
        }
    }

    public V get(K key) {
        if (key == null) throw new NullPointerException("key");
        Node<K, V> n = find(root, order, key);
        return n == null ? null : n.value;
    }

    public V remove(K key) {
        if (key == null) throw new NullPointerException("key");
        synchronized (writeLock) {
            Node<K, V> cur = root;
            Node<K, V> found = find(cur, order, key);
            if (found == null) return null;
            Node<K, V> nr = blacken(del(cur, key));
            root = nr; // linearization point
            return found.value;
        }
    }

    public boolean containsKey(K key) {
        if (key == null) throw new NullPointerException("key");
        return find(root, order, key) != null;
    }

    public int size() {
        return sz(root);
    }

    public Entry<K, V> entryAt(int index) {
        return at(root, index);
    }

    public int rank(K key) {
        if (key == null) throw new NullPointerException("key");
        Node<K, V> n = root;
        int count = 0;
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c <= 0) {
                n = n.left;
            } else {
                count += sz(n.left) + 1;
                n = n.right;
            }
        }
        return count;
    }

    public Snapshot<K, V> snapshot() {
        return new SnapshotImpl<K, V>(root, order);
    }
}
