interface Order<T> {
    int compare(T left, T right);
}

@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    static final class Node<E> {
        final E item;
        final int count;
        final int total;
        final boolean red;
        final Node<E> left;
        final Node<E> right;

        Node(E item, int count, boolean red, Node<E> left, Node<E> right) {
            this.item = item;
            this.count = count;
            this.red = red;
            this.left = left;
            this.right = right;
            this.total = count + total(left) + total(right);
        }
    }

    private static final class State<E> {
        final Node<E> root;
        final int distinct;

        State(Node<E> root, int distinct) {
            this.root = root;
            this.distinct = distinct;
        }
    }

    // Readers capture one immutable state without locking; writers publish under
    // the monitor. Empty removal returns false, and a full bag rejects add.
    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile State<T> state = new State<T>(null, 0);

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public void add(T item) {
        requireItem(item);
        synchronized (writeLock) {
            State<T> old = state;
            if (total(old.root) == 0x7fffffff) {
                throw new IllegalStateException("TreeBag size overflow");
            }
            Node<T> existing = find(old.root, order, item);
            Node<T> root;
            int distinct = old.distinct;
            if (existing == null) {
                root = insert(old.root, item, order);
                root = color(root, BLACK);
                distinct++;
            } else {
                root = changeCount(old.root, item, order, 1);
            }
            state = new State<T>(root, distinct);
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writeLock) {
            State<T> old = state;
            Node<T> existing = find(old.root, order, item);
            if (existing == null) {
                return false;
            }
            Node<T> root;
            int distinct = old.distinct;
            if (existing.count > 1) {
                root = changeCount(old.root, item, order, -1);
            } else {
                root = old.root;
                if (!isRed(root.left) && !isRed(root.right)) {
                    root = color(root, RED);
                }
                root = delete(root, item, order);
                if (root != null) {
                    root = color(root, BLACK);
                }
                distinct--;
            }
            state = new State<T>(root, distinct);
            return true;
        }
    }

    public int count(T item) {
        requireItem(item);
        State<T> current = state;
        return countIn(current.root, order, item);
    }

    public int size() {
        State<T> current = state;
        return total(current.root);
    }

    public int distinctSize() {
        State<T> current = state;
        return current.distinct;
    }

    public T get(int index) {
        State<T> current = state;
        return select(current.root, index);
    }

    public int rank(T item) {
        requireItem(item);
        State<T> current = state;
        Node<T> node = current.root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison <= 0) {
                node = node.left;
            } else {
                result += total(node.left) + node.count;
                node = node.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        State<T> current = state;
        return new Snapshot<T>(current.root, current.distinct, order);
    }

    static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    static int total(Node<?> node) {
        return node == null ? 0 : node.total;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> find(Node<E> node, Order<E> order, E item) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    static <E> int countIn(Node<E> root, Order<E> order, E item) {
        Node<E> node = find(root, order, item);
        return node == null ? 0 : node.count;
    }

    static <E> E select(Node<E> root, int index) {
        if (index < 0 || index >= total(root)) {
            throw new IndexOutOfBoundsException();
        }
        Node<E> node = root;
        while (true) {
            int left = total(node.left);
            if (index < left) {
                node = node.left;
            } else if (index - left < node.count) {
                return node.item;
            } else {
                index -= left + node.count;
                node = node.right;
            }
        }
    }

    private static <E> Node<E> color(Node<E> node, boolean red) {
        return new Node<E>(node.item, node.count, red, node.left, node.right);
    }

    private static <E> Node<E> withLeft(Node<E> node, Node<E> left) {
        return new Node<E>(node.item, node.count, node.red, left, node.right);
    }

    private static <E> Node<E> withRight(Node<E> node, Node<E> right) {
        return new Node<E>(node.item, node.count, node.red, node.left, right);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> left = new Node<E>(node.item, node.count, RED, node.left, right.left);
        return new Node<E>(right.item, right.count, node.red, left, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> right = new Node<E>(node.item, node.count, RED, left.right, node.right);
        return new Node<E>(left.item, left.count, node.red, left.left, right);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        return new Node<E>(node.item, node.count, !node.red,
                color(node.left, !node.left.red), color(node.right, !node.right.red));
    }

    private static <E> Node<E> insert(Node<E> node, E item, Order<E> order) {
        if (node == null) {
            return new Node<E>(item, 1, RED, null, null);
        }
        if (order.compare(item, node.item) < 0) {
            node = withLeft(node, insert(node.left, item, order));
        } else {
            node = withRight(node, insert(node.right, item, order));
        }
        if (isRed(node.right) && !isRed(node.left)) {
            node = rotateLeft(node);
        }
        if (isRed(node.left) && isRed(node.left.left)) {
            node = rotateRight(node);
        }
        if (isRed(node.left) && isRed(node.right)) {
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> changeCount(Node<E> node, E item, Order<E> order, int delta) {
        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            return withLeft(node, changeCount(node.left, item, order, delta));
        }
        if (comparison > 0) {
            return withRight(node, changeCount(node.right, item, order, delta));
        }
        return new Node<E>(node.item, node.count + delta, node.red, node.left, node.right);
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (isRed(node.right.left)) {
            node = withRight(node, rotateRight(node.right));
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        node = flipColors(node);
        if (isRed(node.left.left)) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> balance(Node<E> node) {
        if (isRed(node.right)) {
            node = rotateLeft(node);
        }
        if (isRed(node.left) && isRed(node.left.left)) {
            node = rotateRight(node);
        }
        if (isRed(node.left) && isRed(node.right)) {
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> deleteMin(Node<E> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = withLeft(node, deleteMin(node.left));
        return balance(node);
    }

    private static <E> Node<E> delete(Node<E> node, E item, Order<E> order) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = withLeft(node, delete(node.left, item, order));
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            if (order.compare(item, node.item) == 0 && node.right == null) {
                return null;
            }
            if (!isRed(node.right) && !isRed(node.right.left)) {
                node = moveRedRight(node);
            }
            if (order.compare(item, node.item) == 0) {
                Node<E> successor = node.right;
                while (successor.left != null) {
                    successor = successor.left;
                }
                node = new Node<E>(successor.item, successor.count, node.red,
                        node.left, deleteMin(node.right));
            } else {
                node = withRight(node, delete(node.right, item, order));
            }
        }
        return balance(node);
    }
}

@Snapshot.ThreadSafe
final class Snapshot<T> {
    @interface ThreadSafe {}

    private final TreeBag.Node<T> root;
    private final int distinct;
    private final Order<T> order;

    Snapshot(TreeBag.Node<T> root, int distinct, Order<T> order) {
        this.root = root;
        this.distinct = distinct;
        this.order = order;
    }

    public int size() {
        return TreeBag.total(root);
    }

    public int distinctSize() {
        return distinct;
    }

    public int count(T item) {
        TreeBag.requireItem(item);
        return TreeBag.countIn(root, order, item);
    }

    public T get(int index) {
        return TreeBag.select(root, index);
    }
}
