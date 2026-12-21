@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    private static final class Node<T> {
        final T key;
        final int count;
        final Node<T> left;
        final Node<T> right;
        final boolean red;
        final int total;
        final int distinct;

        Node(T key, int count, Node<T> left, Node<T> right, boolean red) {
            this.key = key;
            this.count = count;
            this.left = left;
            this.right = right;
            this.red = red;
            this.total = total(left) + count + total(right);
            this.distinct = distinct(left) + 1 + distinct(right);
        }
    }

    private static final class State<T> {
        final Node<T> root;
        final int size;
        final int distinctSize;

        State(Node<T> root) {
            this.root = root;
            this.size = total(root);
            this.distinctSize = distinct(root);
        }
    }

    private final Order<T> order;
    private final Object commitMonitor = new Object();
    private volatile State<T> state;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.state = new State<T>(null);
    }

    public void add(T item) {
        requireNonNull(item);

        for (;;) {
            State<T> before = state;
            if (before.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size would overflow");
            }

            Node<T> root = insert(before.root, item);
            if (root.red) {
                root = recolor(root, false);
            }
            State<T> after = new State<T>(root);

            synchronized (commitMonitor) {
                if (state == before) {
                    state = after;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);

        for (;;) {
            State<T> before = state;
            Node<T> found = find(before.root, item);
            if (found == null) {
                return false;
            }

            Node<T> root;
            if (found.count > 1) {
                root = decrement(before.root, item);
            } else {
                root = before.root;
                if (!isRed(root.left) && !isRed(root.right)) {
                    root = recolor(root, true);
                }
                root = delete(root, item);
                if (root != null && root.red) {
                    root = recolor(root, false);
                }
            }

            State<T> after = new State<T>(root);
            synchronized (commitMonitor) {
                if (state == before) {
                    state = after;
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        requireNonNull(item);
        State<T> current = state;
        Node<T> node = find(current.root, item);
        return node == null ? 0 : node.count;
    }

    public int size() {
        return state.size;
    }

    public int distinctSize() {
        return state.distinctSize;
    }

    public T get(int index) {
        State<T> current = state;
        if (index < 0 || index >= current.size) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<T> node = current.root;
        int remaining = index;
        while (node != null) {
            int leftTotal = total(node.left);
            if (remaining < leftTotal) {
                node = node.left;
            } else if (remaining < leftTotal + node.count) {
                return node.key;
            } else {
                remaining -= leftTotal + node.count;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException("index: " + index);
    }

    public int rank(T item) {
        requireNonNull(item);
        State<T> current = state;
        int result = 0;
        Node<T> node = current.root;

        while (node != null) {
            int comparison = order.compare(item, node.key);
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
        return new Snapshot<T>(order, current);
    }

    public static final class Snapshot<T> {
        private final Order<T> order;
        private final Node<T> root;
        private final int size;
        private final int distinctSize;

        private Snapshot(Order<T> order, State<T> state) {
            this.order = order;
            this.root = state.root;
            this.size = state.size;
            this.distinctSize = state.distinctSize;
        }

        public int size() {
            return size;
        }

        public int distinctSize() {
            return distinctSize;
        }

        public int count(T item) {
            requireNonNull(item);
            Node<T> node = find(root, item, order);
            return node == null ? 0 : node.count;
        }

        public T get(int index) {
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index: " + index);
            }

            Node<T> node = root;
            int remaining = index;
            while (node != null) {
                int leftTotal = total(node.left);
                if (remaining < leftTotal) {
                    node = node.left;
                } else if (remaining < leftTotal + node.count) {
                    return node.key;
                } else {
                    remaining -= leftTotal + node.count;
                    node = node.right;
                }
            }
            throw new IndexOutOfBoundsException("index: " + index);
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException("item");
        }
    }

    private static int total(Node<?> node) {
        return node == null ? 0 : node.total;
    }

    private static int distinct(Node<?> node) {
        return node == null ? 0 : node.distinct;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private Node<T> find(Node<T> root, T item) {
        return find(root, item, order);
    }

    private static <T> Node<T> find(Node<T> root, T item, Order<T> order) {
        Node<T> node = root;
        while (node != null) {
            int comparison = order.compare(item, node.key);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, 1, null, null, true);
        }

        int comparison = order.compare(item, node.key);
        if (comparison < 0) {
            node = new Node<T>(node.key, node.count, insert(node.left, item),
                    node.right, node.red);
        } else if (comparison > 0) {
            node = new Node<T>(node.key, node.count, node.left,
                    insert(node.right, item), node.red);
        } else {
            node = new Node<T>(node.key, node.count + 1, node.left,
                    node.right, node.red);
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

    private Node<T> decrement(Node<T> node, T item) {
        int comparison = order.compare(item, node.key);
        if (comparison < 0) {
            return new Node<T>(node.key, node.count,
                    decrement(node.left, item), node.right, node.red);
        }
        if (comparison > 0) {
            return new Node<T>(node.key, node.count, node.left,
                    decrement(node.right, item), node.red);
        }
        return new Node<T>(node.key, node.count - 1, node.left, node.right,
                node.red);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.key) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = new Node<T>(node.key, node.count,
                        delete(node.left, item), node.right, node.red);
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            if (order.compare(item, node.key) == 0 && node.right == null) {
                return null;
            }

            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }

                if (order.compare(item, node.key) == 0) {
                    Node<T> successor = minimum(node.right);
                    node = new Node<T>(successor.key, successor.count, node.left,
                            deleteMin(node.right), node.red);
                } else {
                    node = new Node<T>(node.key, node.count, node.left,
                            delete(node.right, item), node.red);
                }
            }
        }
        return balance(node);
    }

    private Node<T> deleteMin(Node<T> node) {
        if (node.left == null) {
            return null;
        }

        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }

        node = new Node<T>(node.key, node.count, deleteMin(node.left),
                node.right, node.red);
        return balance(node);
    }

    private static <T> Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private Node<T> moveRedLeft(Node<T> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            Node<T> right = rotateRight(node.right);
            node = new Node<T>(node.key, node.count, node.left, right, node.red);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<T> moveRedRight(Node<T> node) {
        node = flipColors(node);
        if (node.left != null && isRed(node.left.left)) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<T> balance(Node<T> node) {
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

    private static <T> Node<T> rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        Node<T> newLeft = new Node<T>(node.key, node.count, node.left,
                right.left, true);
        return new Node<T>(right.key, right.count, newLeft, right.right,
                node.red);
    }

    private static <T> Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> newRight = new Node<T>(node.key, node.count, left.right,
                node.right, true);
        return new Node<T>(left.key, left.count, left.left, newRight, node.red);
    }

    private static <T> Node<T> flipColors(Node<T> node) {
        Node<T> left = node.left == null ? null : recolor(node.left, !node.left.red);
        Node<T> right = node.right == null ? null : recolor(node.right, !node.right.red);
        return new Node<T>(node.key, node.count, left, right, !node.red);
    }

    private static <T> Node<T> recolor(Node<T> node, boolean red) {
        return new Node<T>(node.key, node.count, node.left, node.right, red);
    }
}
