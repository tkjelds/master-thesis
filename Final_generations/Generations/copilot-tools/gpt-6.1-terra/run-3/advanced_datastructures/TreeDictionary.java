@TreeDictionary.ThreadSafe
public final class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    public interface Order<K> {
        int compare(K left, K right);
    }

    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        public K key() {
            return key;
        }

        public V value() {
            return value;
        }
    }

    public static final class Snapshot<K, V> {
        private final Order<K> order;
        private final Node<K, V> root;

        private Snapshot(Order<K> order, Node<K, V> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return nodeSize(root);
        }

        public V get(K key) {
            requireNonNull(key);
            Node<K, V> node = find(root, key, order);
            return node == null ? null : node.value;
        }

        public Entry<K, V> entryAt(int index) {
            return entryAtRoot(root, index);
        }
    }

    private static final class Node<K, V> {
        final K key;
        final V value;
        final Node<K, V> left;
        final Node<K, V> right;
        final boolean red;
        final int size;

        Node(K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
            this.key = key;
            this.value = value;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = 1 + nodeSize(left) + nodeSize(right);
        }
    }

    private final Order<K> order;
    private final Object writerLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        requireNonNull(order);
        this.order = order;
    }

    // Writers may wait for each other; reads use immutable published roots.
    // There are no waits for capacity or for an absent mapping.
    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        synchronized (writerLock) {
            Node<K, V> previous = find(root, key, order);
            Node<K, V> updated = insert(root, key, value, order);
            root = color(updated, false);
            return previous == null ? null : previous.value;
        }
    }

    public V get(K key) {
        requireNonNull(key);
        Node<K, V> node = find(root, key, order);
        return node == null ? null : node.value;
    }

    public V remove(K key) {
        requireNonNull(key);
        synchronized (writerLock) {
            Node<K, V> current = root;
            Node<K, V> previous = find(current, key, order);
            if (previous == null) {
                return null;
            }
            if (!isRed(current.left) && !isRed(current.right)) {
                current = color(current, true);
            }
            current = delete(current, key, order);
            root = current == null ? null : color(current, false);
            return previous.value;
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key);
        return find(root, key, order) != null;
    }

    public int size() {
        return nodeSize(root);
    }

    public Entry<K, V> entryAt(int index) {
        return entryAtRoot(root, index);
    }

    public int rank(K key) {
        requireNonNull(key);
        Node<K, V> node = root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                result += 1 + nodeSize(node.left);
                node = node.right;
            } else {
                return result + nodeSize(node.left);
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<K, V>(order, root);
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }

    private static <K, V> int nodeSize(Node<K, V> node) {
        return node == null ? 0 : node.size;
    }

    private static <K, V> boolean isRed(Node<K, V> node) {
        return node != null && node.red;
    }

    private static <K, V> Node<K, V> find(
            Node<K, V> node, K key, Order<K> order) {
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                node = node.right;
            } else {
                return node;
            }
        }
        return null;
    }

    private static <K, V> Entry<K, V> entryAtRoot(Node<K, V> node, int index) {
        if (index < 0 || index >= nodeSize(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (true) {
            int leftSize = nodeSize(node.left);
            if (index < leftSize) {
                node = node.left;
            } else if (index > leftSize) {
                index -= leftSize + 1;
                node = node.right;
            } else {
                return new Entry<K, V>(node.key, node.value);
            }
        }
    }

    private static <K, V> Node<K, V> color(Node<K, V> node, boolean red) {
        return new Node<K, V>(node.key, node.value, node.left, node.right, red);
    }

    private static <K, V> Node<K, V> withLeft(Node<K, V> node, Node<K, V> left) {
        return new Node<K, V>(node.key, node.value, left, node.right, node.red);
    }

    private static <K, V> Node<K, V> withRight(Node<K, V> node, Node<K, V> right) {
        return new Node<K, V>(node.key, node.value, node.left, right, node.red);
    }

    private static <K, V> Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> left = new Node<K, V>(
                node.key, node.value, node.left, right.left, true);
        return new Node<K, V>(right.key, right.value, left, right.right, node.red);
    }

    private static <K, V> Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> right = new Node<K, V>(
                node.key, node.value, left.right, node.right, true);
        return new Node<K, V>(left.key, left.value, left.left, right, node.red);
    }

    private static <K, V> Node<K, V> flipColors(Node<K, V> node) {
        return new Node<K, V>(node.key, node.value,
                color(node.left, !node.left.red),
                color(node.right, !node.right.red), !node.red);
    }

    private static <K, V> Node<K, V> fixUp(Node<K, V> node, boolean deleting) {
        if (isRed(node.right) && (deleting || !isRed(node.left))) {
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

    private static <K, V> Node<K, V> insert(
            Node<K, V> node, K key, V value, Order<K> order) {
        if (node == null) {
            return new Node<K, V>(key, value, null, null, true);
        }
        int comparison = order.compare(key, node.key);
        if (comparison < 0) {
            node = withLeft(node, insert(node.left, key, value, order));
        } else if (comparison > 0) {
            node = withRight(node, insert(node.right, key, value, order));
        } else {
            node = new Node<K, V>(node.key, value, node.left, node.right, node.red);
        }
        return fixUp(node, false);
    }

    private static <K, V> Node<K, V> moveRedLeft(Node<K, V> node) {
        node = flipColors(node);
        if (isRed(node.right.left)) {
            node = withRight(node, rotateRight(node.right));
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <K, V> Node<K, V> moveRedRight(Node<K, V> node) {
        node = flipColors(node);
        if (isRed(node.left.left)) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <K, V> Node<K, V> deleteMin(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = withLeft(node, deleteMin(node.left));
        return fixUp(node, true);
    }

    private static <K, V> Node<K, V> delete(
            Node<K, V> node, K key, Order<K> order) {
        if (order.compare(key, node.key) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = withLeft(node, delete(node.left, key, order));
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            if (order.compare(key, node.key) == 0 && node.right == null) {
                return null;
            }
            if (!isRed(node.right) && !isRed(node.right.left)) {
                node = moveRedRight(node);
            }
            if (order.compare(key, node.key) == 0) {
                Node<K, V> successor = node.right;
                while (successor.left != null) {
                    successor = successor.left;
                }
                node = new Node<K, V>(successor.key, successor.value,
                        node.left, deleteMin(node.right), node.red);
            } else {
                node = withRight(node, delete(node.right, key, order));
            }
        }
        return fixUp(node, true);
    }
}
