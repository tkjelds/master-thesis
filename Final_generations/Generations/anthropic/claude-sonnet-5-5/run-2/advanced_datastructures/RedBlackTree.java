@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}


    public interface Order<T> {
        int compare(T left, T right);
    }

    // Immutable node: published trees are never modified, so readers never see rotations.
    private static final class Node<T> {
        final boolean red;
        final Node<T> left;
        final T item;
        final Node<T> right;

        Node(boolean red, Node<T> left, T item, Node<T> right) {
            this.red = red;
            this.left = left;
            this.item = item;
            this.right = right;
        }
    }

    // Immutable published state: root plus exact size.
    private static final class Version<T> {
        final Node<T> root;
        final int size;

        Version(Node<T> root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Version<T> version = new Version<T>(null, 0);

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    // ---------- node helpers ----------

    private static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    private static <T> boolean isBlack(Node<T> n) {
        return n != null && !n.red;
    }

    private static <T> Node<T> mk(boolean red, Node<T> l, T x, Node<T> r) {
        return new Node<T>(red, l, x, r);
    }

    private static <T> Node<T> blacken(Node<T> n) {
        if (n == null || !n.red) {
            return n;
        }
        return mk(false, n.left, n.item, n.right);
    }

    private static <T> Node<T> redden(Node<T> n) {
        return mk(true, n.left, n.item, n.right);
    }

    // Okasaki-style balance of a black node.
    private static <T> Node<T> balance(Node<T> l, T x, Node<T> r) {
        if (isRed(l)) {
            if (isRed(l.left)) {
                Node<T> ll = l.left;
                return mk(true, mk(false, ll.left, ll.item, ll.right), l.item,
                        mk(false, l.right, x, r));
            }
            if (isRed(l.right)) {
                Node<T> lr = l.right;
                return mk(true, mk(false, l.left, l.item, lr.left), lr.item,
                        mk(false, lr.right, x, r));
            }
        }
        if (isRed(r)) {
            if (isRed(r.left)) {
                Node<T> rl = r.left;
                return mk(true, mk(false, l, x, rl.left), rl.item,
                        mk(false, rl.right, r.item, r.right));
            }
            if (isRed(r.right)) {
                Node<T> rr = r.right;
                return mk(true, mk(false, l, x, r.left), r.item,
                        mk(false, rr.left, rr.item, rr.right));
            }
        }
        return mk(false, l, x, r);
    }

    // ---------- insertion ----------

    private Node<T> ins(Node<T> t, T x) {
        if (t == null) {
            return mk(true, null, x, null);
        }
        int c = order.compare(x, t.item);
        if (c < 0) {
            Node<T> nl = ins(t.left, x);
            return t.red ? mk(true, nl, t.item, t.right) : balance(nl, t.item, t.right);
        } else {
            Node<T> nr = ins(t.right, x);
            return t.red ? mk(true, t.left, t.item, nr) : balance(t.left, t.item, nr);
        }
    }

    // ---------- deletion (path copying, Kahrs-style) ----------

    private Node<T> del(Node<T> t, T x) {
        if (t == null) {
            return null;
        }
        int c = order.compare(x, t.item);
        if (c < 0) {
            if (isBlack(t.left)) {
                return balleft(del(t.left, x), t.item, t.right);
            }
            return mk(true, del(t.left, x), t.item, t.right);
        } else if (c > 0) {
            if (isBlack(t.right)) {
                return balright(t.left, t.item, del(t.right, x));
            }
            return mk(true, t.left, t.item, del(t.right, x));
        } else {
            return app(t.left, t.right);
        }
    }

    private static <T> Node<T> balleft(Node<T> bl, T x, Node<T> br) {
        if (isRed(bl)) {
            return mk(true, blacken(bl), x, br);
        }
        if (isBlack(br)) {
            return balance(bl, x, redden(br));
        }
        if (isRed(br) && isBlack(br.left)) {
            Node<T> m = br.left;
            return mk(true, mk(false, bl, x, m.left), m.item,
                    balance(m.right, br.item, redden(br.right)));
        }
        throw new IllegalStateException("red-black invariant violated");
    }

    private static <T> Node<T> balright(Node<T> a, T x, Node<T> bl) {
        if (isRed(bl)) {
            return mk(true, a, x, blacken(bl));
        }
        if (isBlack(a)) {
            return balance(redden(a), x, bl);
        }
        if (isRed(a) && isBlack(a.right)) {
            Node<T> m = a.right;
            return mk(true, balance(redden(a.left), a.item, m.left), m.item,
                    mk(false, m.right, x, bl));
        }
        throw new IllegalStateException("red-black invariant violated");
    }

    private static <T> Node<T> app(Node<T> a, Node<T> b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        if (a.red && b.red) {
            Node<T> bc = app(a.right, b.left);
            if (isRed(bc)) {
                return mk(true, mk(true, a.left, a.item, bc.left), bc.item,
                        mk(true, bc.right, b.item, b.right));
            }
            return mk(true, a.left, a.item, mk(true, bc, b.item, b.right));
        }
        if (!a.red && !b.red) {
            Node<T> bc = app(a.right, b.left);
            if (isRed(bc)) {
                return mk(true, mk(false, a.left, a.item, bc.left), bc.item,
                        mk(false, bc.right, b.item, b.right));
            }
            return balleft(a.left, a.item, mk(false, bc, b.item, b.right));
        }
        if (b.red) {
            return mk(true, app(a, b.left), b.item, b.right);
        }
        return mk(true, a.left, a.item, app(a.right, b));
    }

    // ---------- queries ----------

    private boolean containsIn(Node<T> t, T x) {
        while (t != null) {
            int c = order.compare(x, t.item);
            if (c == 0) {
                return true;
            }
            t = c < 0 ? t.left : t.right;
        }
        return false;
    }

    // ---------- public operations ----------

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Version<T> base = version;
            if (containsIn(base.root, item)) {
                return false;
            }
            Node<T> nr = blacken(ins(base.root, item));
            Version<T> nv = new Version<T>(nr, base.size + 1);
            synchronized (commitLock) {
                if (version == base) {
                    version = nv;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Version<T> base = version;
            if (!containsIn(base.root, item)) {
                return false;
            }
            Node<T> nr = blacken(del(base.root, item));
            Version<T> nv = new Version<T>(nr, base.size - 1);
            synchronized (commitLock) {
                if (version == base) {
                    version = nv;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return containsIn(version.root, item);
    }

    public T first() {
        Node<T> n = version.root;
        if (n == null) {
            throw new IllegalStateException("empty");
        }
        while (n.left != null) {
            n = n.left;
        }
        return n.item;
    }

    public T last() {
        Node<T> n = version.root;
        if (n == null) {
            throw new IllegalStateException("empty");
        }
        while (n.right != null) {
            n = n.right;
        }
        return n.item;
    }

    public int size() {
        return version.size;
    }

    public Object[] snapshot() {
        Version<T> v = version;
        Object[] out = new Object[v.size];
        fill(v.root, out, 0);
        return out;
    }

    private static <T> int fill(Node<T> t, Object[] out, int idx) {
        while (t != null) {
            idx = fill(t.left, out, idx);
            out[idx++] = t.item;
            t = t.right;
        }
        return idx;
    }
}
