interface Order<T> {
    int compare(T left, T right);
}

@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E item;
        final int count;
        final Node<E> left;
        final Node<E> right;
        final boolean red;
        final int size;
        final int distinct;

        Node(E item, int count, Node<E> left, Node<E> right, boolean red) {
            this.item = item;
            this.count = count;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = count + sizeOf(left) + sizeOf(right);
            this.distinct = 1 + distinctOf(left) + distinctOf(right);
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    // Writers wait for the writer monitor; readers never acquire it.
    public void add(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> oldRoot = root;
            if (sizeOf(oldRoot) == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size overflow");
            }
            root = recolor(insert(oldRoot, item), BLACK);
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> oldRoot = root;
            Node<T> found = find(oldRoot, item, order);
            if (found == null) {
                return false;
            }
            if (found.count > 1) {
                root = decrement(oldRoot, item);
            } else {
                Node<T> working = oldRoot;
                if (!isRed(working.left) && !isRed(working.right)) {
                    working = recolor(working, RED);
                }
                working = delete(working, item);
                root = working == null ? null : recolor(working, BLACK);
            }
            return true;
        }
    }

    public int count(T item) {
        requireItem(item);
        Node<T> found = find(root, item, order);
        return found == null ? 0 : found.count;
    }

    public int size() {
        return sizeOf(root);
    }

    public int distinctSize() {
        return distinctOf(root);
    }

    public T get(int index) {
        return select(root, index);
    }

    public int rank(T item) {
        requireItem(item);
        Node<T> current = root;
        int result = 0;
        while (current != null) {
            int comparison = compare(order, item, current.item);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += sizeOf(current.left) + current.count;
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
            return sizeOf(root);
        }

        public int distinctSize() {
            return distinctOf(root);
        }

        public int count(E item) {
            requireItem(item);
            Node<E> found = find(root, item, order);
            return found == null ? 0 : found.count;
        }

        public E get(int index) {
            return select(root, index);
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    // Comparisons on the same Order are serialized, even across snapshots or bags.
    private static <E> int compare(Order<E> order, E left, E right) {
        synchronized (order) {
            return order.compare(left, right);
        }
    }

    private static <E> int sizeOf(Node<E> node) {
        return node == null ? 0 : node.size;
    }

    private static <E> int distinctOf(Node<E> node) {
        return node == null ? 0 : node.distinct;
    }

    private static <E> boolean isRed(Node<E> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> recolor(Node<E> node, boolean red) {
        return new Node<E>(node.item, node.count, node.left, node.right, red);
    }

    private static <E> Node<E> find(Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = compare(order, item, node.item);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    private static <E> E select(Node<E> node, int index) {
        if (index < 0 || index >= sizeOf(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (true) {
            int leftSize = sizeOf(node.left);
            if (index < leftSize) {
                node = node.left;
            } else if (index - leftSize < node.count) {
                return node.item;
            } else {
                index -= leftSize + node.count;
                node = node.right;
            }
        }
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> left = new Node<E>(node.item, node.count, node.left, right.left, RED);
        return new Node<E>(right.item, right.count, left, right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> right = new Node<E>(node.item, node.count, left.right, node.right, RED);
        return new Node<E>(left.item, left.count, left.left, right, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = node.left == null ? null : recolor(node.left, !node.left.red);
        Node<E> right = node.right == null ? null : recolor(node.right, !node.right.red);
        return new Node<E>(node.item, node.count, left, right, !node.red);
    }

    private static <E> Node<E> fixUp(Node<E> node) {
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

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, 1, null, null, RED);
        }
        int comparison = compare(order, item, node.item);
        if (comparison < 0) {
            node = new Node<T>(node.item, node.count, insert(node.left, item), node.right, node.red);
        } else if (comparison > 0) {
            node = new Node<T>(node.item, node.count, node.left, insert(node.right, item), node.red);
        } else {
            node = new Node<T>(node.item, node.count + 1, node.left, node.right, node.red);
        }
        return fixUp(node);
    }

    private Node<T> decrement(Node<T> node, T item) {
        int comparison = compare(order, item, node.item);
        if (comparison < 0) {
            return new Node<T>(node.item, node.count, decrement(node.left, item), node.right, node.red);
        }
        if (comparison > 0) {
            return new Node<T>(node.item, node.count, node.left, decrement(node.right, item), node.red);
        }
        return new Node<T>(node.item, node.count - 1, node.left, node.right, node.red);
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            Node<E> right = rotateRight(node.right);
            node = new Node<E>(node.item, node.count, node.left, right, node.red);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        node = flipColors(node);
        if (node.left != null && isRed(node.left.left)) {
            node = rotateRight(node);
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
        node = new Node<E>(node.item, node.count, deleteMin(node.left), node.right, node.red);
        return fixUp(node);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (compare(order, item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<T>(node.item, node.count, delete(node.left, item), node.right, node.red);
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            if (compare(order, item, node.item) == 0 && node.right == null) {
                return null;
            }
            if (!isRed(node.right) && !isRed(node.right.left)) {
                node = moveRedRight(node);
            }
            if (compare(order, item, node.item) == 0) {
                Node<T> successor = node.right;
                while (successor.left != null) {
                    successor = successor.left;
                }
                node = new Node<T>(successor.item, successor.count, node.left,
                        deleteMin(node.right), node.red);
            } else {
                node = new Node<T>(node.item, node.count, node.left, delete(node.right, item), node.red);
            }
        }
        return fixUp(node);
    }
}
