interface Order<T> {
    int compare(T left, T right);
}

interface Snapshot<T> {
    int size();
    T get(int index);
    boolean contains(T item);
}

@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}


    private static final class Node<T> {
        final boolean red;
        final Node<T> left;
        final Node<T> right;
        final T val;
        final int size;

        Node(boolean red, Node<T> left, Node<T> right, T val) {
            this.red = red;
            this.left = left;
            this.right = right;
            this.val = val;
            this.size = 1 + sz(left) + sz(right);
        }
    }

    private static final class Snap<T> implements Snapshot<T> {
        private final Node<T> root;
        private final Order<T> order;

        Snap(Node<T> root, Order<T> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return sz(root);
        }

        public T get(int index) {
            return nth(root, index);
        }

        public boolean contains(T item) {
            if (item == null) throw new NullPointerException("item");
            return find(root, item, order) != null;
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
    }

    // ---------- static helpers ----------

    private static <T> int sz(Node<T> n) {
        return n == null ? 0 : n.size;
    }

    private static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    private static <T> boolean isBlack(Node<T> n) {
        return n != null && !n.red;
    }

    private static <T> Node<T> red(Node<T> l, T v, Node<T> r) {
        return new Node<T>(true, l, r, v);
    }

    private static <T> Node<T> black(Node<T> l, T v, Node<T> r) {
        return new Node<T>(false, l, r, v);
    }

    private static <T> Node<T> blackened(Node<T> n) {
        if (n == null || !n.red) return n;
        return new Node<T>(false, n.left, n.right, n.val);
    }

    private static <T> Node<T> reddened(Node<T> n) {
        return new Node<T>(true, n.left, n.right, n.val);
    }

    private static <T> Node<T> find(Node<T> t, T x, Order<T> order) {
        while (t != null) {
            int c = order.compare(x, t.val);
            if (c == 0) return t;
            t = c < 0 ? t.left : t.right;
        }
        return null;
    }

    private static <T> T nth(Node<T> t, int index) {
        if (index < 0 || index >= sz(t)) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + sz(t));
        }
        while (true) {
            int ls = sz(t.left);
            if (index < ls) {
                t = t.left;
            } else if (index == ls) {
                return t.val;
            } else {
                index -= ls + 1;
                t = t.right;
            }
        }
    }

    // Okasaki balance for a black node
    private static <T> Node<T> balance(Node<T> l, T v, Node<T> r) {
        if (isRed(l)) {
            if (isRed(l.left)) {
                Node<T> ll = l.left;
                return red(black(ll.left, ll.val, ll.right), l.val, black(l.right, v, r));
            }
            if (isRed(l.right)) {
                Node<T> lr = l.right;
                return red(black(l.left, l.val, lr.left), lr.val, black(lr.right, v, r));
            }
        }
        if (isRed(r)) {
            if (isRed(r.left)) {
                Node<T> rl = r.left;
                return red(black(l, v, rl.left), rl.val, black(rl.right, r.val, r.right));
            }
            if (isRed(r.right)) {
                Node<T> rr = r.right;
                return red(black(l, v, r.left), r.val, black(rr.left, rr.val, rr.right));
            }
        }
        return black(l, v, r);
    }

    private static <T> Node<T> balLeft(Node<T> l, T x, Node<T> r) {
        if (isRed(l)) {
            return red(black(l.left, l.val, l.right), x, r);
        }
        if (isBlack(r)) {
            return balance(l, x, red(r.left, r.val, r.right));
        }
        if (isRed(r) && isBlack(r.left)) {
            Node<T> rl = r.left;
            return red(black(l, x, rl.left), rl.val,
                    balance(rl.right, r.val, reddened(r.right)));
        }
        throw new IllegalStateException("red-black invariant violated");
    }

    private static <T> Node<T> balRight(Node<T> l, T x, Node<T> r) {
        if (isRed(r)) {
            return red(l, x, black(r.left, r.val, r.right));
        }
        if (isBlack(l)) {
            return balance(red(l.left, l.val, l.right), x, r);
        }
        if (isRed(l) && isBlack(l.right)) {
            Node<T> lr = l.right;
            return red(balance(reddened(l.left), l.val, lr.left), lr.val,
                    black(lr.right, x, r));
        }
        throw new IllegalStateException("red-black invariant violated");
    }

    private static <T> Node<T> app(Node<T> a, Node<T> b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.red && b.red) {
            Node<T> m = app(a.right, b.left);
            if (isRed(m)) {
                return red(red(a.left, a.val, m.left), m.val, red(m.right, b.val, b.right));
            }
            return red(a.left, a.val, red(m, b.val, b.right));
        }
        if (!a.red && !b.red) {
            Node<T> m = app(a.right, b.left);
            if (isRed(m)) {
                return red(black(a.left, a.val, m.left), m.val, black(m.right, b.val, b.right));
            }
            return balLeft(a.left, a.val, black(m, b.val, b.right));
        }
        if (b.red) {
            return red(app(a, b.left), b.val, b.right);
        }
        return red(a.left, a.val, app(a.right, b));
    }

    // ---------- persistent insert / delete (instance, need order) ----------

    private Node<T> insert(Node<T> t, T x) {
        if (t == null) return new Node<T>(true, null, null, x);
        int c = order.compare(x, t.val);
        if (c < 0) {
            Node<T> l = insert(t.left, x);
            return t.red ? red(l, t.val, t.right) : balance(l, t.val, t.right);
        } else if (c > 0) {
            Node<T> r = insert(t.right, x);
            return t.red ? red(t.left, t.val, r) : balance(t.left, t.val, r);
        }
        return t;
    }

    private Node<T> delete(Node<T> t, T x) {
        if (t == null) return null;
        int c = order.compare(x, t.val);
        if (c < 0) {
            Node<T> l = delete(t.left, x);
            if (isBlack(t.left)) return balLeft(l, t.val, t.right);
            return red(l, t.val, t.right);
        } else if (c > 0) {
            Node<T> r = delete(t.right, x);
            if (isBlack(t.right)) return balRight(t.left, t.val, r);
            return red(t.left, t.val, r);
        }
        return app(t.left, t.right);
    }

    // ---------- public API ----------

    public boolean add(T item) {
        if (item == null) throw new NullPointerException("item");
        while (true) {
            Node<T> r = root;
            if (find(r, item, order) != null) return false;
            Node<T> n = blackened(insert(r, item));
            synchronized (commitLock) {
                if (root == r) {
                    root = n;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException("item");
        while (true) {
            Node<T> r = root;
            if (find(r, item, order) == null) return false;
            Node<T> n = blackened(delete(r, item));
            synchronized (commitLock) {
                if (root == r) {
                    root = n;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException("item");
        return find(root, item, order) != null;
    }

    public int size() {
        return sz(root);
    }

    public T get(int index) {
        return nth(root, index);
    }

    public int rank(T item) {
        if (item == null) throw new NullPointerException("item");
        Node<T> t = root;
        int count = 0;
        while (t != null) {
            int c = order.compare(item, t.val);
            if (c <= 0) {
                t = t.left;
            } else {
                count += sz(t.left) + 1;
                t = t.right;
            }
        }
        return count;
    }

    public Snapshot<T> snapshot() {
        return new Snap<T>(root, order);
    }
}
