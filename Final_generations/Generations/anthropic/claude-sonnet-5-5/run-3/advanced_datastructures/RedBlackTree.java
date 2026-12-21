import java.lang.reflect.Array;

interface Order<T> {
    int compare(T left, T right);
}

/**
 * Concurrent red-black tree set.
 *
 * Design: the tree is a persistent (path-copying) red-black tree. Each published
 * version (root + size) is immutable and held in a volatile field, so readers
 * (contains, first, last, size, snapshot) are wait-free and never observe a
 * rotation or a partially repaired state. Writers build a new version from the
 * version they observed, with insertion and deletion rebalancing done through
 * rotations and recolorings on copied nodes. They then publish it with a short
 * synchronized compare-and-publish step, and retry if another writer committed
 * first. The tree computation itself runs outside any lock, so no operation
 * holds a collection-wide lock while it does O(log n) work. Operations never
 * block waiting for a condition: first/last on an empty set throw
 * IllegalStateException immediately.
 */
@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}


    private static final class Node {
        final boolean red;
        final Object item;
        final Node left;
        final Node right;

        Node(boolean red, Object item, Node left, Node right) {
            this.red = red;
            this.item = item;
            this.left = left;
            this.right = right;
        }
    }

    private static final class Version {
        final Node root;
        final int size;

        Version(Node root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Version current = new Version(null, 0);

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    // ---------------------------------------------------------------- public API

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Version v = current;
            if (find(v.root, item) != null) {
                return false;
            }
            Node nr = insert(v.root, item);
            Version nv = new Version(blacken(nr), v.size + 1);
            synchronized (commitLock) {
                if (current == v) {
                    current = nv;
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
            Version v = current;
            if (find(v.root, item) == null) {
                return false;
            }
            Node nr = delete(v.root, item);
            Version nv = new Version(blacken(nr), v.size - 1);
            synchronized (commitLock) {
                if (current == v) {
                    current = nv;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return find(current.root, item) != null;
    }

    @SuppressWarnings("unchecked")
    public T first() {
        Node n = current.root;
        if (n == null) {
            throw new IllegalStateException("empty");
        }
        while (n.left != null) {
            n = n.left;
        }
        return (T) n.item;
    }

    @SuppressWarnings("unchecked")
    public T last() {
        Node n = current.root;
        if (n == null) {
            throw new IllegalStateException("empty");
        }
        while (n.right != null) {
            n = n.right;
        }
        return (T) n.item;
    }

    public int size() {
        return current.size;
    }

    public Object[] snapshot() {
        Version v = current;
        Object[] out = new Object[v.size];
        fill(v.root, out, 0);
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private int fill(Node n, Object[] out, int idx) {
        while (n != null) {
            idx = fill(n.left, out, idx);
            out[idx++] = n.item;
            n = n.right;
        }
        return idx;
    }

    @SuppressWarnings("unchecked")
    private int cmp(Object a, Object b) {
        return order.compare((T) a, (T) b);
    }

    private Node find(Node n, Object x) {
        while (n != null) {
            int c = cmp(x, n.item);
            if (c == 0) {
                return n;
            }
            n = c < 0 ? n.left : n.right;
        }
        return null;
    }

    private static boolean isRed(Node n) {
        return n != null && n.red;
    }

    private static boolean isBlack(Node n) {
        return n != null && !n.red;
    }

    private static Node red(Node l, Object x, Node r) {
        return new Node(true, x, l, r);
    }

    private static Node black(Node l, Object x, Node r) {
        return new Node(false, x, l, r);
    }

    private static Node blacken(Node n) {
        if (n == null || !n.red) {
            return n;
        }
        return new Node(false, n.item, n.left, n.right);
    }

    private static Node sub1(Node n) {
        if (!isBlack(n)) {
            throw new AssertionError("red-black invariant violated");
        }
        return new Node(true, n.item, n.left, n.right);
    }

    // Rebuilds a black node (a x b), repairing red-red violations by rotation/recoloring.
    private static Node balance(Node a, Object x, Node b) {
        if (isRed(a) && isRed(b)) {
            return red(black(a.left, a.item, a.right), x, black(b.left, b.item, b.right));
        }
        if (isRed(a) && isRed(a.left)) {
            Node l = a.left;
            return red(black(l.left, l.item, l.right), a.item, black(a.right, x, b));
        }
        if (isRed(a) && isRed(a.right)) {
            Node m = a.right;
            return red(black(a.left, a.item, m.left), m.item, black(m.right, x, b));
        }
        if (isRed(b) && isRed(b.right)) {
            Node r = b.right;
            return red(black(a, x, b.left), b.item, black(r.left, r.item, r.right));
        }
        if (isRed(b) && isRed(b.left)) {
            Node m = b.left;
            return red(black(a, x, m.left), m.item, black(m.right, b.item, b.right));
        }
        return black(a, x, b);
    }

    // ---------------------------------------------------------------- insertion

    private Node insert(Node t, Object x) {
        if (t == null) {
            return red(null, x, null);
        }
        int c = cmp(x, t.item);
        if (c == 0) {
            return t;
        }
        if (c < 0) {
            Node l = insert(t.left, x);
            return t.red ? red(l, t.item, t.right) : balance(l, t.item, t.right);
        } else {
            Node r = insert(t.right, x);
            return t.red ? red(t.left, t.item, r) : balance(t.left, t.item, r);
        }
    }

    // ---------------------------------------------------------------- deletion

    // Precondition: x is present in t.
    private Node delete(Node t, Object x) {
        if (t == null) {
            return null;
        }
        int c = cmp(x, t.item);
        if (c < 0) {
            Node nl = delete(t.left, x);
            if (isBlack(t.left)) {
                return balLeft(nl, t.item, t.right);
            }
            return red(nl, t.item, t.right);
        } else if (c > 0) {
            Node nr = delete(t.right, x);
            if (isBlack(t.right)) {
                return balRight(t.left, t.item, nr);
            }
            return red(t.left, t.item, nr);
        }
        return append(t.left, t.right);
    }

    // The left subtree has lost one unit of black height.
    private static Node balLeft(Node bl, Object x, Node br) {
        if (isRed(bl)) {
            return red(black(bl.left, bl.item, bl.right), x, br);
        }
        if (isBlack(br)) {
            return balance(bl, x, red(br.left, br.item, br.right));
        }
        if (isRed(br) && isBlack(br.left)) {
            Node y = br.left;
            return red(black(bl, x, y.left), y.item,
                    balance(y.right, br.item, sub1(br.right)));
        }
        throw new AssertionError("red-black invariant violated");
    }

    // The right subtree has lost one unit of black height.
    private static Node balRight(Node a, Object x, Node bl) {
        if (isRed(bl)) {
            return red(a, x, black(bl.left, bl.item, bl.right));
        }
        if (isBlack(a)) {
            return balance(red(a.left, a.item, a.right), x, bl);
        }
        if (isRed(a) && isBlack(a.right)) {
            Node y = a.right;
            return red(balance(sub1(a.left), a.item, y.left), y.item,
                    black(y.right, x, bl));
        }
        throw new AssertionError("red-black invariant violated");
    }

    // Merges two subtrees of equal black height where all of a < all of b.
    private static Node append(Node a, Node b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        if (a.red && b.red) {
            Node m = append(a.right, b.left);
            if (isRed(m)) {
                return red(red(a.left, a.item, m.left), m.item,
                        red(m.right, b.item, b.right));
            }
            return red(a.left, a.item, red(m, b.item, b.right));
        }
        if (!a.red && !b.red) {
            Node m = append(a.right, b.left);
            if (isRed(m)) {
                return red(black(a.left, a.item, m.left), m.item,
                        black(m.right, b.item, b.right));
            }
            return balLeft(a.left, a.item, black(m, b.item, b.right));
        }
        if (b.red) {
            return red(append(a, b.left), b.item, b.right);
        }
        return red(a.left, a.item, append(a.right, b));
    }
}
