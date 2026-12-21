import java.util.*;  // placeholder removed below
interface Order<T> {
    int compare(T left, T right);
}

interface Snapshot<T> {
    int size();
    int distinctSize();
    int count(T item);
    T get(int index);
}

@TreeBag.ThreadSafe
public class TreeBag<T> {
    @interface ThreadSafe {}


    // Immutable persistent node.
    private static final class Node<T> {
        final boolean red;
        final Node<T> left, right;
        final T item;
        final int count;
        final int total;     // occurrences in subtree
        final int distinct;  // distinct items in subtree

        Node(boolean red, Node<T> left, T item, int count, Node<T> right) {
            this.red = red;
            this.left = left;
            this.item = item;
            this.count = count;
            this.right = right;
            this.total = tot(left) + count + tot(right);
            this.distinct = dis(left) + 1 + dis(right);
        }
    }

    private static <T> int tot(Node<T> n) { return n == null ? 0 : n.total; }
    private static <T> int dis(Node<T> n) { return n == null ? 0 : n.distinct; }
    private static <T> boolean isRed(Node<T> n) { return n != null && n.red; }

    private static <T> Node<T> mk(boolean red, Node<T> l, Node<T> src, Node<T> r) {
        return new Node<T>(red, l, src.item, src.count, r);
    }

    private static <T> Node<T> blackOf(Node<T> n) {
        return n.red ? new Node<T>(false, n.left, n.item, n.count, n.right) : n;
    }

    private static <T> Node<T> redOf(Node<T> n) {
        return n.red ? n : new Node<T>(true, n.left, n.item, n.count, n.right);
    }

    // ---- read-only helpers (work on any immutable root) ----

    private static <T> int countIn(Node<T> n, T item, Order<T> order) {
        while (n != null) {
            int c = order.compare(item, n.item);
            if (c == 0) return n.count;
            n = c < 0 ? n.left : n.right;
        }
        return 0;
    }

    private static <T> T getIn(Node<T> root, int index) {
        if (index < 0 || index >= tot(root)) throw new IndexOutOfBoundsException("index " + index);
        Node<T> n = root;
        while (true) {
            int ls = tot(n.left);
            if (index < ls) {
                n = n.left;
            } else {
                index -= ls;
                if (index < n.count) return n.item;
                index -= n.count;
                n = n.right;
            }
        }
    }

    private static <T> int rankIn(Node<T> n, T item, Order<T> order) {
        int r = 0;
        while (n != null) {
            int c = order.compare(item, n.item);
            if (c <= 0) {
                n = n.left;
            } else {
                r += tot(n.left) + n.count;
                n = n.right;
            }
        }
        return r;
    }

    // ---- persistent updates ----

    private static <T> Node<T> balance(Node<T> l, Node<T> m, Node<T> r) {
        if (isRed(l) && isRed(r)) {
            return mk(true, blackOf(l), m, blackOf(r));
        }
        if (isRed(l) && isRed(l.left)) {
            return mk(true, blackOf(l.left), l, mk(false, l.right, m, r));
        }
        if (isRed(l) && isRed(l.right)) {
            Node<T> lr = l.right;
            return mk(true, mk(false, l.left, l, lr.left), lr, mk(false, lr.right, m, r));
        }
        if (isRed(r) && isRed(r.left)) {
            Node<T> rl = r.left;
            return mk(true, mk(false, l, m, rl.left), rl, mk(false, rl.right, r, r.right));
        }
        if (isRed(r) && isRed(r.right)) {
            return mk(true, mk(false, l, m, r.left), r, blackOf(r.right));
        }
        return mk(false, l, m, r);
    }

    private static <T> Node<T> balLeft(Node<T> l, Node<T> m, Node<T> r) {
        if (isRed(l)) {
            return mk(true, blackOf(l), m, r);
        }
        if (!isRed(r)) {
            return balance(l, m, redOf(r));
        }
        Node<T> rl = r.left;
        return mk(true, mk(false, l, m, rl.left), rl,
                balance(rl.right, r, redOf(r.right)));
    }

    private static <T> Node<T> balRight(Node<T> l, Node<T> m, Node<T> r) {
        if (isRed(r)) {
            return mk(true, l, m, blackOf(r));
        }
        if (!isRed(l)) {
            return balance(redOf(l), m, r);
        }
        Node<T> lr = l.right;
        return mk(true, balance(redOf(l.left), l, lr.left), lr,
                mk(false, lr.right, m, r));
    }

