import java.lang.*;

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
        final T item;
        final Node<T> left;
        final Node<T> right;
        final boolean red;
        final int size;

        Node(T item, Node<T> left, Node<T> right, boolean red) {
            this.item = item;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = 1 + (left == null ? 0 : left.size) + (right == null ? 0 : right.size);
        }
    }

    private final Order<T> order;
    private volatile Node<T> root;
    private final Object commitLock = new Object();

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    // ---------- persistent helpers ----------

    private static <T> boolean isRed(Node<T> n) {
        return n != null && n.red;
    }

    private static <T> int sz(Node<T> n) {
        return n == null ? 0 : n.size;
    }

    private static <T> Node<T> withLeft(Node<T> h, Node<T> l) {
        return new Node<T>(h.item, l, h.right, h.red);
    }

    private static <T> Node<T> withRight(Node<T> h, Node<T> r) {
        return new Node<T>(h.item, h.left, r, h.red);
    }

    private static <T> Node<T> withColor(Node<T> h, boolean red) {
        if (h.red == red) {
            return h;
        }
        return new Node<T>(h.item, h.left, h.right, red);
    }

    private static <T> Node<T> rotateLeft(Node<T> h) {
        Node<T> x = h.right;
        Node<T> nh = new Node<T>(h.item, h.left, x.left, true);
        return new Node<T>(x.item, nh, x.right, h.red);
    }

    private static <T> Node<T> rotateRight(Node<T> h) {
        Node<T> x = h.left;
        Node<T> nh = new Node<T>(h.item, x.right, h.right, true);
        return new Node<T>(x.item, x.left, nh, h.red);
    }

    private static <T> Node<T> flip(Node<T> h) {
        Node<T> l = withColor(h.left, !h.left.red);
        Node<T> r = withColor(h.right, !h.right.red);
        return new Node<T>(h.item, l, r, !h.red);
    }

    private static <T> Node<T> fixUp(Node<T> h) {
        if (isRed(h.right) && !isRed(h.left)) {
            h = rotateLeft(h);
        }
        if (isRed(h.left) && isRed(h.left.left)) {
            h = rotateRight(h);
        }
        if (isRed(h.left) && isRed(h.right)) {
            h = flip(h);
        }
        return h;
    }

    private static <T> Node<T> moveRedLeft(Node<T> h) {
        h = flip(h);
        if (isRed(h.right.left)) {
            h = withRight(h, rotateRight(h.right));
            h = rotateLeft(h);
            h = flip(h);
        }
        return h;
    }

    private static <T> Node<T> moveRedRight(Node<T> h) {
        h = flip(h);
        if (isRed(h.left.left)) {
            h = rotateRight(h);
            h = flip(h);
        }
        return h;
    }

    private Node<T> insert(Node<T> h, T item) {
        if (h == null) {
            return new Node<T>(item, null, null, true);
        }
        int c = order.compare(item, h.item);
        if (c < 0) {
            h = withLeft(h, insert(h.left, item));
        } else if (c > 0) {
            h = withRight(h, insert(h.right, item));
        } else {
            return h;
        }
        return fixUp(h);
    }

    private Node<T> deleteMin(Node<T> h) {
        if (h.left == null) {
            return null;
        }
        if (!isRed(h.left) && !isRed(h.left.left)) {
            h = moveRedLeft(h);
        }
        h = withLeft(h, deleteMin(h.left));
        return fixUp(h);
    }

    // precondition: key present in subtree
    private Node<T> delete(Node<T> h, T key) {
        if (order.compare(key, h.item) < 0) {
            if (!isRed(h.left) && !isRed(h.left.left)) {
                h = moveRedLeft(h);
            }
            h = withLeft(h, delete(h.left, key));
        } else {
            if (isRed(h.left)) {
                h = rotateRight(h);
            }
            if (order.compare(key, h.item) == 0 && h.right == null) {
                return null;
            }
            if (!isRed(h.right) && !isRed(h.right.left)) {
                h = moveRedRight(h);
            }
            if (order.compare(key, h.item) == 0) {
                Node<T> m = h.right;
                while (m.left != null) {
                    m = m.left;
                }
                h = new Node<T>(m.item, h.left, deleteMin(h.right), h.red);
            } else {
                h = withRight(h, delete(h.right, key));
            }
        }
        return fixUp(h);
    }

    private static <T> boolean find(Order<T> order, Node<T> n, T item) {
        while (n != null) {
            int c = order.compare(item, n.item);
            if (c == 0) {
                return true;
            }
            n = c < 0 ? n.left : n.right;
        }
        return false;
    }

    private static <T> T at(Node<T> n, int index) {
        if (index < 0 || index >= sz(n)) {
            throw new IndexOutOfBoundsException("Index: " + index + ", Size: " + sz(n));
        }
        while (true) {
            int ls = sz(n.left);
            if (index < ls) {
                n = n.left;
            } else if (index == ls) {
                return n.item;
            } else {
                index -= ls + 1;
                n = n.right;
            }
        }
    }

    private boolean commit(Node<T> expected, Node<T> updated) {
        synchronized (commitLock) {
            if (root == expected) {
                root = updated;
                return true;
            }
            return false;
        }
    }

    // ---------- public API ----------

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Node<T> cur = root;
            if (find(order, cur, item)) {
                return false;
            }
            Node<T> nr = insert(cur, item);
            nr = withColor(nr, false);
            if (commit(cur, nr)) {
                return true;
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Node<T> cur = root;
            if (!find(order, cur, item)) {
                return false;
            }
            Node<T> r = cur;
            if (!isRed(r.left) && !isRed(r.right)) {
                r = withColor(r, true);
            }
            Node<T> nr = delete(r, item);
            if (nr != null) {
                nr = withColor(nr, false);
            }
            if (commit(cur, nr)) {
                return true;
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        return find(order, root, item);
    }

    public int size() {
        return sz(root);
    }

    public T get(int index) {
        return at(root, index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Node<T> n = root;
        int count = 0;
        while (n != null) {
            int c = order.compare(item, n.item);
            if (c <= 0) {
                n = n.left;
            } else {
                count += sz(n.left) + 1;
                n = n.right;
            }
        }
        return count;
    }

    public Snapshot<T> snapshot() {
        return new SnapshotImpl<T>(order, root);
    }

    private static final class SnapshotImpl<T> implements Snapshot<T> {
        private final Order<T> order;
        private final Node<T> snapRoot;

        SnapshotImpl(Order<T> order, Node<T> snapRoot) {
            this.order = order;
            this.snapRoot = snapRoot;
        }

        public int size() {
            return sz(snapRoot);
        }

        public T get(int index) {
            return at(snapRoot, index);
        }

        public boolean contains(T item) {
            if (item == null) {
                throw new NullPointerException("item");
            }
            return find(order, snapRoot, item);
        }
    }
}
