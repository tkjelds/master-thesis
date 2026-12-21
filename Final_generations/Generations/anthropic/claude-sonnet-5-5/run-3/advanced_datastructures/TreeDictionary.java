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

@RbNode.ThreadSafe
final class RbNode<K, V> {
    @interface ThreadSafe {}

    final K key;
    final V value;
    final boolean red;
    final RbNode<K, V> left;
    final RbNode<K, V> right;
    final int size;

    RbNode(boolean red, RbNode<K, V> left, K key, V value, RbNode<K, V> right) {
        this.red = red;
        this.left = left;
        this.key = key;
        this.value = value;
        this.right = right;
        this.size = 1 + (left == null ? 0 : left.size) + (right == null ? 0 : right.size);
    }
}

@ImmutableEntry.ThreadSafe
final class ImmutableEntry<K, V> implements Entry<K, V> {
    @interface ThreadSafe {}

    private final K k;
    private final V v;

    ImmutableEntry(K k, V v) {
        this.k = k;
        this.v = v;
    }

    public K key() {
        return k;
    }

    public V value() {
        return v;
    }
}

@TreeSnapshot.ThreadSafe
final class TreeSnapshot<K, V> implements Snapshot<K, V> {
    @interface ThreadSafe {}

    private final Order<K> order;
    private final RbNode<K, V> root;

    TreeSnapshot(Order<K> order, RbNode<K, V> root) {
        this.order = order;
        this.root = root;
    }

    public int size() {
        return root == null ? 0 : root.size;
    }

    public V get(K key) {
        if (key == null) throw new NullPointerException("key");
        RbNode<K, V> n = TreeDictionary.find(order, root, key);
        return n == null ? null : n.value;
    }

    public Entry<K, V> entryAt(int index) {
        return TreeDictionary.entryAtRoot(root, index);
    }
}

