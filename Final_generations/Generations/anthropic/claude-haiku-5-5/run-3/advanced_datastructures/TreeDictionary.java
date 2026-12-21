@TreeDictionary.ThreadSafe
public class TreeDictionary<K, V> {
    @interface ThreadSafe {}


    public interface Order<T> {
        int compare(T left, T right);
    }

    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public K key() {
            return key;
        }

        public V value() {
            return value;
        }
    }

    public interface Snapshot<K, V> {
        int size();

        V get(K key);

        Entry<K, V> entryAt(int index);
    }

    private static final class Node<K, V> {
        final K key;
        final V value;
        final boolean red;
        final Node<K, V> left;
        final Node<K, V> right;
        final int size;

        Node(K key, V value, boolean red, Node<K, V> left, Node<K, V> right) {
            this.key = key;
            this.value = value;
            this.red = red;
            this.left = left;
            this.right = right;
            this.size = cnt(left) + cnt(right) + 1;
        }
    }

    // Result of a recursive deletion step. shorter == true means the returned
    // subtree has one less black height than before. key/value carry the
    // removed minimum when produced by delMin.
    private static final class Res<K, V> {
        final Node<K, V> node;
        final boolean shorter;
        K key;
        V value;

        Res(Node<K, V> node, boolean shorter) {
            this.node = node;
            this.shorter = shorter;
        }
    }

    private static final class SnapshotImpl<K, V> implements Snapshot<K, V> {
        private final Order<K> order;
        private final Node<K, V> root;

        SnapshotImpl(Order<K> order, Node<K, V> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return cnt(root);
        }

        public V get(K key) {
            requireNonNull(key, "key");
            Node<K, V> n = find(order, root, key);
            return n == null ? null : n.value;
        }

        public Entry<K, V> entryAt(int index) {
            if (index < 0 || index >= cnt(root)) {
                throw new IndexOutOfBoundsException("index " + index);
            }
            return select(root, index);
        }
    }

    private final Order<K> order;
    private final Object writeLock = new Object();
    // Published immutable persistent tree. Readers take a volatile snapshot of
    // this reference; writers replace it under writeLock. Writes never block
    // reads and never wait; they always complete immediately (unbounded map).
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        requireNonNull(order, "order");
        this.order = order;
    }

    public V put(K key, V value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");
        synchronized (writeLock) {
            Node<K, V> current = root;
            Node<K, V> existing = find(order, current, key);
            V previous = existing == null ? null : existing.value;
            Node<K, V> next = ins(current, key, value);
            root = paint(false, next);
            return previous;
        }
    }

    public V get(K key) {
        requireNonNull(key, "key");
        Node<K, V> n = find(order, root, key);
        return n == null ? null : n.value;
    }

    public V remove(K key) {
        requireNonNull(key, "key");
        synchronized (writeLock) {
            Node<K, V> current = root;
            Node<K, V> existing = find(order, current, key);
            if (existing == null) {
                return null;
            }
            Res<K, V> d = del(current, key);
            root = d.node == null ? null : paint(false, d.node);
            return existing.value;
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key, "key");
        return find(order, root, key) != null;
    }

    public int size() {
        return cnt(root);
    }

    public Entry<K, V> entryAt(int index) {
        Node<K, V> snap = root;
        if (index < 0 || index >= cnt(snap)) {
            throw new IndexOutOfBoundsException("index " + index);
        }
        return select(snap, index);
    }

    public int rank(K key) {
        requireNonNull(key, "key");
        Node<K, V> t = root;
        int acc = 0;
        while (t != null) {
            int c = order.compare(key, t.key);
            if (c <= 0) {
                if (c == 0) {
                    return acc + cnt(t.left);
                }
                t = t.left;
            } else {
                acc += cnt(t.left) + 1;
                t = t.right;
            }
        }
        return acc;
    }

    public Snapshot<K, V> snapshot() {
        return new SnapshotImpl<K, V>(order, root);
    }

    // ----- helpers -----

    private static void requireNonNull(Object o, String name) {
        if (o == null) {
            throw new NullPointerException(name + " must not be null");
        }
    }

    private static <K, V> int cnt(Node<K, V> n) {
        return n == null ? 0 : n.size;
    }

    private static <K, V> boolean isRed(Node<K, V> n) {
        return n != null && n.red;
    }

    private static <K, V> Node<K, V> mk(boolean red, K k, V v, Node<K, V> l, Node<K, V> r) {
        return new Node<K, V>(k, v, red, l, r);
    }

    private static <K, V> Node<K, V> paint(boolean red, Node<K, V> n) {
        return new Node<K, V>(n.key, n.value, red, n.left, n.right);
    }

    private static <K, V> Node<K, V> find(Order<K> order, Node<K, V> t, K key) {
        while (t != null) {
            int c = order.compare(key, t.key);
            if (c < 0) {
                t = t.left;
            } else if (c > 0) {
                t = t.right;
            } else {
                return t;
            }
        }
        return null;
    }

    private static <K, V> Entry<K, V> select(Node<K, V> t, int idx) {
        while (true) {
            int ls = cnt(t.left);
            if (idx < ls) {
                t = t.left;
            } else if (idx == ls) {
                return new Entry<K, V>(t.key, t.value);
            } else {
                idx -= ls + 1;
                t = t.right;
            }
        }
    }

    // Okasaki-style insertion, persistent (path copying).
    private Node<K, V> ins(Node<K, V> t, K key, V value) {
        if (t == null) {
            return new Node<K, V>(key, value, true, null, null);
        }
        int c = order.compare(key, t.key);
        if (c < 0) {
            return balance(t.red, ins(t.left, key, value), t.right, t.key, t.value);
        }
        if (c > 0) {
            return balance(t.red, t.left, ins(t.right, key, value), t.key, t.value);
        }
        // Replace value; retain the original key representative.
        return new Node<K, V>(t.key, value, t.red, t.left, t.right);
    }

    private static <K, V> Node<K, V> balance(boolean red, Node<K, V> l, Node<K, V> r, K k, V v) {
        if (!red) {
            if (isRed(l) && isRed(l.left)) {
                Node<K, V> ll = l.left;
                return new Node<K, V>(l.key, l.value, true,
                        new Node<K, V>(ll.key, ll.value, false, ll.left, ll.right),
                        new Node<K, V>(k, v, false, l.right, r));
            }
            if (isRed(l) && isRed(l.right)) {
                Node<K, V> lr = l.right;
                return new Node<K, V>(lr.key, lr.value, true,
                        new Node<K, V>(l.key, l.value, false, l.left, lr.left),
                        new Node<K, V>(k, v, false, lr.right, r));
            }
            if (isRed(r) && isRed(r.left)) {
                Node<K, V> rl = r.left;
                return new Node<K, V>(rl.key, rl.value, true,
                        new Node<K, V>(k, v, false, l, rl.left),
                        new Node<K, V>(r.key, r.value, false, rl.right, r.right));
            }
            if (isRed(r) && isRed(r.right)) {
                Node<K, V> rr = r.right;
                return new Node<K, V>(r.key, r.value, true,
                        new Node<K, V>(k, v, false, l, r.left),
                        new Node<K, V>(rr.key, rr.value, false, rr.left, rr.right));
            }
        }
        return new Node<K, V>(k, v, red, l, r);
    }

    // Removes a key known to be present in subtree t.
    private Res<K, V> del(Node<K, V> t, K key) {
        int c = order.compare(key, t.key);
        if (c < 0) {
            Res<K, V> r = del(t.left, key);
            if (!r.shorter) {
                return new Res<K, V>(mk(t.red, t.key, t.value, r.node, t.right), false);
            }
            return fixLeft(t.red, t.key, t.value, r.node, t.right);
        }
        if (c > 0) {
            Res<K, V> r = del(t.right, key);
            if (!r.shorter) {
                return new Res<K, V>(mk(t.red, t.key, t.value, t.left, r.node), false);
            }
            return fixRight(t.red, t.key, t.value, t.left, r.node);
        }
        if (t.left == null) {
            return unlink(t);
        }
        if (t.right == null) {
            return new Res<K, V>(paint(false, t.left), false);
        }
        Res<K, V> r = delMin(t.right);
        if (!r.shorter) {
            return new Res<K, V>(mk(t.red, r.key, r.value, t.left, r.node), false);
        }
        return fixRight(t.red, r.key, r.value, t.left, r.node);
    }

    // Removes the minimum of subtree t, reporting its key and value.
    private Res<K, V> delMin(Node<K, V> t) {
        if (t.left == null) {
            Res<K, V> r = unlink(t);
            r.key = t.key;
            r.value = t.value;
            return r;
        }
        Res<K, V> r = delMin(t.left);
        Res<K, V> out;
        if (r.shorter) {
            out = fixLeft(t.red, t.key, t.value, r.node, t.right);
        } else {
            out = new Res<K, V>(mk(t.red, t.key, t.value, r.node, t.right), false);
        }
        out.key = r.key;
        out.value = r.value;
        return out;
    }

    // Removes a node with no left child.
    private static <K, V> Res<K, V> unlink(Node<K, V> t) {
        if (t.right == null) {
            return new Res<K, V>(null, !t.red);
        }
        // Black node with no left child has a red leaf as right child.
        return new Res<K, V>(paint(false, t.right), false);
    }

    // Left subtree l is one black level shorter than sibling r.
    private static <K, V> Res<K, V> fixLeft(boolean red, K pk, V pv, Node<K, V> l, Node<K, V> r) {
        if (!r.red) {
            if (isRed(r.left)) {
                Node<K, V> rl = r.left;
                return new Res<K, V>(
                        mk(red, rl.key, rl.value,
                                mk(false, pk, pv, l, rl.left),
                                mk(false, r.key, r.value, rl.right, r.right)),
                        false);
            }
            if (isRed(r.right)) {
                Node<K, V> rr = r.right;
                return new Res<K, V>(
                        mk(red, r.key, r.value,
                                mk(false, pk, pv, l, r.left),
                                paint(false, rr)),
                        false);
            }
            if (red) {
                return new Res<K, V>(mk(false, pk, pv, l, paint(true, r)), false);
            }
            return new Res<K, V>(mk(false, pk, pv, l, paint(true, r)), true);
        }
        // Sibling is red: rotate it up and repair the left side one level down.
        Res<K, V> sub = fixLeft(true, pk, pv, l, r.left);
        return new Res<K, V>(mk(false, r.key, r.value, sub.node, r.right), false);
    }

    // Right subtree r is one black level shorter than sibling l.
    private static <K, V> Res<K, V> fixRight(boolean red, K pk, V pv, Node<K, V> l, Node<K, V> r) {
        if (!l.red) {
            if (isRed(l.right)) {
                Node<K, V> lr = l.right;
                return new Res<K, V>(
                        mk(red, lr.key, lr.value,
                                mk(false, l.key, l.value, l.left, lr.left),
                                mk(false, pk, pv, lr.right, r)),
                        false);
            }
            if (isRed(l.left)) {
                Node<K, V> ll = l.left;
                return new Res<K, V>(
                        mk(red, l.key, l.value,
                                paint(false, ll),
                                mk(false, pk, pv, l.right, r)),
                        false);
            }
            if (red) {
                return new Res<K, V>(mk(false, pk, pv, paint(true, l), r), false);
            }
            return new Res<K, V>(mk(false, pk, pv, paint(true, l), r), true);
        }
        Res<K, V> sub = fixRight(true, pk, pv, l.right, r);
        return new Res<K, V>(mk(false, l.key, l.value, l.left, sub.node), false);
    }
}
