@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    public static final class Snapshot<T> {
        private final Order<T> order;
        private final Node<T> root;

        private Snapshot(Order<T> order, Node<T> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return nodeSize(root);
        }

        public int distinctSize() {
            return nodeDistinctSize(root);
        }

        public int count(T item) {
            requireNonNull(item);
            Node<T> node = find(root, item, order);
            return node == null ? 0 : node.count;
        }

        public T get(int index) {
            return select(root, index);
        }
    }

    private static final class Node<T> {
        final T item;
        final int count;
        final Node<T> left;
        final Node<T> right;
        final boolean red;
        final int size;
        final int distinctSize;

        Node(T item, int count, Node<T> left, Node<T> right, boolean red) {
            this.item = item;
            this.count = count;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = nodeSize(left) + count + nodeSize(right);
            this.distinctSize = nodeDistinctSize(left) + 1 + nodeDistinctSize(right);
        }
    }

    private final Order<T> order;
    private final Object publicationLock = new Object();
    private volatile Node<T> root;

    public TreeBag(Order<T> order) {
        this.order = requireNonNull(order);
    }

    public void add(T item) {
        requireNonNull(item);
        for (;;) {
            Node<T> base = root;
            if (nodeSize(base) == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size would overflow");
            }
            Node<T> updated = paint(insert(base, item, order), false);
            synchronized (publicationLock) {
                if (root == base) {
                    root = updated;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        for (;;) {
            Node<T> base = root;
            Node<T> found = find(base, item, order);
            if (found == null) {
                return false;
            }

            Node<T> updated;
            if (found.count > 1) {
                updated = decrement(base, item, order);
            } else {
                Node<T> prepared = base;
                if (!isRed(prepared.left) && !isRed(prepared.right)) {
                    prepared = paint(prepared, true);
                }
                updated = paint(delete(prepared, item, order), false);
            }

            synchronized (publicationLock) {
                if (root == base) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        requireNonNull(item);
        Node<T> found = find(root, item, order);
        return found == null ? 0 : found.count;
    }

    public int size() {
        return nodeSize(root);
    }

    public int distinctSize() {
        return nodeDistinctSize(root);
    }

    public T get(int index) {
        return select(root, index);
    }

    public int rank(T item) {
        requireNonNull(item);
        Node<T> current = root;
        int rank = 0;
        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison <= 0) {
                current = current.left;
            } else {
                rank += nodeSize(current.left) + current.count;
                current = current.right;
            }
        }
        return rank;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(order, root);
    }

    private static <T> T requireNonNull(T value) {
        if (value == null) {
            throw new NullPointerException();
        }
        return value;
    }

    private static int nodeSize(Node<?> node) {
        return node == null ? 0 : node.size;
    }

    private static int nodeDistinctSize(Node<?> node) {
        return node == null ? 0 : node.distinctSize;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <T> Node<T> paint(Node<T> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<T>(node.item, node.count, node.left, node.right, red);
    }

    private static <T> Node<T> withLeft(Node<T> node, Node<T> left) {
        return new Node<T>(node.item, node.count, left, node.right, node.red);
    }

    private static <T> Node<T> withRight(Node<T> node, Node<T> right) {
        return new Node<T>(node.item, node.count, node.left, right, node.red);
    }

    private static <T> Node<T> find(Node<T> root, T item, Order<T> order) {
        Node<T> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison == 0) {
                return current;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return null;
    }

    private static <T> T select(Node<T> root, int index) {
        if (index < 0 || index >= nodeSize(root)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        Node<T> current = root;
        int remaining = index;
        while (current != null) {
            int leftSize = nodeSize(current.left);
            if (remaining < leftSize) {
                current = current.left;
            } else if (remaining < leftSize + current.count) {
                return current.item;
            } else {
                remaining -= leftSize + current.count;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException("index: " + index);
    }

    private static <T> Node<T> insert(Node<T> node, T item, Order<T> order) {
        if (node == null) {
            return new Node<T>(item, 1, null, null, true);
        }

        int comparison = order.compare(item, node.item);
        Node<T> updated;
        if (comparison < 0) {
            updated = withLeft(node, insert(node.left, item, order));
        } else if (comparison > 0) {
            updated = withRight(node, insert(node.right, item, order));
        } else {
            updated = new Node<T>(node.item, node.count + 1, node.left, node.right, node.red);
        }
        return balance(updated);
    }

    private static <T> Node<T> decrement(Node<T> node, T item, Order<T> order) {
        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            return withLeft(node, decrement(node.left, item, order));
        }
        if (comparison > 0) {
            return withRight(node, decrement(node.right, item, order));
        }
        return new Node<T>(node.item, node.count - 1, node.left, node.right, node.red);
    }

    private static <T> Node<T> rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        Node<T> left = new Node<T>(node.item, node.count, node.left, right.left, true);
        return new Node<T>(right.item, right.count, left, right.right, node.red);
    }

    private static <T> Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> right = new Node<T>(node.item, node.count, left.right, node.right, true);
        return new Node<T>(left.item, left.count, left.left, right, node.red);
    }

    private static <T> Node<T> flipColors(Node<T> node) {
        Node<T> left = paint(node.left, !node.left.red);
        Node<T> right = paint(node.right, !node.right.red);
        return new Node<T>(node.item, node.count, left, right, !node.red);
    }

    private static <T> Node<T> balance(Node<T> node) {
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

    private static <T> Node<T> moveRedLeft(Node<T> node) {
        node = flipColors(node);
        if (isRed(node.right.left)) {
            node = withRight(node, rotateRight(node.right));
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <T> Node<T> moveRedRight(Node<T> node) {
        node = flipColors(node);
        if (isRed(node.left.left)) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <T> Node<T> minimum(Node<T> node) {
        Node<T> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private static <T> Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = withLeft(node, deleteMinimum(node.left));
        return balance(node);
    }

    private static <T> Node<T> delete(Node<T> node, T item, Order<T> order) {
        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = withLeft(node, delete(node.left, item, order));
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            comparison = order.compare(item, node.item);
            if (comparison == 0 && node.right == null) {
                return null;
            }
            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }
                comparison = order.compare(item, node.item);
                if (comparison == 0) {
                    Node<T> successor = minimum(node.right);
                    node = new Node<T>(successor.item, successor.count, node.left,
                            deleteMinimum(node.right), node.red);
                } else {
                    node = withRight(node, delete(node.right, item, order));
                }
            }
        }
        return balance(node);
    }
}
