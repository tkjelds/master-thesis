interface Order<T> {
    int compare(T left, T right);
}

/**
 * Concurrent indexed red-black-tree multiset.
 *
 * Concurrency design:
 * - The bag's state is an immutable persistent red-black tree (RbTree). Every
 *   update path-copies the affected nodes and produces a new RbTree value.
 * - Readers (count, size, distinctSize, get, rank, snapshot) never take a lock.
 *   They read the volatile root reference once and operate on that immutable
 *   version, so each read is linearizable at its volatile read.
 * - Writers (add, remove) compute the new version and publish it under a private
 *   monitor. The monitor is held only for the short commit step (no waiting,
 *   no callbacks into user code while held except the order comparisons, which
 *   are required to be pure). Because the new version is computed before
 *   publication, any exception (overflow, invalid index, comparator failure)
 *   leaves the published state unchanged.
 * - Snapshots capture the current immutable version in O(1); later updates
 *   path-copy and never alter earlier versions.
 *
 * Blocking policy: the bag is unbounded (limited only by int size). Operations
 * never wait for a condition. Adding beyond Integer.MAX_VALUE total occurrences
 * fails immediately with IllegalStateException. Removing from an empty or absent
 * item returns false. get on an invalid index throws IndexOutOfBoundsException.
 */
@TreeBag.ThreadSafe
public class TreeBag<T> {
    @interface ThreadSafe {}

    private final Object writeLock = new Object();
    private final Order<T> order;
    private volatile RbTree<T> tree;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.tree = new RbTree<>(order);
    }

    public void add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (writeLock) {
            RbTree<T> current = tree;
            RbTree<T> next = current.plusOne(item);
            tree = next;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        synchronized (writeLock) {
            RbTree<T> current = tree;
            RbTree<T> next = current.minusOne(item);
            if (next == null) {
                return false;
            }
            tree = next;
            return true;
        }
    }

    public int count(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        RbTree<T> current = tree;
        return current.count(item);
    }

    public int size() {
        RbTree<T> current = tree;
        return current.size();
    }

    public int distinctSize() {
        RbTree<T> current = tree;
        return current.distinctSize();
    }

    public T get(int index) {
        RbTree<T> current = tree;
        return current.get(index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        RbTree<T> current = tree;
        return current.rank(item);
    }

    public Snapshot<T> snapshot() {
        RbTree<T> current = tree;
        return new Snapshot<>(current);
    }
}

/** Immutable, coherent historical view of a TreeBag. */
@Snapshot.ThreadSafe
final class Snapshot<T> {
    @interface ThreadSafe {}

    private final RbTree<T> state;

    Snapshot(RbTree<T> state) {
        this.state = state;
    }

    public int size() {
        return state.size();
    }

    public int distinctSize() {
        return state.distinctSize();
    }

    public int count(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return state.count(item);
    }

    public T get(int index) {
        return state.get(index);
    }
}

/**
 * Immutable persistent red-black tree with per-subtree occurrence totals.
 * All updates return new versions via path copying; existing versions are never
 * modified.
 */
@RbTree.ThreadSafe
final class RbTree<T> {
    @interface ThreadSafe {}


    static final class Node<E> {
        final boolean red;
        final E key;
        final int count;
        final int total;
        final Node<E> left;
        final Node<E> right;

        Node(boolean red, E key, int count, Node<E> left, Node<E> right) {
            this.red = red;
            this.key = key;
            this.count = count;
            this.left = left;
            this.right = right;
            this.total = count + sizeOf(left) + sizeOf(right);
        }

        static <E> int sizeOf(Node<E> n) {
            return n == null ? 0 : n.total;
        }
    }

    /** Result of a structural deletion: new subtree plus black-height-decreased flag. */
    static final class Del<E> {
        final Node<E> node;
        final boolean shortened;

        Del(Node<E> node, boolean shortened) {
            this.node = node;
            this.shortened = shortened;
        }
    }

    private final Order<T> order;
    private final Node<T> root;
    private final int size;
    private final int distinct;

    RbTree(Order<T> order) {
        this(order, null, 0, 0);
    }

    private RbTree(Order<T> order, Node<T> root, int size, int distinct) {
        this.order = order;
        this.root = root;
        this.size = size;
        this.distinct = distinct;
    }

    int size() {
        return size;
    }

