import java.util.*;

@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}


    private final Order<T> order;
    private volatile Node<T> root;
    private final Object commitLock = new Object();

    public TreeBag(Order<T> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
    }

    // ---------- immutable persistent node ----------
    private static final class Node<T> {
        final T item;
        final int cnt;
        final boolean red;
        final Node<T> left, right;
        final int total;
        final int distinct;

        Node(T item, int cnt, boolean red, Node<T> left, Node<T> right) {
            this.item = item;
            this.cnt = cnt;
            this.red = red;
            this.left = left;
            this.right = right;
            this.total = tot(left) + tot(right) + cnt;
            this.distinct = dist(left) + dist(right) + 1;
        }
    }

    private static <T> int tot(Node<T> n) { return n == null ? 0 : n.total; }
    private static <T> int dist(Node<T> n) { return n == null ? 0 : n.distinct; }
    private static <T> boolean isRed(Node<T> n) { return n != null && n.red; }
    private static <T> boolean isBlack(Node<T> n) { return n != null && !n.red; }

    private static <T> Node<T> mk(boolean red, Node<T> l, Node<T> src, Node<T> r) {
        return new Node<T>(src.item, src.cnt, red, l, r);
    }

    private static <T> Node<T> sub1(Node<T> c) {
        return mk(true, c.left, c, c.right);
    }

    // balance a black node (Okasaki)
    private static <T> Node<T> bal(Node<T> l, Node<T> n, Node<T> r) {
        if (isRed(l)) {
            if (isRed(l.left)) {
                return mk(true, mk(false, l.left.left, l.left, l.left.right), l,
                        mk(false, l.right, n, r));
            }
            if (isRed(l.right)) {
                return mk(true, mk(false, l.left, l, l.right.left), l.right,
                        mk(false, l.right.right, n, r));
            }
        }
        if (isRed(r)) {
            if (isRed(r.left)) {
                return mk(true, mk(false, l, n, r.left.left), r.left,
                        mk(false, r.left.right, r, r.right));
            }
            if (isRed(r.right)) {
                return mk(true, mk(false, l, n, r.left), r,
                        mk(false, r.right.left, r.right, r.right.right));
            }
        }
        return mk(false, l, n, r);
    }

    // ---------- pure (persistent) operations ----------
    private Node<T> find(Node<T> t, T item) {
        while (t != null) {
            int c = order.compare(item, t.item);
            if (c == 0) return t;
            t = c < 0 ? t.left : t.right;
        }
        return null;
    }

    private Node<T> inc(Node<T> t, T item, int d) {
        int c = order.compare(item, t.item);
        if (c == 0) return new Node<T>(t.item, t.cnt + d, t.red, t.left, t.right);
        if (c < 0) return new Node<T>(t.item, t.cnt, t.red, inc(t.left, item, d), t.right);
        return new Node<T>(t.item, t.cnt, t.red, t.left, inc(t.right, item, d));
    }

    private Node<T> ins(Node<T> t, T item) {
        if (t == null) return new Node<T>(item, 1, true, null, null);
        int c = order.compare(item, t.item);
        if (c < 0) {
            Node<T> l = ins(t.left, item);
            return t.red ? mk(true, l, t, t.right) : bal(l, t, t.right);
        } else {
            Node<T> r = ins(t.right, item);
            return t.red ? mk(true, t.left, t, r) : bal(t.left, t, r);
        }
    }

    private static <T> Node<T> blacken(Node<T> t) {
        if (t == null || !t.red) return t;
        return mk(false, t.left, t, t.right);
    }

    private Node<T> del(Node<T> t, T item) {
        if (t == null) return null;
        int c = order.compare(item, t.item);
        if (c < 0) {
            Node<T> nl = del(t.left, item);
            if (isBlack(t.left)) return balleft(nl, t, t.right);
            return mk(true, nl, t, t.right);
        } else if (c > 0) {
            Node<T> nr = del(t.right, item);
            if (isBlack(t.right)) return balright(t.left, t, nr);
            return mk(true, t.left, t, nr);
        }
        return app(t.left, t.right);
    }

    private static <T> Node<T> balleft(Node<T> l, Node<T> x, Node<T> r) {
        if (isRed(l)) {
            return mk(true, mk(false, l.left, l, l.right), x, r);
        }
        if (isBlack(r)) {
            return bal(l, x, mk(true, r.left, r, r.right));
        }
        // r red with black left child
        return mk(true, mk(false, l, x, r.left.left), r.left,
                bal(r.left.right, r, sub1(r.right)));
    }

    private static <T> Node<T> balright(Node<T> l, Node<T> x, Node<T> r) {
        if (isRed(r)) {
            return mk(true, l, x, mk(false, r.left, r, r.right));
        }
        if (isBlack(l)) {
            return bal(mk(true, l.left, l, l.right), x, r);
        }
        // l red with black right child
        return mk(true, bal(sub1(l.left), l, l.right.left), l.right,
                mk(false, l.right.right, x, r));
    }

    private static <T> Node<T> app(Node<T> a, Node<T> b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.red && b.red) {
            Node<T> m = app(a.right, b.left);
            if (isRed(m)) {
                return mk(true, mk(true, a.left, a, m.left), m,
                        mk(true, m.right, b, b.right));
            }
            return mk(true, a.left, a, mk(true, m, b, b.right));
        }
        if (!a.red && !b.red) {
            Node<T> m = app(a.right, b.left);
            if (isRed(m)) {
                return mk(true, mk(false, a.left, a, m.left), m,
                        mk(false, m.right, b, b.right));
            }
            return balleft(a.left, a, mk(false, m, b, b.right));
        }
        if (b.red) {
            return mk(true, app(a, b.left), b, b.right);
        }
        return mk(true, a.left, a, app(a.right, b));
    }

    // ---------- public API ----------
    public void add(T item) {
        if (item == null) throw new NullPointerException("item");
        while (true) {
            Node<T> base = root;
            if (tot(base) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size overflow");
            }
            Node<T> nr;
            if (find(base, item) != null) {
                nr = inc(base, item, 1);
            } else {
                nr = blacken(ins(base, item));
            }
            synchronized (commitLock) {
                if (root == base) {
                    root = nr;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("item");
        while (true) {
            Node<T> base = root;
            Node<T> f = find(base, item);
            if (f == null) return false;
            Node<T> nr;
            if (f.cnt > 1) {
                nr = inc(base, item, -1);
            } else {
                nr = blacken(del(base, item));
            }
            synchronized (commitLock) {
                if (root == base) {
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

    public int distinctSize() { return dist(root); }

    public T get(int index) {
        return getIn(root, index);
    }

    public int rank(T item) {
        if (item == null) throw new NullPointerException("item");
        Node<T> t = root;
        int r = 0;
        while (t != null) {
            int c = order.compare(item, t.item);
            if (c <= 0) {
                t = t.left;
            } else {
                r += tot(t.left) + t.cnt;
                t = t.right;
            }
        }
        return r;
    }

    public Snapshot<T> snapshot() {
        return new SnapshotImpl<T>(root, order);
    }

    private static <T> int countIn(Node<T> t, T item, Order<T> order) {
        while (t != null) {
            int c = order.compare(item, t.item);
            if (c == 0) return t.cnt;
            t = c < 0 ? t.left : t.right;
        }
        return 0;
    }

    private static <T> T getIn(Node<T> t, int index) {
        if (index < 0 || index >= tot(t)) {
            throw new IndexOutOfBoundsException("index " + index);
        }
        while (true) {
            int ls = tot(t.left);
            if (index < ls) {
                t = t.left;
            } else {
                index -= ls;
                if (index < t.cnt) return t.item;
                index -= t.cnt;
                t = t.right;
            }
        }
    }

    private static final class SnapshotImpl<T> implements Snapshot<T> {
        private final Node<T> snapRoot;
        private final Order<T> order;

        SnapshotImpl(Node<T> r, Order<T> o) {
            snapRoot = r;
            order = o;
        }

        public int size() { return tot(snapRoot); }

        public int distinctSize() { return dist(snapRoot); }

        public int count(T item) {
            if (item == null) throw new NullPointerException("item");
            return countIn(snapRoot, item, order);
        }

        public T get(int index) {
            return getIn(snapRoot, index);
        }
    }
}

interface Order<T> {
    int compare(T left, T right);
}

interface Snapshot<T> {
    int size();
    int distinctSize();
    int count(T item);
    T get(int index);
}
