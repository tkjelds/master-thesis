@TreeDictionary.ThreadSafe
public final class TreeDictionary<K, V> {
    @interface ThreadSafe {}


    public interface Order<K> {
        int compare(K left, K right);
    }

    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        private Entry(K key, V value) {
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

    public static final class Snapshot<K, V> {
        private final Order<K> order;
        private final Node<K, V> root;

        private Snapshot(Order<K> order, Node<K, V> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return sizeOf(root);
        }

        public V get(K key) {
            requireNonNull(key);
            Node<K, V> n = find(order, root, key);
            return n == null ? null : n.value;
        }

        public Entry<K, V> entryAt(int index) {
            return selectAt(root, index);
        }
    }

    // Immutable persistent red-black node. Each node stores its subtree size
    // and black height (number of black nodes on any path to null, including itself).
    private static final class Node<K, V> {
        final K key;
        final V value;
        final Node<K, V> left;
        final Node<K, V> right;
        final boolean red;
        final int size;
        final int blackHeight;

        Node(K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
            this.key = key;
            this.value = value;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = sizeOf(left) + sizeOf(right) + 1;
            this.blackHeight = blackHeightOf(left) + (red ? 0 : 1);
        }
    }

    private static final class Split<K, V> {
        final Node<K, V> left;
        final Node<K, V> found;
        final Node<K, V> right;

        Split(Node<K, V> left, Node<K, V> found, Node<K, V> right) {
            this.left = left;
            this.found = found;
            this.right = right;
        }
    }

    private static final class Last<K, V> {
        final Node<K, V> rest;
        final K key;
        final V value;

        Last(Node<K, V> rest, K key, V value) {
            this.rest = rest;
            this.key = key;
            this.value = value;
        }
    }

    private final Order<K> order;
    // Published root of the current persistent tree. Readers read it without locking;
    // writers publish a freshly built root atomically through this volatile field.
    private volatile Node<K, V> root;
    // Guards only the O(1) compare-and-publish step of writers, never the tree construction.
    private final Object commitLock = new Object();

    public TreeDictionary(Order<K> order) {
        requireNonNull(order);
        this.order = order;
        this.root = null;
    }

    // Policy: no operation blocks on capacity. Readers are wait-free with respect to
    // writers (they traverse an immutable snapshot of the root). Writers build a new
    // persistent root optimistically and publish it if the root is unchanged; on conflict
    // they retry against the newer root. Empty-structure cases return null or throw
    // IndexOutOfBoundsException immediately.

    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        while (true) {
            Node<K, V> base = root;
            Split<K, V> s = split(order, base, key);
            K storedKey = s.found == null ? key : s.found.key;
            Node<K, V> next = join(s.left, storedKey, value, s.right);
            synchronized (commitLock) {
                if (root == base) {
                    root = next;
                    return s.found == null ? null : s.found.value;
                }
            }
        }
    }

    public V get(K key) {
        requireNonNull(key);
        Node<K, V> n = find(order, root, key);
        return n == null ? null : n.value;
    }

    public V remove(K key) {
        requireNonNull(key);
        while (true) {
            Node<K, V> base = root;
            Split<K, V> s = split(order, base, key);
            if (s.found == null) {
                return null;
            }
            Node<K, V> next = join2(s.left, s.right);
            synchronized (commitLock) {
                if (root == base) {
                    root = next;
                    return s.found.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key);
        return find(order, root, key) != null;
    }

    public int size() {
        return sizeOf(root);
    }

    public Entry<K, V> entryAt(int index) {
        return selectAt(root, index);
    }

    public int rank(K key) {
        requireNonNull(key);
        Node<K, V> n = root;
        int count = 0;
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c <= 0) {
                n = n.left;
            } else {
                count += sizeOf(n.left) + 1;
                n = n.right;
            }
        }
        return count;
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<>(order, root);
    }

    // ---------- helpers ----------

    private static void requireNonNull(Object o) {
        if (o == null) {
            throw new NullPointerException();
        }
    }

    private static <K, V> int sizeOf(Node<K, V> n) {
        return n == null ? 0 : n.size;
    }

    private static <K, V> int blackHeightOf(Node<K, V> n) {
        return n == null ? 0 : n.blackHeight;
    }

    private static <K, V> Entry<K, V> selectAt(Node<K, V> root, int index) {
        if (index < 0 || index >= sizeOf(root)) {
            throw new IndexOutOfBoundsException("index " + index);
        }
        Node<K, V> n = root;
        int i = index;
        while (true) {
            int ls = sizeOf(n.left);
            if (i < ls) {
                n = n.left;
            } else if (i == ls) {
                return new Entry<>(n.key, n.value);
            } else {
                i -= ls + 1;
                n = n.right;
            }
        }
    }

