@TreeDictionary.ThreadSafe
public final class TreeDictionary<K, V> {
    @interface ThreadSafe {}


    public interface Order<K> {
        int compare(K left, K right);
    }

    public interface Entry<K, V> {
        K key();

        V value();
    }

    public interface Snapshot<K, V> {
        int size();

        V get(K key);

        Entry<K, V> entryAt(int index);
    }

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    /** Immutable persistent red-black node. Subtree size is cached. */
    private static final class Node<K, V> {
        final boolean red;
        final K key;
        final V value;
        final Node<K, V> left;
        final Node<K, V> right;
        final int size;

        Node(boolean red, Node<K, V> left, K key, V value, Node<K, V> right) {
            this.red = red;
            this.left = left;
            this.key = key;
            this.value = value;
            this.right = right;
            this.size = sizeOf(left) + sizeOf(right) + 1;
        }
    }

    /** Result of a deletion step; deficit means black height dropped by one. */
    private static final class Del<K, V> {
        final Node<K, V> node;
        final boolean deficit;

        Del(Node<K, V> node, boolean deficit) {
            this.node = node;
            this.deficit = deficit;
        }
    }

    private static final class EntryImpl<K, V> implements Entry<K, V> {
        private final K key;
        private final V value;

        EntryImpl(K key, V value) {
            this.key = key;
            this.value = value;
        }

        @Override
        public K key() {
            return key;
        }

        @Override
        public V value() {
            return value;
        }
    }

    private static final class SnapshotImpl<K, V> implements Snapshot<K, V> {
        private final Order<K> order;
        private final Node<K, V> root;

        SnapshotImpl(Order<K> order, Node<K, V> root) {
            this.order = order;
            this.root = root;
        }

        @Override
        public int size() {
            return sizeOf(root);
        }

        @Override
        public V get(K key) {
            requireNonNull(key, "key");
            Node<K, V> n = find(order, root, key);
            return n == null ? null : n.value;
        }

        @Override
        public Entry<K, V> entryAt(int index) {
            return TreeDictionary.entryAt(root, index);
        }
    }