    int distinctSize() {
        return distinct;
    }

    int count(T item) {
        Node<T> n = find(item);
        return n == null ? 0 : n.count;
    }

    private Node<T> find(T item) {
        Node<T> n = root;
        while (n != null) {
            int c = order.compare(item, n.key);
            if (c < 0) {
                n = n.left;
            } else if (c > 0) {
                n = n.right;
            } else {
                return n;
            }
        }
        return null;
    }

    T get(int index) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index " + index + " for size " + size);
        }
        Node<T> n = root;
        int i = index;
        while (true) {
            int ls = Node.sizeOf(n.left);
            if (i < ls) {
                n = n.left;
            } else if (i < ls + n.count) {
                return n.key;
            } else {
                i -= ls + n.count;
                n = n.right;
            }
        }
    }

    int rank(T item) {
        int acc = 0;
        Node<T> n = root;
        while (n != null) {
            int c = order.compare(item, n.key);
            if (c <= 0) {
                n = n.left;
            } else {
                acc += Node.sizeOf(n.left) + n.count;
                n = n.right;
            }
        }
        return acc;
    }

    /** Returns the version with one more occurrence of item. */
    RbTree<T> plusOne(T item) {
        if (size == Integer.MAX_VALUE) {
            throw new IllegalStateException("total size would overflow int");
        }
        int prior = count(item);
        Node<T> newRoot = blacken(ins(root, item, order));
        return new RbTree<>(order, newRoot, size + 1, prior == 0 ? distinct + 1 : distinct);
    }

    /** Returns the version with one fewer occurrence, or null if item is absent. */
    RbTree<T> minusOne(T item) {
        Node<T> n = find(item);
        if (n == null) {
            return null;
        }
        Node<T> newRoot;
        if (n.count > 1) {
            newRoot = adjust(root, item, -1, order);
        } else {
            newRoot = blacken(del(root, item, order).node);
        }
        return new RbTree<>(order, newRoot, size - 1, n.count == 1 ? distinct - 1 : distinct);
    }

    // ---- helpers ----

    private static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    private static <T> Node<T> black(Node<T> n) {
        return new Node<>(false, n.key, n.count, n.left, n.right);
    }

    private static <T> Node<T> red(Node<T> n) {
        return new Node<>(true, n.key, n.count, n.left, n.right);
    }

    private static <T> Node<T> blacken(Node<T> n) {
        return (n != null && n.red) ? black(n) : n;
    }

    private static <T> Node<T> adjust(Node<T> h, T item, int delta, Order<T> o) {
        int c = o.compare(item, h.key);
        if (c < 0) {
            return new Node<>(h.red, h.key, h.count, adjust(h.left, item, delta, o), h.right);
        }
        if (c > 0) {
            return new Node<>(h.red, h.key, h.count, h.left, adjust(h.right, item, delta, o));
        }
        return new Node<>(h.red, h.key, h.count + delta, h.left, h.right);
    }

    // ---- insertion (Okasaki-style persistent balance) ----

    private static <T> Node<T> ins(Node<T> h, T item, Order<T> o) {
        if (h == null) {
            return new Node<>(true, item, 1, null, null);
        }
        int c = o.compare(item, h.key);
        if (c < 0) {
            return balance(h.red, h.key, h.count, ins(h.left, item, o), h.right);
        }
        if (c > 0) {
            return balance(h.red, h.key, h.count, h.left, ins(h.right, item, o));
        }
        return new Node<>(h.red, h.key, h.count + 1, h.left, h.right);
    }

    private static <T> Node<T> balance(boolean red, T k, int c, Node<T> l, Node<T> r) {
        if (!red) {
            if (isRed(l) && isRed(l.left)) {
                return new Node<>(true, l.key, l.count,
                        black(l.left),
                        new Node<>(false, k, c, l.right, r));
            }
            if (isRed(l) && isRed(l.right)) {
                Node<T> lr = l.right;
                return new Node<>(true, lr.key, lr.count,
                        new Node<>(false, l.key, l.count, l.left, lr.left),
                        new Node<>(false, k, c, lr.right, r));
            }
            if (isRed(r) && isRed(r.left)) {
                Node<T> rl = r.left;
                return new Node<>(true, rl.key, rl.count,
                        new Node<>(false, k, c, l, rl.left),
                        new Node<>(false, r.key, r.count, rl.right, r.right));
            }
            if (isRed(r) && isRed(r.right)) {
                return new Node<>(true, r.key, r.count,
                        new Node<>(false, k, c, l, r.left),
                        black(r.right));
            }
        }
        return new Node<>(red, k, c, l, r);
    }

    // ---- deletion (functional red-black delete with black-height-shortened flag) ----

    /** Precondition: item is present with count 1 in the subtree rooted at h. */
    private static <T> Del<T> del(Node<T> h, T item, Order<T> o) {
        int c = o.compare(item, h.key);
        if (c < 0) {
            Del<T> d = del(h.left, item, o);
            if (d.shortened) {
                return fixLeft(h.red, h.key, h.count, d.node, h.right);
            }
            return new Del<>(new Node<>(h.red, h.key, h.count, d.node, h.right), false);
        }
        if (c > 0) {
            Del<T> d = del(h.right, item, o);
            if (d.shortened) {
                return fixRight(h.red, h.key, h.count, h.left, d.node);
            }
            return new Del<>(new Node<>(h.red, h.key, h.count, h.left, d.node), false);
        }
        return removeNode(h);
    }

    /** Removes the node h itself structurally, moving its successor into place if needed. */
    private static <T> Del<T> removeNode(Node<T> h) {
        if (h.left == null || h.right == null) {
            Node<T> child = (h.left != null) ? h.left : h.right;
            if (child == null) {
                return new Del<>(null, !h.red);
            }
            // The only child must be a red leaf in a valid tree; blacken it.
            return new Del<>(black(child), false);
        }
        Node<T> m = h.right;
        while (m.left != null) {
            m = m.left;
        }
        Del<T> d = delMin(h.right);
        if (d.shortened) {
            return fixRight(h.red, m.key, m.count, h.left, d.node);
        }
        return new Del<>(new Node<>(h.red, m.key, m.count, h.left, d.node), false);
    }

    private static <T> Del<T> delMin(Node<T> h) {
        if (h.left == null) {
            return removeNode(h);
        }
        Del<T> d = delMin(h.left);
        if (d.shortened) {
            return fixLeft(h.red, h.key, h.count, d.node, h.right);
        }
        return new Del<>(new Node<>(h.red, h.key, h.count, d.node, h.right), false);
    }

    /**
     * Repairs a node whose left subtree (def) lost one black level relative to
     * the sibling sib. Returns a node whose black height equals the original
     * node's, or flags a further shortening.
     */
    private static <T> Del<T> fixLeft(boolean red, T k, int c, Node<T> def, Node<T> sib) {
        if (isRed(sib)) {
            Node<T> nl = fixLeft(true, k, c, def, sib.left).node;
            return new Del<>(new Node<>(false, sib.key, sib.count, nl, sib.right), false);
        }
        if (isRed(sib.right)) {
            Node<T> sr = sib.right;
            return new Del<>(new Node<>(red, sib.key, sib.count,
                    new Node<>(false, k, c, def, sib.left),
                    black(sr)), false);
        }
        if (isRed(sib.left)) {
            Node<T> t = sib.left;
            return new Del<>(new Node<>(red, t.key, t.count,
                    new Node<>(false, k, c, def, t.left),
                    new Node<>(false, sib.key, sib.count, t.right, sib.right)), false);
        }
        return new Del<>(new Node<>(false, k, c, def, red(sib)), !red);
    }

    /** Mirror image of fixLeft: the right subtree (def) is the deficient one. */
    private static <T> Del<T> fixRight(boolean red, T k, int c, Node<T> sib, Node<T> def) {
        if (isRed(sib)) {
            Node<T> nr = fixRight(true, k, c, sib.right, def).node;
            return new Del<>(new Node<>(false, sib.key, sib.count, sib.left, nr), false);
        }
        if (isRed(sib.left)) {
            return new Del<>(new Node<>(red, sib.key, sib.count,
                    black(sib.left),
                    new Node<>(false, k, c, sib.right, def)), false);
        }
        if (isRed(sib.right)) {
            Node<T> t = sib.right;
            return new Del<>(new Node<>(red, t.key, t.count,
                    new Node<>(false, sib.key, sib.count, sib.left, t.left),
                    new Node<>(false, k, c, t.right, def)), false);
        }
        return new Del<>(new Node<>(false, k, c, red(sib), def), !red);
    }
}
