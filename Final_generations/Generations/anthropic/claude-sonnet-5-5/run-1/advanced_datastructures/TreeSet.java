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
        final T value;
        final int size;

        Node(boolean red, Node<T> left, T value, Node<T> right) {
            this.red = red;
            this.left = left;
            this.value = value;
            this.right = right;
            this.size = 1 + (left == null ? 0 : left.size) + (right == null ? 0 : right.size);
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
            return root == null ? 0 : root.size;
        }

        public T get(int index) {
            return nth(root, index);
        }

        public boolean contains(T item) {
            if (item == null) throw new NullPointerException();
            return find(root, item, order);
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) throw new NullPointerException();
        this.order = order;
    }

    // ---------- helpers ----------

    private static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    private static <T> Node<T> mk(boolean red, Node<T> l, T v, Node<T> r) {
        return new Node<T>(red, l, v, r);
    }

    private static <T> Node<T> blacken(Node<T> n) {
        if (n == null || !n.red) return n;
        return mk(false, n.left, n.value, n.right);
    }

    private static <T> Node<T> redden(Node<T> n) {
        if (n == null || n.red) return n;
        return mk(true, n.left, n.value, n.right);
    }

    private static <T> boolean find(Node<T> n, T item, Order<T> order) {
        while (n != null) {
            int c = order.compare(item, n.value);
            if (c == 0) return true;
            n = c < 0 ? n.left : n.right;
        }
        return false;
    }

    private static <T> T nth(Node<T> n, int index) {
        if (index < 0 || n == null || index >= n.size) throw new IndexOutOfBoundsException("index " + index);
        while (true) {
            int ls = n.left == null ? 0 : n.left.size;
            if (index < ls) {
                n = n.left;
            } else if (index == ls) {
                return n.value;
            } else {
                index -= ls + 1;
                n = n.right;
            }
        }
    }

    // Builds a black-rooted node, fixing red-red violations among children.
    private static <T> Node<T> balance(Node<T> l, T v, Node<T> r) {
        if (isRed(l)) {
            if (isRed(l.left)) {
                Node<T> ll = l.left;
                return mk(true, mk(false, ll.left, ll.value, ll.right), l.value, mk(false, l.right, v, r));
            }
            if (isRed(l.right)) {
                Node<T> lr = l.right;
                return mk(true, mk(false, l.left, l.value, lr.left), lr.value, mk(false, lr.right, v, r));
            }
        }
        if (isRed(r)) {
            if (isRed(r.left)) {
                Node<T> rl = r.left;
                return mk(true, mk(false, l, v, rl.left), rl.value, mk(false, rl.right, r.value, r.right));
            }
            if (isRed(r.right)) {
                Node<T> rr = r.right;
                return mk(true, mk(false, l, v, r.left), r.value, mk(false, rr.left, rr.value, rr.right));
            }
        }
        return mk(false, l, v, r);
    }

    // ---------- insertion ----------

    private Node<T> insert(Node<T> root, T item) {
        return blacken(ins(root, item));
    }

    private Node<T> ins(Node<T> t, T x) {
        if (t == null) return mk(true, null, x, null);
        int c = order.compare(x, t.value);
        if (c < 0) {
            Node<T> nl = ins(t.left, x);
            return t.red ? mk(true, nl, t.value, t.right) : balance(nl, t.value, t.right);
        } else if (c > 0) {
            Node<T> nr = ins(t.right, x);
            return t.red ? mk(true, t.left, t.value, nr) : balance(t.left, t.value, nr);
        }
        return t;
    }

    // ---------- deletion (persistent, after Kahrs) ----------

    private Node<T> delete(Node<T> root, T item) {
        return blacken(del(root, item));
    }

    private Node<T> del(Node<T> t, T x) {
        if (t == null) return null;
        int c = order.compare(x, t.value);
        if (c < 0) {
            Node<T> a = t.left;
            if (a != null && !a.red) return balleft(del(a, x), t.value, t.right);
            return mk(true, del(a, x), t.value, t.right);
        } else if (c > 0) {
            Node<T> b = t.right;
            if (b != null && !b.red) return balright(t.left, t.value, del(b, x));
            return mk(true, t.left, t.value, del(b, x));
        }
        return app(t.left, t.right);
    }

    private Node<T> balleft(Node<T> l, T v, Node<T> r) {
        if (isRed(l)) {
            return mk(true, blacken(l), v, r);
        }
        if (r != null && !r.red) {
            return balance(l, v, redden(r));
        }
        // r red, r.left black
        Node<T> rl = r.left;
        return mk(true, mk(false, l, v, rl.left), rl.value,
                balance(rl.right, r.value, redden(r.right)));
    }

    private Node<T> balright(Node<T> l, T v, Node<T> r) {
        if (isRed(r)) {
            return mk(true, l, v, blacken(r));
        }
        if (l != null && !l.red) {
            return balance(redden(l), v, r);
        }
        // l red, l.right black
        Node<T> lr = l.right;
        return mk(true, balance(redden(l.left), l.value, lr.left), lr.value,
                mk(false, lr.right, v, r));
    }

    private Node<T> app(Node<T> a, Node<T> b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a.red && b.red) {
            Node<T> bc = app(a.right, b.left);
            if (bc != null && bc.red) {
                return mk(true, mk(true, a.left, a.value, bc.left), bc.value,
                        mk(true, bc.right, b.value, b.right));
            }
            return mk(true, a.left, a.value, mk(true, bc, b.value, b.right));
        }
        if (!a.red && !b.red) {
            Node<T> bc = app(a.right, b.left);
            if (bc != null && bc.red) {
                return mk(true, mk(false, a.left, a.value, bc.left), bc.value,
                        mk(false, bc.right, b.value, b.right));
            }
            return balleft(a.left, a.value, mk(false, bc, b.value, b.right));
        }
        if (b.red) {
            return mk(true, app(a, b.left), b.value, b.right);
        }
        // a red, b black
        return mk(true, a.left, a.value, app(a.right, b));
    }

    // ---------- public API ----------

    public boolean add(T item) {
        if (item == null) throw new NullPointerException();
        while (true) {
            Node<T> cur = root;
            if (find(cur, item, order)) return false;
            Node<T> nw = insert(cur, item);
            synchronized (commitLock) {
                if (root == cur) {
                    root = nw;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        while (true) {
            Node<T> cur = root;
            if (!find(cur, item, order)) return false;
            Node<T> nw = delete(cur, item);
            synchronized (commitLock) {
                if (root == cur) {
                    root = nw;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        return find(root, item, order);
    }

    public int size() {
        Node<T> r = root;
        return r == null ? 0 : r.size;
    }

    public T get(int index) {
        return nth(root, index);
    }

    public int rank(T item) {
        if (item == null) throw new NullPointerException();
        Node<T> n = root;
        int count = 0;
        while (n != null) {
            int c = order.compare(item, n.value);
            if (c <= 0) {
                n = n.left;
            } else {
                count += (n.left == null ? 0 : n.left.size) + 1;
                n = n.right;
            }
        }
        return count;
    }

    public Snapshot<T> snapshot() {
        return new Snap<T>(root, order);
    }
}