    private final Order<K> order;
    // Writers serialize on this monitor; readers never lock and read the
    // volatile root once, which yields a coherent immutable version.
    private final Object writeLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        requireNonNull(order, "order");
        this.order = order;
        this.root = null;
    }

    public V put(K key, V value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");
        synchronized (writeLock) {
            Node<K, V> current = root;
            Node<K, V> existing = find(order, current, key);
            V previous = existing == null ? null : existing.value;
            root = blacken(ins(order, current, key, value));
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
            Del<K, V> d = del(order, current, key);
            root = blacken(d.node);
            return existing.value;
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key, "key");
        return find(order, root, key) != null;
    }

    public int size() {
        return sizeOf(root);
    }

    public Entry<K, V> entryAt(int index) {
        return entryAt(root, index);
    }

    public int rank(K key) {
        requireNonNull(key, "key");
        Node<K, V> n = root;
        int acc = 0;
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c == 0) {
                return acc + sizeOf(n.left);
            } else if (c < 0) {
                n = n.left;
            } else {
                acc += sizeOf(n.left) + 1;
                n = n.right;
            }
        }
        return acc;
    }

    public Snapshot<K, V> snapshot() {
        return new SnapshotImpl<K, V>(order, root);
    }

    // ----------------------------------------------------------------------
    // Helpers
    // ----------------------------------------------------------------------

    private static void requireNonNull(Object o, String name) {
        if (o == null) {
            throw new NullPointerException(name + " must not be null");
        }
    }

    private static <K, V> int sizeOf(Node<K, V> n) {
        return n == null ? 0 : n.size;
    }

    private static <K, V> boolean isRed(Node<K, V> n) {
        return n != null && n.red;
    }

    private static <K, V> Node<K, V> mk(boolean red, Node<K, V> l, K k, V v, Node<K, V> r) {
        return new Node<K, V>(red, l, k, v, r);
    }

    private static <K, V> Node<K, V> blacken(Node<K, V> n) {
        if (n == null || !n.red) {
            return n;
        }
        return mk(BLACK, n.left, n.key, n.value, n.right);
    }

    private static <K, V> Node<K, V> find(Order<K> order, Node<K, V> t, K key) {
        Node<K, V> n = t;
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c == 0) {
                return n;
            }
            n = c < 0 ? n.left : n.right;
        }
        return null;
    }

    private static <K, V> Entry<K, V> entryAt(Node<K, V> root, int index) {
        if (index < 0 || index >= sizeOf(root)) {
            throw new IndexOutOfBoundsException("index " + index + " out of range");
        }
        Node<K, V> n = root;
        int i = index;
        while (true) {
            int ls = sizeOf(n.left);
            if (i < ls) {
                n = n.left;
            } else if (i == ls) {
                return new EntryImpl<K, V>(n.key, n.value);
            } else {
                i -= ls + 1;
                n = n.right;
            }
        }
    }

    // ----------------------------------------------------------------------
    // Insertion (persistent, path copying)
    // ----------------------------------------------------------------------

    private static <K, V> Node<K, V> ins(Order<K> order, Node<K, V> t, K key, V value) {
        if (t == null) {
            return mk(RED, null, key, value, null);
        }
        int c = order.compare(key, t.key);
        if (c < 0) {
            return balance(t.red, ins(order, t.left, key, value), t.key, t.value, t.right);
        }
        if (c > 0) {
            return balance(t.red, t.left, t.key, t.value, ins(order, t.right, key, value));
        }
        // Replace value; retain original key representative.
        return mk(t.red, t.left, t.key, value, t.right);
    }

    private static <K, V> Node<K, V> balance(boolean red, Node<K, V> l, K k, V v, Node<K, V> r) {
        if (red) {
            return mk(RED, l, k, v, r);
        }
        if (isRed(l) && isRed(l.left)) {
            // l = R(R(a,x,b), y, c)
            return mk(RED,
                    mk(BLACK, l.left.left, l.left.key, l.left.value, l.left.right),
                    l.key, l.value,
                    mk(BLACK, l.right, k, v, r));
        }
        if (isRed(l) && isRed(l.right)) {
            // l = R(a, x, R(b, y, c))
            return mk(RED,
                    mk(BLACK, l.left, l.key, l.value, l.right.left),
                    l.right.key, l.right.value,
                    mk(BLACK, l.right.right, k, v, r));
        }
        if (isRed(r) && isRed(r.left)) {
            // r = R(R(b,y,c), z, d)
            return mk(RED,
                    mk(BLACK, l, k, v, r.left.left),
                    r.left.key, r.left.value,
                    mk(BLACK, r.left.right, r.key, r.value, r.right));
        }
        if (isRed(r) && isRed(r.right)) {
            // r = R(b, y, R(c, z, d))
            return mk(RED,
                    mk(BLACK, l, k, v, r.left),
                    r.key, r.value,
                    blacken(r.right));
        }
        return mk(BLACK, l, k, v, r);
    }

    // ----------------------------------------------------------------------
    // Deletion (persistent, with black-height deficit propagation)
    // ----------------------------------------------------------------------

    /** Precondition: key is present in t. */
    private static <K, V> Del<K, V> del(Order<K> order, Node<K, V> t, K key) {
        if (t == null) {
            return new Del<K, V>(null, false);
        }
        int c = order.compare(key, t.key);
        if (c < 0) {
            Del<K, V> d = del(order, t.left, key);
            if (d.deficit) {
                return balLeft(t.red, d.node, t.key, t.value, t.right);
            }
            return new Del<K, V>(mk(t.red, d.node, t.key, t.value, t.right), false);
        }
        if (c > 0) {
            Del<K, V> d = del(order, t.right, key);
            if (d.deficit) {
                return balRight(t.red, t.left, t.key, t.value, d.node);
            }
            return new Del<K, V>(mk(t.red, t.left, t.key, t.value, d.node), false);
        }
        return removeNode(t);
    }

    /** Removes the node t itself, returning the replacement subtree. */
    private static <K, V> Del<K, V> removeNode(Node<K, V> t) {
        if (t.left == null) {
            if (t.right == null) {
                return new Del<K, V>(null, !t.red);
            }
            return new Del<K, V>(blacken(t.right), false);
        }
        if (t.right == null) {
            return new Del<K, V>(blacken(t.left), false);
        }
        Node<K, V> m = t.right;
        while (m.left != null) {
            m = m.left;
        }
        Del<K, V> d = delMin(t.right);
        if (d.deficit) {
            return balRight(t.red, t.left, m.key, m.value, d.node);
        }
        return new Del<K, V>(mk(t.red, t.left, m.key, m.value, d.node), false);
    }

    /** Removes the leftmost node of t. */
    private static <K, V> Del<K, V> delMin(Node<K, V> t) {
        if (t.left == null) {
            return removeNode(t);
        }
        Del<K, V> d = delMin(t.left);
        if (d.deficit) {
            return balLeft(t.red, d.node, t.key, t.value, t.right);
        }
        return new Del<K, V>(mk(t.red, d.node, t.key, t.value, t.right), false);
    }

    /** Left subtree l is one black level short; r has the expected black height. */
    private static <K, V> Del<K, V> balLeft(boolean red, Node<K, V> l, K k, V v, Node<K, V> r) {
        if (isRed(r)) {
            // Only possible when parent is black: rotate, then fix the new left side.
            Del<K, V> inner = balLeft(RED, l, k, v, r.left);
            return new Del<K, V>(mk(BLACK, inner.node, r.key, r.value, r.right), false);
        }
        if (isRed(r.left)) {
            Node<K, V> rl = r.left;
            return new Del<K, V>(
                    mk(red,
                            mk(BLACK, l, k, v, rl.left),
                            rl.key, rl.value,
                            mk(BLACK, rl.right, r.key, r.value, r.right)),
                    false);
        }
        if (isRed(r.right)) {
            return new Del<K, V>(
                    mk(red,
                            mk(BLACK, l, k, v, r.left),
                            r.key, r.value,
                            blacken(r.right)),
                    false);
        }
        // Sibling and its children are black: recolor sibling red.
        return new Del<K, V>(
                mk(BLACK, l, k, v, mk(RED, r.left, r.key, r.value, r.right)),
                !red);
    }

    /** Right subtree r is one black level short; l has the expected black height. */
    private static <K, V> Del<K, V> balRight(boolean red, Node<K, V> l, K k, V v, Node<K, V> r) {
        if (isRed(l)) {
            Del<K, V> inner = balRight(RED, l.right, k, v, r);
            return new Del<K, V>(mk(BLACK, l.left, l.key, l.value, inner.node), false);
        }
        if (isRed(l.right)) {
            Node<K, V> lr = l.right;
            return new Del<K, V>(
                    mk(red,
                            mk(BLACK, l.left, l.key, l.value, lr.left),
                            lr.key, lr.value,
                            mk(BLACK, lr.right, k, v, r)),
                    false);
        }
        if (isRed(l.left)) {
            return new Del<K, V>(
                    mk(red,
                            blacken(l.left),
                            l.key, l.value,
                            mk(BLACK, l.right, k, v, r)),
                    false);
        }
        return new Del<K, V>(
                mk(BLACK, mk(RED, l.left, l.key, l.value, l.right), k, v, r),
                !red);
    }
}
