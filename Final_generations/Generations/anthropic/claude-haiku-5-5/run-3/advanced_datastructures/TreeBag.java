@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}


    public interface Order<T> {
        int compare(T left, T right);
    }

    private static final class Node<E> {
        final E key;
        final int count;
        final boolean red;
        final Node<E> left;
        final Node<E> right;
        final int total;
        final int distinct;

        Node(boolean red, Node<E> left, E key, int count, Node<E> right) {
            this.red = red;
            this.left = left;
            this.key = key;
            this.count = count;
            this.right = right;
            this.total = sizeOf(left) + count + sizeOf(right);
            this.distinct = distinctOf(left) + 1 + distinctOf(right);
        }
    }

    private static final class Shrunk<E> {
        final Node<E> node;
        final boolean shrunk;

        Shrunk(Node<E> node, boolean shrunk) {
            this.node = node;
            this.shrunk = shrunk;
        }
    }

    public static final class Snapshot<E> {
        private final Order<E> order;
        private final Node<E> root;

        private Snapshot(Order<E> order, Node<E> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return sizeOf(root);
        }

        public int distinctSize() {
            return distinctOf(root);
        }

        public int count(E item) {
            if (item == null) {
                throw new NullPointerException("item");
            }
            return countIn(order, root, item);
        }

        public E get(int index) {
            return select(root, index);
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Node<T> root;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public void add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Node<T> r = root;
            if (sizeOf(r) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size would overflow int");
            }
            Node<T> nr = blacken(insert(order, r, item));
            synchronized (commitLock) {
                if (root == r) {
                    root = nr;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        while (true) {
            Node<T> r = root;
            if (countIn(order, r, item) == 0) {
                return false;
            }
            Node<T> nr = blacken(removeOne(order, r, item).node);
            synchronized (commitLock) {
                if (root == r) {
                    root = nr;
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Node<T> r = root;
        return countIn(order, r, item);
    }

    public int size() {
        return sizeOf(root);
    }

    public int distinctSize() {
        return distinctOf(root);
    }

    public T get(int index) {
        Node<T> r = root;
        return select(r, index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        Node<T> r = root;
        return rankIn(order, r, item);
    }

    public Snapshot<T> snapshot() {
        Node<T> r = root;
        return new Snapshot<T>(order, r);
    }

    // ----- helpers -----

    private static <E> int sizeOf(Node<E> n) {
        return n == null ? 0 : n.total;
    }

    private static <E> int distinctOf(Node<E> n) {
        return n == null ? 0 : n.distinct;
    }

    private static <E> boolean isRed(Node<E> n) {
        return n != null && n.red;
    }

    private static <E> Node<E> blacken(Node<E> n) {
        if (n == null || !n.red) {
            return n;
        }
        return new Node<E>(false, n.left, n.key, n.count, n.right);
    }

    private static <E> int countIn(Order<E> order, Node<E> n, E item) {
        while (n != null) {
            int c = order.compare(item, n.key);
            if (c == 0) {
                return n.count;
            }
            n = c < 0 ? n.left : n.right;
        }
        return 0;
    }

    private static <E> int rankIn(Order<E> order, Node<E> n, E item) {
        int acc = 0;
        while (n != null) {
            int c = order.compare(item, n.key);
            if (c == 0) {
                return acc + sizeOf(n.left);
            }
            if (c < 0) {
                n = n.left;
            } else {
                acc += sizeOf(n.left) + n.count;
                n = n.right;
            }
        }
        return acc;
    }

    private static <E> E select(Node<E> n, int index) {
        if (index < 0 || index >= sizeOf(n)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        int idx = index;
        while (true) {
            int ls = sizeOf(n.left);
            if (idx < ls) {
                n = n.left;
            } else if (idx < ls + n.count) {
                return n.key;
            } else {
                idx -= ls + n.count;
                n = n.right;
            }
        }
    }

    // ----- insertion (persistent, path copying) -----

    private static <E> Node<E> insert(Order<E> order, Node<E> n, E item) {
        if (n == null) {
            return new Node<E>(true, null, item, 1, null);
        }
        int c = order.compare(item, n.key);
        if (c < 0) {
            return balance(n.red, insert(order, n.left, item), n.key, n.count, n.right);
        }
        if (c > 0) {
            return balance(n.red, n.left, n.key, n.count, insert(order, n.right, item));
        }
        return new Node<E>(n.red, n.left, n.key, n.count + 1, n.right);
    }

    private static <E> Node<E> balance(boolean red, Node<E> l, E k, int c, Node<E> r) {
        if (red) {
            return new Node<E>(true, l, k, c, r);
        }
        if (isRed(l) && isRed(l.left)) {
            return new Node<E>(true, blacken(l.left), l.key, l.count,
                    new Node<E>(false, l.right, k, c, r));
        }
        if (isRed(l) && isRed(l.right)) {
            Node<E> lr = l.right;
            return new Node<E>(true,
                    new Node<E>(false, l.left, l.key, l.count, lr.left),
                    lr.key, lr.count,
                    new Node<E>(false, lr.right, k, c, r));
        }
        if (isRed(r) && isRed(r.left)) {
            Node<E> rl = r.left;
            return new Node<E>(true,
                    new Node<E>(false, l, k, c, rl.left),
                    rl.key, rl.count,
                    new Node<E>(false, rl.right, r.key, r.count, r.right));
        }
        if (isRed(r) && isRed(r.right)) {
            return new Node<E>(true,
                    new Node<E>(false, l, k, c, r.left),
                    r.key, r.count, blacken(r.right));
        }
        return new Node<E>(false, l, k, c, r);
    }

    // ----- deletion (persistent, path copying) -----

    // Precondition: item is present in n's subtree.
    private static <E> Shrunk<E> removeOne(Order<E> order, Node<E> n, E item) {
        int c = order.compare(item, n.key);
        if (c < 0) {
            Shrunk<E> s = removeOne(order, n.left, item);
            if (!s.shrunk) {
                return new Shrunk<E>(new Node<E>(n.red, s.node, n.key, n.count, n.right), false);
            }
            return fixLeft(n.red, s.node, n.key, n.count, n.right);
        }
        if (c > 0) {
            Shrunk<E> s = removeOne(order, n.right, item);
            if (!s.shrunk) {
                return new Shrunk<E>(new Node<E>(n.red, n.left, n.key, n.count, s.node), false);
            }
            return fixRight(n.red, n.left, n.key, n.count, s.node);
        }
        if (n.count > 1) {
            return new Shrunk<E>(new Node<E>(n.red, n.left, n.key, n.count - 1, n.right), false);
        }
        return removeNode(n);
    }

    // Removes the whole node n (its count is 1 or it is being relocated).
    private static <E> Shrunk<E> removeNode(Node<E> n) {
        if (n.left == null || n.right == null) {
            return removeSimple(n);
        }
        Node<E> min = minNode(n.right);
        Shrunk<E> s = removeMin(n.right);
        if (!s.shrunk) {
            return new Shrunk<E>(new Node<E>(n.red, n.left, min.key, min.count, s.node), false);
        }
        return fixRight(n.red, n.left, min.key, min.count, s.node);
    }

    // Removes node n structurally when it has at most one child.
    private static <E> Shrunk<E> removeSimple(Node<E> n) {
        Node<E> child = n.left != null ? n.left : n.right;
        if (child == null) {
            return new Shrunk<E>(null, !n.red);
        }
        return new Shrunk<E>(blacken(child), false);
    }

    private static <E> Shrunk<E> removeMin(Node<E> n) {
        if (n.left == null) {
            return removeSimple(n);
        }
        Shrunk<E> s = removeMin(n.left);
        if (!s.shrunk) {
            return new Shrunk<E>(new Node<E>(n.red, s.node, n.key, n.count, n.right), false);
        }
        return fixLeft(n.red, s.node, n.key, n.count, n.right);
    }

    private static <E> Node<E> minNode(Node<E> n) {
        while (n.left != null) {
            n = n.left;
        }
        return n;
    }

    // Left subtree l has black height one less than r (shrunk). r is non-null.
    private static <E> Shrunk<E> fixLeft(boolean red, Node<E> l, E k, int c, Node<E> r) {
        if (isRed(l)) {
            return new Shrunk<E>(new Node<E>(red, blacken(l), k, c, r), false);
        }
        if (isRed(r)) {
            Shrunk<E> s = fixLeft(true, l, k, c, r.left);
            return new Shrunk<E>(new Node<E>(false, s.node, r.key, r.count, r.right), false);
        }
        Node<E> rl = r.left;
        Node<E> rr = r.right;
        if (isRed(rr)) {
            Node<E> p = new Node<E>(false, l, k, c, rl);
            return new Shrunk<E>(new Node<E>(red, p, r.key, r.count, blacken(rr)), false);
        }
        if (isRed(rl)) {
            Node<E> newRight = new Node<E>(true, rl.right, r.key, r.count, rr);
            Node<E> s = new Node<E>(false, rl.left, rl.key, rl.count, newRight);
            Node<E> p = new Node<E>(false, l, k, c, s.left);
            return new Shrunk<E>(new Node<E>(red, p, s.key, s.count, blacken(s.right)), false);
        }
        Node<E> newR = new Node<E>(true, rl, r.key, r.count, rr);
        return new Shrunk<E>(new Node<E>(false, l, k, c, newR), !red);
    }

    // Right subtree r has black height one less than l (shrunk). l is non-null.
    private static <E> Shrunk<E> fixRight(boolean red, Node<E> l, E k, int c, Node<E> r) {
        if (isRed(r)) {
            return new Shrunk<E>(new Node<E>(red, l, k, c, blacken(r)), false);
        }
        if (isRed(l)) {
            Shrunk<E> s = fixRight(true, l.right, k, c, r);
            return new Shrunk<E>(new Node<E>(false, l.left, l.key, l.count, s.node), false);
        }
        Node<E> ll = l.left;
        Node<E> lr = l.right;
        if (isRed(ll)) {
            Node<E> p = new Node<E>(false, lr, k, c, r);
            return new Shrunk<E>(new Node<E>(red, blacken(ll), l.key, l.count, p), false);
        }
        if (isRed(lr)) {
            Node<E> newLeft = new Node<E>(true, ll, l.key, l.count, lr.left);
            Node<E> s = new Node<E>(false, newLeft, lr.key, lr.count, lr.right);
            Node<E> p = new Node<E>(false, s.right, k, c, r);
            return new Shrunk<E>(new Node<E>(red, blacken(s.left), s.key, s.count, p), false);
        }
        Node<E> newL = new Node<E>(true, ll, l.key, l.count, lr);
        return new Shrunk<E>(new Node<E>(false, newL, k, c, r), !red);
    }
}
