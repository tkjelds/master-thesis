// File: TreeBag.java

interface Order<T> {
    int compare(T left, T right);
}

@Snapshot.ThreadSafe
final class Snapshot<T> {
    @interface ThreadSafe {}

    private final TreeBag.Version<T> version;
    private final Order<T> order;

    Snapshot(TreeBag.Version<T> version, Order<T> order) {
        this.version = version;
        this.order = order;
    }

    public int size() {
        return TreeBag.sum(version.root);
    }

    public int distinctSize() {
        return version.distinct;
    }

    public int count(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return TreeBag.countIn(version.root, item, order);
    }

    public T get(int index) {
        return TreeBag.select(version.root, index);
    }
}

@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}


    static final boolean RED = true;
    static final boolean BLACK = false;

    /** Immutable red-black node; one per comparison-equivalence class. */
    static final class Node<T> {
        final T key;
        final int count;
        final boolean red;
        final Node<T> left;
        final Node<T> right;
        final int total;

        Node(T key, int count, boolean red, Node<T> left, Node<T> right) {
            this.key = key;
            this.count = count;
            this.red = red;
            this.left = left;
            this.right = right;
            this.total = TreeBag.sum(left) + count + TreeBag.sum(right);
        }
    }

    /** Immutable version: a root plus the number of distinct classes. */
    static final class Version<T> {
        final Node<T> root;
        final int distinct;

        Version(Node<T> root, int distinct) {
            this.root = root;
            this.distinct = distinct;
        }
    }

    /** Result of a structural deletion: new subtree and whether its black height shrank by one. */
    static final class Removal<T> {
        final Node<T> node;
        final boolean shrunk;

        Removal(Node<T> node, boolean shrunk) {
            this.node = node;
            this.shrunk = shrunk;
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    // Readers take one volatile read of an immutable version; writers commit
    // by swapping this reference under commitLock, retrying on conflict.
    private volatile Version<T> state;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.state = new Version<>(null, 0);
    }

    // ------------------------------------------------------------------
    // Public operations
    // ------------------------------------------------------------------

    /**
     * Adds one occurrence. Never blocks: under contention the update is
     * recomputed on the latest version and retried. Throws
     * IllegalStateException (before any mutation) if size would overflow int.
     */
    public void add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Version<T> v = state;
            if (sum(v.root) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size would overflow int");
            }
            int existing = countIn(v.root, item, order);
            Node<T> newRoot = black(insert(v.root, item, order));
            int newDistinct = existing == 0 ? v.distinct + 1 : v.distinct;
            synchronized (commitLock) {
                if (state == v) {
                    state = new Version<>(newRoot, newDistinct);
                    return;
                }
            }
        }
    }

    /**
     * Removes one occurrence. Returns false (without mutation) if absent.
     * Never blocks; retries on conflict.
     */
    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Version<T> v = state;
            int c = countIn(v.root, item, order);
            if (c == 0) {
                return false;
            }
            Removal<T> r = del(v.root, item, order);
            Node<T> newRoot = r.node == null ? null : black(r.node);
            int newDistinct = c == 1 ? v.distinct - 1 : v.distinct;
            synchronized (commitLock) {
                if (state == v) {
                    state = new Version<>(newRoot, newDistinct);
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Version<T> v = state;
        return countIn(v.root, item, order);
    }

    public int size() {
        Version<T> v = state;
        return sum(v.root);
    }

    public int distinctSize() {
        Version<T> v = state;
        return v.distinct;
    }

    /** Zero-based position in the sorted sequence including repetitions. */
    public T get(int index) {
        Version<T> v = state;
        return select(v.root, index);
    }

    /** Number of occurrences strictly smaller than item. */
    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Version<T> v = state;
        return rankIn(v.root, item, order);
    }

    /** O(1) capture of an immutable historical state. */
    public Snapshot<T> snapshot() {
        Version<T> v = state;
        return new Snapshot<>(v, order);
    }

    // ------------------------------------------------------------------
    // Read helpers (pure, operate on immutable nodes)
    // ------------------------------------------------------------------

    static <T> int sum(Node<T> n) {
        return n == null ? 0 : n.total;
    }

    static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    static <T> Node<T> black(Node<T> n) {
        return new Node<>(n.key, n.count, BLACK, n.left, n.right);
    }

    static <T> int countIn(Node<T> n, T item, Order<T> ord) {
        while (n != null) {
            int c = ord.compare(item, n.key);
            if (c < 0) {
                n = n.left;
            } else if (c > 0) {
                n = n.right;
            } else {
                return n.count;
            }
        }
        return 0;
    }

    static <T> int rankIn(Node<T> n, T item, Order<T> ord) {
        int acc = 0;
        while (n != null) {
            if (ord.compare(n.key, item) < 0) {
                acc += sum(n.left) + n.count;
                n = n.right;
            } else {
                n = n.left;
            }
        }
        return acc;
    }

    static <T> T select(Node<T> root, int index) {
        if (index < 0 || index >= sum(root)) {
            throw new IndexOutOfBoundsException("index " + index);
        }
        Node<T> n = root;
        int i = index;
        while (true) {
            int lt = sum(n.left);
            if (i < lt) {
                n = n.left;
            } else if (i < lt + n.count) {
                return n.key;
            } else {
                i -= lt + n.count;
                n = n.right;
            }
        }
    }

    // ------------------------------------------------------------------
    // Persistent red-black insertion (path copying, Okasaki-style balance)
    // ------------------------------------------------------------------

    static <T> Node<T> insert(Node<T> n, T x, Order<T> ord) {
        if (n == null) {
            return new Node<>(x, 1, RED, null, null);
        }
        int c = ord.compare(x, n.key);
        if (c < 0) {
            return balance(n.red, insert(n.left, x, ord), n.key, n.count, n.right);
        }
        if (c > 0) {
            return balance(n.red, n.left, n.key, n.count, insert(n.right, x, ord));
        }
        // Retain existing representative; only the count changes.
        return new Node<>(n.key, n.count + 1, n.red, n.left, n.right);
    }

    static <T> Node<T> balance(boolean red, Node<T> l, T k, int c, Node<T> r) {
        if (!red) {
            if (isRed(l) && isRed(l.left)) {
                return new Node<>(l.key, l.count, RED,
                        black(l.left),
                        new Node<>(k, c, BLACK, l.right, r));
            }
            if (isRed(l) && isRed(l.right)) {
                return new Node<>(l.right.key, l.right.count, RED,
                        new Node<>(l.key, l.count, BLACK, l.left, l.right.left),
                        new Node<>(k, c, BLACK, l.right.right, r));
            }
            if (isRed(r) && isRed(r.left)) {
                return new Node<>(r.left.key, r.left.count, RED,
                        new Node<>(k, c, BLACK, l, r.left.left),
                        new Node<>(r.key, r.count, BLACK, r.left.right, r.right));
            }
            if (isRed(r) && isRed(r.right)) {
                return new Node<>(r.key, r.count, RED,
                        new Node<>(k, c, BLACK, l, r.left),
                        black(r.right));
            }
        }
        return new Node<>(k, c, red, l, r);
    }

    // ------------------------------------------------------------------
    // Persistent red-black deletion (black-height shrink propagation)
    // ------------------------------------------------------------------

    static <T> Removal<T> del(Node<T> n, T x, Order<T> ord) {
        int c = ord.compare(x, n.key);
        if (c < 0) {
            Removal<T> r = del(n.left, x, ord);
            if (!r.shrunk) {
                return new Removal<>(new Node<>(n.key, n.count, n.red, r.node, n.right), false);
            }
            return fixLeft(n.red, r.node, n.key, n.count, n.right);
        }
        if (c > 0) {
            Removal<T> r = del(n.right, x, ord);
            if (!r.shrunk) {
                return new Removal<>(new Node<>(n.key, n.count, n.red, n.left, r.node), false);
            }
            return fixRight(n.red, n.left, n.key, n.count, r.node);
        }
        if (n.count > 1) {
            return new Removal<>(new Node<>(n.key, n.count - 1, n.red, n.left, n.right), false);
        }
        return removeNode(n);
    }

    /** Removes the node n entirely (its count is exactly one). */
    static <T> Removal<T> removeNode(Node<T> n) {
        if (n.left == null && n.right == null) {
            return new Removal<>(null, !n.red);
        }
        if (n.left == null) {
            return new Removal<>(black(n.right), false);
        }
        if (n.right == null) {
            return new Removal<>(black(n.left), false);
        }
        Node<T> m = minNode(n.right);
        Removal<T> r = delMin(n.right);
        Node<T> joined = new Node<>(m.key, m.count, n.red, n.left, r.node);
        if (!r.shrunk) {
            return new Removal<>(joined, false);
        }
        return fixRight(n.red, n.left, m.key, m.count, r.node);
    }

    static <T> Node<T> minNode(Node<T> n) {
        while (n.left != null) {
            n = n.left;
        }
        return n;
    }

    /** Removes the minimum node of subtree n. */
    static <T> Removal<T> delMin(Node<T> n) {
        if (n.left == null) {
            return removeNode(n);
        }
        Removal<T> r = delMin(n.left);
        if (!r.shrunk) {
            return new Removal<>(new Node<>(n.key, n.count, n.red, r.node, n.right), false);
        }
        return fixLeft(n.red, r.node, n.key, n.count, n.right);
    }

    /**
     * Left child lShort has black height one less than sibling r.
     * pRed is the color of the parent being rebuilt.
     */
    static <T> Removal<T> fixLeft(boolean pRed, Node<T> l, T k, int c, Node<T> r) {
        if (!r.red) {
            if (!isRed(r.left) && !isRed(r.right)) {
                Node<T> nr = new Node<>(r.key, r.count, RED, r.left, r.right);
                return new Removal<>(new Node<>(k, c, BLACK, l, nr), !pRed);
            }
            if (isRed(r.right)) {
                Node<T> p = new Node<>(k, c, BLACK, l, r.left);
                Node<T> rr = black(r.right);
                return new Removal<>(new Node<>(r.key, r.count, pRed, p, rr), false);
            }
            Node<T> x = r.left;
            Node<T> p = new Node<>(k, c, BLACK, l, x.left);
            Node<T> rr = new Node<>(r.key, r.count, BLACK, x.right, r.right);
            return new Removal<>(new Node<>(x.key, x.count, pRed, p, rr), false);
        }
        // Sibling red: rotate so the short side gets a black sibling.
        Removal<T> q = fixLeft(RED, l, k, c, r.left);
        return new Removal<>(new Node<>(r.key, r.count, BLACK, q.node, r.right), false);
    }

    /**
     * Right child rShort has black height one less than sibling l.
     * pRed is the color of the parent being rebuilt.
     */
    static <T> Removal<T> fixRight(boolean pRed, Node<T> l, T k, int c, Node<T> r) {
        if (!l.red) {
            if (!isRed(l.left) && !isRed(l.right)) {
                Node<T> nl = new Node<>(l.key, l.count, RED, l.left, l.right);
                return new Removal<>(new Node<>(k, c, BLACK, nl, r), !pRed);
            }
            if (isRed(l.left)) {
                Node<T> p = new Node<>(k, c, BLACK, l.right, r);
                Node<T> ll = black(l.left);
                return new Removal<>(new Node<>(l.key, l.count, pRed, ll, p), false);
            }
            Node<T> x = l.right;
            Node<T> p = new Node<>(k, c, BLACK, x.right, r);
            Node<T> ll = new Node<>(l.key, l.count, BLACK, l.left, x.left);
            return new Removal<>(new Node<>(x.key, x.count, pRed, ll, p), false);
        }
        Removal<T> q = fixRight(RED, l.right, k, c, r);
        return new Removal<>(new Node<>(l.key, l.count, BLACK, l.left, q.node), false);
    }
}