    private static <T> Node<T> app(Node<T> a, Node<T> b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.red && b.red) {
            Node<T> bc = app(a.right, b.left);
            if (isRed(bc)) {
                return mk(true, mk(true, a.left, a, bc.left), bc, mk(true, bc.right, b, b.right));
            }
            return mk(true, a.left, a, mk(true, bc, b, b.right));
        }
        if (!a.red && !b.red) {
            Node<T> bc = app(a.right, b.left);
            if (isRed(bc)) {
                return mk(true, mk(false, a.left, a, bc.left), bc, mk(false, bc.right, b, b.right));
            }
            return balLeft(a.left, a, mk(false, bc, b, b.right));
        }
        if (b.red) {
            return mk(true, app(a, b.left), b, b.right);
        }
        return mk(true, a.left, a, app(a.right, b));
    }

    private static <T> Node<T> del(Node<T> n, T item, Order<T> order) {
        int c = order.compare(item, n.item);
        if (c < 0) {
            Node<T> l = n.left;
            Node<T> nl = del(l, item, order);
            if (l != null && !l.red) return balLeft(nl, n, n.right);
            return mk(true, nl, n, n.right);
        } else if (c > 0) {
            Node<T> r = n.right;
            Node<T> nr = del(r, item, order);
            if (r != null && !r.red) return balRight(n.left, n, nr);
            return mk(true, n.left, n, nr);
        }
        return app(n.left, n.right);
    }

    // Change count of an existing item by delta, preserving shape and colors.
    private static <T> Node<T> adjust(Node<T> n, T item, int delta, Order<T> order) {
        int c = order.compare(item, n.item);
        if (c < 0) return new Node<T>(n.red, adjust(n.left, item, delta, order), n.item, n.count, n.right);
        if (c > 0) return new Node<T>(n.red, n.left, n.item, n.count, adjust(n.right, item, delta, order));
        return new Node<T>(n.red, n.left, n.item, n.count + delta, n.right);
    }

    private static <T> Node<T> ins(Node<T> n, T item, Order<T> order) {
        if (n == null) return new Node<T>(true, null, item, 1, null);
        int c = order.compare(item, n.item);
        if (c < 0) {
            Node<T> nl = ins(n.left, item, order);
            return n.red ? mk(true, nl, n, n.right) : balance(nl, n, n.right);
        } else {
            Node<T> nr = ins(n.right, item, order);
            return n.red ? mk(true, n.left, n, nr) : balance(n.left, n, nr);
        }
    }

    // ---- snapshot ----

    private static final class SnapImpl<T> implements Snapshot<T> {
        private final Node<T> root;
        private final Order<T> order;

        SnapImpl(Node<T> root, Order<T> order) {
            this.root = root;
            this.order = order;
        }

        public int size() { return tot(root); }
        public int distinctSize() { return dis(root); }

        public int count(T item) {
            if (item == null) throw new NullPointerException("item");
            return countIn(root, item, order);
        }

        public T get(int index) { return getIn(root, index); }
    }

    // ---- live structure ----
    // Readers are lock-free over an immutable volatile root. Writers build a new
    // path-copied version without holding any lock, then publish it with a brief
    // validated commit (retry if another writer committed first).

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Node<T> root;

    public TreeBag(Order<T> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
    }

    public void add(T item) {
        if (item == null) throw new NullPointerException("item");
        while (true) {
            Node<T> r = root;
            if (tot(r) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size overflow");
            }
            Node<T> nr;
            if (countIn(r, item, order) > 0) {
                nr = adjust(r, item, 1, order);
            } else {
                nr = blackOf(ins(r, item, order));
            }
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
        while (true) {
            Node<T> r = root;
            int c = countIn(r, item, order);
            if (c == 0) return false;
            Node<T> nr;
            if (c > 1) {
                nr = adjust(r, item, -1, order);
            } else {
                nr = del(r, item, order);
                if (nr != null) nr = blackOf(nr);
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
        return countIn(root, item, order);
    }

    public int size() { return tot(root); }

    public int distinctSize() { return dis(root); }

    public T get(int index) { return getIn(root, index); }

    public int rank(T item) {
        if (item == null) throw new NullPointerException("item");
        return rankIn(root, item, order);
    }

    public Snapshot<T> snapshot() {
        return new SnapImpl<T>(root, order);
    }
}
