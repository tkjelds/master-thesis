interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
public final class TreeSet<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E item;
        final Node<E> left, right;
        final boolean red;
        final int size;

        Node(E item, Node<E> left, Node<E> right, boolean red) {
            long count = 1L + nodeSize(left) + nodeSize(right);
            if (count > Integer.MAX_VALUE) {
                throw new IllegalStateException("Tree size exceeds integer range");
            }
            this.item = item;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = (int) count;
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) throw new NullPointerException("order");
        this.order = order;
    }

    // Writers wait for the writer monitor; readers never acquire it.
    // No operation waits for the set to become nonempty or nonfull.
    public boolean add(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> current = root;
            if (containsNode(current, item, order)) return false;
            root = color(insert(current, item, order), BLACK);
            return true;
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> current = root;
            if (!containsNode(current, item, order)) return false;
            if (!isRed(current.left) && !isRed(current.right)) {
                current = color(current, RED);
            }
            current = delete(current, item, order);
            root = current == null ? null : color(current, BLACK);
            return true;
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        Node<T> current = root;
        return containsNode(current, item, order);
    }

    public int size() {
        Node<T> current = root;
        return nodeSize(current);
    }

    public T get(int index) {
        Node<T> current = root;
        return itemAt(current, index);
    }

    public int rank(T item) {
        requireItem(item);
        Node<T> current = root;
        int result = 0;
        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += 1 + nodeSize(current.left);
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(root, order);
    }

    public static final class Snapshot<E> {
        private final Node<E> root;
        private final Order<E> order;

        private Snapshot(Node<E> root, Order<E> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return nodeSize(root);
        }

        public E get(int index) {
            return itemAt(root, index);
        }

        public boolean contains(E item) {
            requireItem(item);
            return containsNode(root, item, order);
        }
    }

    private static void requireItem(Object item) {
        if (item == null) throw new NullPointerException("item");
    }

    private static int nodeSize(Node<?> node) {
        return node == null ? 0 : node.size;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> boolean containsNode(Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) return true;
            node = comparison < 0 ? node.left : node.right;
        }
        return false;
    }

    private static <E> E itemAt(Node<E> node, int index) {
        if (index < 0 || index >= nodeSize(node)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        while (true) {
            int leftSize = nodeSize(node.left);
            if (index < leftSize) {
                node = node.left;
            } else if (index == leftSize) {
                return node.item;
            } else {
                index -= leftSize + 1;
                node = node.right;
            }
        }
    }

    private static <E> Node<E> color(Node<E> node, boolean red) {
        return new Node<E>(node.item, node.left, node.right, red);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> left = new Node<E>(node.item, node.left, right.left, RED);
        return new Node<E>(right.item, left, right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> right = new Node<E>(node.item, left.right, node.right, RED);
        return new Node<E>(left.item, left.left, right, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        return new Node<E>(node.item, color(node.left, !node.left.red),
                color(node.right, !node.right.red), !node.red);
    }

    private static <E> Node<E> insert(Node<E> node, E item, Order<E> order) {
        if (node == null) return new Node<E>(item, null, null, RED);
        if (order.compare(item, node.item) < 0) {
            node = new Node<E>(node.item, insert(node.left, item, order),
                    node.right, node.red);
        } else {
            node = new Node<E>(node.item, node.left,
                    insert(node.right, item, order), node.red);
        }
        if (isRed(node.right) && !isRed(node.left)) node = rotateLeft(node);
        if (isRed(node.left) && isRed(node.left.left)) node = rotateRight(node);
        if (isRed(node.left) && isRed(node.right)) node = flipColors(node);
        return node;
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (isRed(node.right.left)) {
            Node<E> right = rotateRight(node.right);
            node = new Node<E>(node.item, node.left, right, node.red);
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
        if (isRed(node.right)) node = rotateLeft(node);
        if (isRed(node.left) && isRed(node.left.left)) node = rotateRight(node);
        if (isRed(node.left) && isRed(node.right)) node = flipColors(node);
        return node;
    }

    private static <E> Node<E> deleteMin(Node<E> node) {
        if (node.left == null) return null;
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<E>(node.item, deleteMin(node.left), node.right, node.red);
        return balance(node);
    }

    private static <E> Node<E> delete(Node<E> node, E item, Order<E> order) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<E>(node.item, delete(node.left, item, order),
                    node.right, node.red);
        } else {
            if (isRed(node.left)) node = rotateRight(node);
            if (order.compare(item, node.item) == 0 && node.right == null) {
                return null;
            }
            if (!isRed(node.right) && !isRed(node.right.left)) {
                node = moveRedRight(node);
            }
            if (order.compare(item, node.item) == 0) {
                Node<E> successor = node.right;
                while (successor.left != null) successor = successor.left;
                node = new Node<E>(successor.item, node.left,
                        deleteMin(node.right), node.red);
            } else {
                node = new Node<E>(node.item, node.left,
                        delete(node.right, item, order), node.red);
            }
        }
        return balance(node);
    }
}