    private static <K, V> Node<K, V> find(Order<K> order, Node<K, V> n, K key) {
        while (n != null) {
            int c = order.compare(key, n.key);
            if (c == 0) {
                return n;
            }
            n = c < 0 ? n.left : n.right;
        }
        return null;
    }

    // Splits t into keys < key, the node with key == key (or null), and keys > key.
    // Every returned tree is a valid red-black tree built via join.
    private static <K, V> Split<K, V> split(Order<K> order, Node<K, V> t, K key) {
        if (t == null) {
            return new Split<>(null, null, null);
        }
        int c = order.compare(key, t.key);
        if (c == 0) {
            return new Split<>(t.left, t, t.right);
        }
        if (c < 0) {
            Split<K, V> s = split(order, t.left, key);
            return new Split<>(s.left, s.found, join(s.right, t.key, t.value, t.right));
        }
        Split<K, V> s = split(order, t.right, key);
        return new Split<>(join(t.left, t.key, t.value, s.left), s.found, s.right);
    }

    // Joins tl < (key, value) < tr into a valid red-black tree with black root.
    private static <K, V> Node<K, V> join(Node<K, V> tl, K key, V value, Node<K, V> tr) {
        Node<K, V> r = joinRaw(tl, key, value, tr);
        if (r.red) {
            r = new Node<>(r.key, r.value, r.left, r.right, false);
        }
        return r;
    }

    private static <K, V> Node<K, V> joinRaw(Node<K, V> tl, K key, V value, Node<K, V> tr) {
        int bl = blackHeightOf(tl);
        int br = blackHeightOf(tr);
        if (bl > br) {
            return joinRight(tl, key, value, tr);
        }
        if (bl < br) {
            return joinLeft(tl, key, value, tr);
        }
        return new Node<>(key, value, tl, tr, false);
    }

    // Precondition: black height of tl exceeds that of tr.
    private static <K, V> Node<K, V> joinRight(Node<K, V> tl, K key, V value, Node<K, V> tr) {
        if ((tl == null || !tl.red) && blackHeightOf(tl) == blackHeightOf(tr)) {
            return new Node<>(key, value, tl, tr, true);
        }
        Node<K, V> tp = joinRight(tl.right, key, value, tr);
        if (!tl.red && tp.red && tp.right != null && tp.right.red) {
            Node<K, V> rr = tp.right;
            Node<K, V> newLeft = new Node<>(tl.key, tl.value, tl.left, tp.left, false);
            Node<K, V> newRight = new Node<>(rr.key, rr.value, rr.left, rr.right, false);
            return new Node<>(tp.key, tp.value, newLeft, newRight, true);
        }
        return new Node<>(tl.key, tl.value, tl.left, tp, tl.red);
    }

    // Precondition: black height of tl is below that of tr.
    private static <K, V> Node<K, V> joinLeft(Node<K, V> tl, K key, V value, Node<K, V> tr) {
        if ((tr == null || !tr.red) && blackHeightOf(tl) == blackHeightOf(tr)) {
            return new Node<>(key, value, tl, tr, true);
        }
        Node<K, V> tp = joinLeft(tl, key, value, tr.left);
        if (!tr.red && tp.red && tp.left != null && tp.left.red) {
            Node<K, V> x = tp.left;
            Node<K, V> newLeft = new Node<>(x.key, x.value, x.left, x.right, false);
            Node<K, V> newRight = new Node<>(tr.key, tr.value, tp.right, tr.right, false);
            return new Node<>(tp.key, tp.value, newLeft, newRight, true);
        }
        return new Node<>(tr.key, tr.value, tp, tr.right, tr.red);
    }

    // Concatenates l and r where every key in l is smaller than every key in r.
    private static <K, V> Node<K, V> join2(Node<K, V> l, Node<K, V> r) {
        if (l == null) {
            return r;
        }
        if (r == null) {
            return l;
        }
        Last<K, V> last = removeLast(l);
        return join(last.rest, last.key, last.value, r);
    }

    private static <K, V> Last<K, V> removeLast(Node<K, V> t) {
        if (t.right == null) {
            return new Last<>(t.left, t.key, t.value);
        }
        Last<K, V> r = removeLast(t.right);
        return new Last<>(join(t.left, t.key, t.value, r.rest), r.key, r.value);
    }
}