@TreeDictionary.ThreadSafe
public class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private final Order<K> order;
    private volatile RbNode<K, V> root;
    // Only guards the brief compare-and-publish of a new root; all tree work
    // is done outside of it on immutable, path-copied nodes.
    private final Object commitLock = new Object();

    public TreeDictionary(Order<K> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
    }

    // ---------- public API ----------

    public V put(K key, V value) {
        if (key == null) throw new NullPointerException("key");
        if (value == null) throw new NullPointerException("value");
        while (true) {
            RbNode<K, V> observed = root;
            RbNode<K, V> existing = find(order, observed, key);
            V old;
            RbNode<K, V> newRoot;
            if (existing != null) {
                old = existing.value;
                newRoot = replace(observed, key, value);
            } else {
                old = null;
                newRoot = blacken(ins(observed, key, value));
            }
            synchronized (commitLock) {
                if (root == observed) {
                    root = newRoot;
                    return old;
                }
            }
        }
    }

    public V get(K key) {
        if (key == null) throw new NullPointerException("key");
        RbNode<K, V> n = find(order, root, key);
        return n == null ? null : n.value;
    }

    public V remove(K key) {
        if (key == null) throw new NullPointerException("key");
        while (true) {
            RbNode<K, V> observed = root;
            RbNode<K, V> existing = find(order, observed, key);
            if (existing == null) return null;
            RbNode<K, V> newRoot = blacken(del(observed, key));
            V old = existing.value;
            synchronized (commitLock) {
                if (root == observed) {
                    root = newRoot;
                    return old;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        if (key == null) throw new NullPointerException("key");
        return find(order, root, key) != null;
    }

    public int size() {
        RbNode<K, V> r = root;
        return r == null ? 0 : r.size;
    }

    public Entry<K, V> entryAt(int index) {
        return entryAtRoot(root, index);
    }

    public int rank(K key) {
        if (key == null) throw new NullPointerException("key");
        RbNode<K, V> n = root;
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
        return new TreeSnapshot<K, V>(order, root);
    }

    // ---------- shared helpers ----------

    static <K, V> RbNode<K, V> find(Order<K> order, RbNode<K, V> n, K key) {
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c == 0) return n;
            n = c < 0 ? n.left : n.right;
        }
        return null;
    }

    static <K, V> Entry<K, V> entryAtRoot(RbNode<K, V> n, int index) {
        if (index < 0 || index >= sz(n)) {
            throw new IndexOutOfBoundsException("index " + index);
        }
        while (true) {
            int ls = sz(n.left);
            if (index < ls) {
                n = n.left;
            } else if (index == ls) {
                return new ImmutableEntry<K, V>(n.key, n.value);
            } else {
                index -= ls + 1;
                n = n.right;
            }
        }
    }

    private static <K, V> int sz(RbNode<K, V> n) {
        return n == null ? 0 : n.size;
    }

    private static <K, V> boolean isRed(RbNode<K, V> n) {
        return n != null && n.red;
    }

    private static <K, V> RbNode<K, V> mk(boolean red, RbNode<K, V> l, K k, V v, RbNode<K, V> r) {
        return new RbNode<K, V>(red, l, k, v, r);
    }

    private static <K, V> RbNode<K, V> blacken(RbNode<K, V> n) {
        if (n == null || !n.red) return n;
        return mk(false, n.left, n.key, n.value, n.right);
    }

    private static <K, V> RbNode<K, V> sub1(RbNode<K, V> n) {
        return mk(true, n.left, n.key, n.value, n.right);
    }

    // Build a black node, fixing a red-red violation among its children/grandchildren.
    private static <K, V> RbNode<K, V> balance(RbNode<K, V> l, K k, V v, RbNode<K, V> r) {
        if (isRed(l)) {
            if (isRed(l.left)) {
                RbNode<K, V> ll = l.left;
                return mk(true,
                        mk(false, ll.left, ll.key, ll.value, ll.right),
                        l.key, l.value,
                        mk(false, l.right, k, v, r));
            }
            if (isRed(l.right)) {
                RbNode<K, V> m = l.right;
                return mk(true,
                        mk(false, l.left, l.key, l.value, m.left),
                        m.key, m.value,
                        mk(false, m.right, k, v, r));
            }
        }
        if (isRed(r)) {
            if (isRed(r.left)) {
                RbNode<K, V> m = r.left;
                return mk(true,
                        mk(false, l, k, v, m.left),
                        m.key, m.value,
                        mk(false, m.right, r.key, r.value, r.right));
            }
            if (isRed(r.right)) {
                RbNode<K, V> rr = r.right;
                return mk(true,
                        mk(false, l, k, v, r.left),
                        r.key, r.value,
                        mk(false, rr.left, rr.key, rr.value, rr.right));
            }
        }
        return mk(false, l, k, v, r);
    }

    // ---------- insertion / replacement ----------

    private RbNode<K, V> ins(RbNode<K, V> n, K k, V v) {
        if (n == null) return mk(true, null, k, v, null);
        int c = order.compare(k, n.key);
        if (c < 0) {
            RbNode<K, V> l = ins(n.left, k, v);
            return n.red ? mk(true, l, n.key, n.value, n.right)
                    : balance(l, n.key, n.value, n.right);
        } else if (c > 0) {
            RbNode<K, V> r = ins(n.right, k, v);
            return n.red ? mk(true, n.left, n.key, n.value, r)
                    : balance(n.left, n.key, n.value, r);
        }
        return mk(n.red, n.left, n.key, v, n.right);
    }

    // Key known to be present; keep original key representative and colors.
    private RbNode<K, V> replace(RbNode<K, V> n, K k, V v) {
        int c = order.compare(k, n.key);
        if (c < 0) return mk(n.red, replace(n.left, k, v), n.key, n.value, n.right);
        if (c > 0) return mk(n.red, n.left, n.key, n.value, replace(n.right, k, v));
        return mk(n.red, n.left, n.key, v, n.right);
    }

    // ---------- deletion (persistent, after Kahrs) ----------

    private RbNode<K, V> del(RbNode<K, V> n, K k) {
        if (n == null) return null;
        int c = order.compare(k, n.key);
        if (c < 0) {
            RbNode<K, V> l = del(n.left, k);
            if (n.left != null && !n.left.red) {
                return balleft(l, n.key, n.value, n.right);
            }
            return mk(true, l, n.key, n.value, n.right);
        } else if (c > 0) {
            RbNode<K, V> r = del(n.right, k);
            if (n.right != null && !n.right.red) {
                return balright(n.left, n.key, n.value, r);
            }
            return mk(true, n.left, n.key, n.value, r);
        }
        return app(n.left, n.right);
    }

    private static <K, V> RbNode<K, V> balleft(RbNode<K, V> l, K k, V v, RbNode<K, V> r) {
        if (isRed(l)) {
            return mk(true, blacken(l), k, v, r);
        }
        if (r != null && !r.red) {
            return balance(l, k, v, mk(true, r.left, r.key, r.value, r.right));
        }
        // r is red with black children
        RbNode<K, V> rl = r.left;
        return mk(true,
                mk(false, l, k, v, rl.left),
                rl.key, rl.value,
                balance(rl.right, r.key, r.value, sub1(r.right)));
    }

    private static <K, V> RbNode<K, V> balright(RbNode<K, V> l, K k, V v, RbNode<K, V> r) {
        if (isRed(r)) {
            return mk(true, l, k, v, blacken(r));
        }
        if (l != null && !l.red) {
            return balance(mk(true, l.left, l.key, l.value, l.right), k, v, r);
        }
        // l is red with black children
        RbNode<K, V> lr = l.right;
        return mk(true,
                balance(sub1(l.left), l.key, l.value, lr.left),
                lr.key, lr.value,
                mk(false, lr.right, k, v, r));
    }

    private static <K, V> RbNode<K, V> app(RbNode<K, V> a, RbNode<K, V> b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.red && b.red) {
            RbNode<K, V> m = app(a.right, b.left);
            if (isRed(m)) {
                return mk(true,
                        mk(true, a.left, a.key, a.value, m.left),
                        m.key, m.value,
                        mk(true, m.right, b.key, b.value, b.right));
            }
            return mk(true, a.left, a.key, a.value,
                    mk(true, m, b.key, b.value, b.right));
        }
        if (!a.red && !b.red) {
            RbNode<K, V> m = app(a.right, b.left);
            if (isRed(m)) {
                return mk(true,
                        mk(false, a.left, a.key, a.value, m.left),
                        m.key, m.value,
                        mk(false, m.right, b.key, b.value, b.right));
            }
            return balleft(a.left, a.key, a.value,
                    mk(false, m, b.key, b.value, b.right));
        }
        if (b.red) {
            return mk(true, app(a, b.left), b.key, b.value, b.right);
        }
        return mk(true, a.left, a.key, a.value, app(a.right, b));
    }
}
