import java.lang.*;

interface Order<T> {
    int compare(T left, T right);
}

interface Snapshot<T> {
    int size();
    int distinctSize();
    int count(T item);
    T get(int index);
}

/**
 * Concurrent indexed red-black-tree multiset.
 *
 * Design: the tree is fully persistent (immutable nodes, path copying). The only
 * mutable shared state is a volatile root reference.
 *  - Reads (count, size, distinctSize, get, rank, snapshot) are lock-free: they read
 *    the volatile root once and traverse an immutable tree. Snapshot is O(1).
 *  - Writers build the new version off to the side (optimistic) and then commit with a
 *    very short synchronized block that validates the root is unchanged and installs the
 *    new root; otherwise they retry on the new root. The tree-building work is
 *    done outside any lock, so there is no collection-wide lock held during operations.
 *  - No operation blocks waiting for a condition (no bounded/empty waiting): add always
 *    succeeds or throws, remove returns false if absent.
 */
@TreeBag.ThreadSafe
public class TreeBag<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final T item;
        final int count;
        final boolean red;
        final Node<T> left, right;
        final int total;
        final int nodes;

        Node(T item, int count, boolean red, Node<T> left, Node<T> right) {
            this.item = item;
            this.count = count;
            this.red = red;
            this.left = left;
            this.right = right;
            this.total = count + (left == null ? 0 : left.total) + (right == null ? 0 : right.total);
            this.nodes = 1 + (left == null ? 0 : left.nodes) + (right == null ? 0 : right.nodes);
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Node<T> root;

    public TreeBag(Order<T> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
    }

    // ---------- helpers ----------
    private static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    private static <T> boolean isBlackNode(Node<T> n) {
        return n != null && !n.red;
    }

    private static <T> int totalOf(Node<T> n) {
        return n == null ? 0 : n.total;
    }

    private static <T> Node<T> mk(boolean red, Node<T> l, Node<T> n, Node<T> r) {
        return new Node<T>(n.item, n.count, red, l, r);
    }

    private static <T> Node<T> blacken(Node<T> n) {
        if (n != null && n.red) return mk(false, n.left, n, n.right);
        return n;
    }

    // Black node (l, x, r) with Okasaki rebalancing.
    private static <T> Node<T> balance(Node<T> l, Node<T> x, Node<T> r) {
        if (isRed(l)) {
            if (isRed(l.left)) {
                Node<T> ll = l.left;
                return mk(true, mk(false, ll.left, ll, ll.right), l, mk(false, l.right, x, r));
            }
            if (isRed(l.right)) {
                Node<T> lr = l.right;
                return mk(true, mk(false, l.left, l, lr.left), lr, mk(false, lr.right, x, r));
            }
        }
        if (isRed(r)) {
            if (isRed(r.left)) {
                Node<T> rl = r.left;
                return mk(true, mk(false, l, x, rl.left), rl, mk(false, rl.right, r, r.right));
            }
            if (isRed(r.right)) {
                Node<T> rr = r.right;
                return mk(true, mk(false, l, x, r.left), r, mk(false, rr.left, rr, rr.right));
            }
        }
        return mk(false, l, x, r);
    }

    private static <T> Node<T> balleft(Node<T> l, Node<T> y, Node<T> r) {
        if (isRed(l)) {
            return mk(true, mk(false, l.left, l, l.right), y, r);
        }
        if (isBlackNode(r)) {
            return balance(l, y, mk(true, r.left, r, r.right));
        }
        // r red with black left child
        Node<T> rl = r.left;
        Node<T> c = r.right;
        Node<T> c1 = mk(true, c.left, c, c.right);
        return mk(true, mk(false, l, y, rl.left), rl, balance(rl.right, r, c1));
    }

    private static <T> Node<T> balright(Node<T> l, Node<T> x, Node<T> r) {
        if (isRed(r)) {
            return mk(true, l, x, mk(false, r.left, r, r.right));
        }
        if (isBlackNode(l)) {
            return balance(mk(true, l.left, l, l.right), x, r);
        }
        // l red with black right child
        Node<T> lr = l.right;
        Node<T> a = l.left;
        Node<T> a1 = mk(true, a.left, a, a.right);
        return mk(true, balance(a1, l, lr.left), lr, mk(false, lr.right, x, r));
    }

    private static <T> Node<T> app(Node<T> a, Node<T> b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.red && b.red) {
            Node<T> m = app(a.right, b.left);
            if (isRed(m)) {
                return mk(true, mk(true, a.left, a, m.left), m, mk(true, m.right, b, b.right));
            }
            return mk(true, a.left, a, mk(true, m, b, b.right));
        }
        if (!a.red && !b.red) {
            Node<T> m = app(a.right, b.left);
            if (isRed(m)) {
                return mk(true, mk(false, a.left, a, m.left), m, mk(false, m.right, b, b.right));
            }
            return balleft(a.left, a, mk(false, m, b, b.right));
        }
        if (b.red) {
            return mk(true, app(a, b.left), b, b.right);
        }
        return mk(true, a.left, a, app(a.right, b));
    }

    private Node<T> ins(Node<T> t, T item) {
        if (t == null) return new Node<T>(item, 1, true, null, null);
        int c = order.compare(item, t.item);
        if (c < 0) {
            Node<T> nl = ins(t.left, item);
            return t.red ? mk(true, nl, t, t.right) : balance(nl, t, t.right);
        } else if (c > 0) {
            Node<T> nr = ins(t.right, item);
            return t.red ? mk(true, t.left, t, nr) : balance(t.left, t, nr);
        }
        return new Node<T>(t.item, t.count + 1, t.red, t.left, t.right);
    }

    private Node<T> dec(Node<T> t, T item) {
        int c = order.compare(item, t.item);
        if (c < 0) return mk(t.red, dec(t.left, item), t, t.right);
        if (c > 0) return mk(t.red, t.left, t, dec(t.right, item));
        return new Node<T>(t.item, t.count - 1, t.red, t.left, t.right);
    }

    private Node<T> del(Node<T> t, T item) {
        int c = order.compare(item, t.item);
        if (c < 0) {
            Node<T> nl = del(t.left, item);
            if (isBlackNode(t.left)) return balleft(nl, t, t.right);
            return mk(true, nl, t, t.right);
        } else if (c > 0) {
            Node<T> nr = del(t.right, item);
            if (isBlackNode(t.right)) return balright(t.left, t, nr);
            return mk(true, t.left, t, nr);
        }
        return app(t.left, t.right);
    }

    private static <T> Node<T> find(Order<T> order, Node<T> t, T item) {
        while (t != null) {
            int c = order.compare(item, t.item);
            if (c == 0) return t;
            t = c < 0 ? t.left : t.right;
        }
        return null;
    }

    private static <T> T select(Node<T> t, int index) {
        if (t == null || index < 0 || index >= t.total) throw new IndexOutOfBoundsException("index " + index);
        while (true) {
            int lt = totalOf(t.left);
            if (index < lt) {
                t = t.left;
            } else if (index < lt + t.count) {
                return t.item;
            } else {
                index -= lt + t.count;
                t = t.right;
            }
        }
    }

    // ---------- public API ----------
    public void add(T item) {
        if (item == null) throw new NullPointerException("item");
        for (;;) {
            Node<T> r = root;
            if (totalOf(r) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size overflow");
            }
            Node<T> nr = blacken(ins(r, item));
            synchronized (commitLock) {
                if (root == r) {
                    root = nr;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("item");
        for (;;) {
            Node<T> r = root;
            Node<T> n = find(order, r, item);
            if (n == null) return false;
            Node<T> nr;
            if (n.count > 1) {
                nr = dec(r, item);
            } else {
                nr = blacken(del(r, item));
            }
            synchronized (commitLock) {
                if (root == r) {
                    root = nr;
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        if (item == null) throw new NullPointerException("item");
        Node<T> n = find(order, root, item);
        return n == null ? 0 : n.count;
    }

    public int size() {
        return totalOf(root);
    }

    public int distinctSize() {
        Node<T> r = root;
        return r == null ? 0 : r.nodes;
    }

    public T get(int index) {
        return select(root, index);
    }

    public int rank(T item) {
        if (item == null) throw new NullPointerException("item");
        Node<T> t = root;
        int rank = 0;
        while (t != null) {
            int c = order.compare(item, t.item);
            if (c <= 0) {
                t = t.left;
            } else {
                rank += totalOf(t.left) + t.count;
                t = t.right;
            }
        }
        return rank;
    }

    public Snapshot<T> snapshot() {
        return new SnapshotImpl<T>(root, order);
    }

    private static final class SnapshotImpl<T> implements Snapshot<T> {
        private final Node<T> snapRoot;
        private final Order<T> snapOrder;

        SnapshotImpl(Node<T> root, Order<T> order) {
            this.snapRoot = root;
            this.snapOrder = order;
        }

        public int size() {
            return totalOf(snapRoot);
        }

        public int distinctSize() {
            return snapRoot == null ? 0 : snapRoot.nodes;
        }

        public int count(T item) {
            if (item == null) throw new NullPointerException("item");
            Node<T> n = find(snapOrder, snapRoot, item);
            return n == null ? 0 : n.count;
        }

        public T get(int index) {
            return select(snapRoot, index);
        }
    }
}
