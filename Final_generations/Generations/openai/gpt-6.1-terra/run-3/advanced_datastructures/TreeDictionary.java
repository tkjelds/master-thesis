interface Order<K> {
    int compare(K left, K right);
}

@TreeDictionary.ThreadSafe
public final class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private final Order<K> order;
    private final Object writeLock = new Object();
    private volatile Node<K, V> root;

    private static final class Node<K, V> {
        final K key;
        final V value;
        final boolean red;
        final Node<K, V> left;
        final Node<K, V> right;
        final int count;

        Node(K key, V value, boolean red, Node<K, V> left, Node<K, V> right) {
            this.key = key;
            this.value = value;
            this.red = red;
            this.left = left;
            this.right = right;
            this.count = 1 + count(left) + count(right);
        }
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
            return count(root);
        }

        public V get(K key) {
            requireNonNull(key);
            Node<K, V> node = find(root, key, order);
            return node == null ? null : node.value;
        }

        public Entry<K, V> entryAt(int index) {
            return entryAtNode(root, index);
        }
    }

    public TreeDictionary(Order<K> order) {
        requireNonNull(order);
        this.order = order;
    }

    /*
     * Writers use the monitor to publish one new immutable root at a time.
     * A writer may block while another writer holds the monitor. Readers and
     * snapshots do not acquire it and traverse immutable nodes independently.
     */
    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);

        synchronized (writeLock) {
            Node<K, V> old = find(root, key, order);
            Node<K, V> updated = insert(root, key, value, order);
            root = withColor(updated, BLACK);
            return old == null ? null : old.value;
        }
    }

    public V get(K key) {
        requireNonNull(key);
        Node<K, V> node = find(root, key, order);
        return node == null ? null : node.value;
    }

    public V remove(K key) {
        requireNonNull(key);

        synchronized (writeLock) {
            Node<K, V> current = root;
            Node<K, V> old = find(current, key, order);
            if (old == null) {
                return null;
            }

            if (!isRed(current.left) && !isRed(current.right)) {
                current = withColor(current, RED);
            }
            current = delete(current, key, order);
            if (current != null) {
                current = withColor(current, BLACK);
            }
            root = current;
            return old.value;
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key);
        return find(root, key, order) != null;
    }

    public int size() {
        return count(root);
    }

    public Entry<K, V> entryAt(int index) {
        return entryAtNode(root, index);
    }

    public int rank(K key) {
        requireNonNull(key);
        Node<K, V> node = root;
        int result = 0;

        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison <= 0) {
                node = node.left;
            } else {
                result += 1 + count(node.left);
                node = node.right;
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

    private static int count(Node<?, ?> node) {
        return node == null ? 0 : node.count;
    }

    private static boolean isRed(Node<?, ?> node) {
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

    private static <K, V> Entry<K, V> entryAtNode(Node<K, V> root, int index) {
        if (index < 0 || index >= count(root)) {
            throw new IndexOutOfBoundsException();
        }

        Node<K, V> node = root;
        int position = index;
        while (node != null) {
            int leftCount = count(node.left);
            if (position < leftCount) {
                node = node.left;
            } else if (position > leftCount) {
                position -= leftCount + 1;
                node = node.right;
            } else {
                return new Entry<K, V>(node.key, node.value);
            }
        }
        throw new IndexOutOfBoundsException();
    }

    private static <K, V> Node<K, V> withColor(Node<K, V> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<K, V>(node.key, node.value, red, node.left, node.right);
    }

    private static <K, V> Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> newLeft = new Node<K, V>(
                node.key, node.value, RED, node.left, right.left);
        return new Node<K, V>(
                right.key, right.value, node.red, newLeft, right.right);
    }

    private static <K, V> Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> newRight = new Node<K, V>(
                node.key, node.value, RED, left.right, node.right);
        return new Node<K, V>(
                left.key, left.value, node.red, left.left, newRight);
    }

    private static <K, V> Node<K, V> flipColors(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> right = node.right;
        if (left != null) {
            left = withColor(left, !left.red);
        }
        if (right != null) {
            right = withColor(right, !right.red);
        }
        return new Node<K, V>(node.key, node.value, !node.red, left, right);
    }

    private static <K, V> Node<K, V> insert(
            Node<K, V> node, K key, V value, Order<K> order) {
        if (node == null) {
            return new Node<K, V>(key, value, RED, null, null);
        }

        int comparison = order.compare(key, node.key);
        if (comparison < 0) {
            node = new Node<K, V>(node.key, node.value, node.red,
                    insert(node.left, key, value, order), node.right);
        } else if (comparison > 0) {
            node = new Node<K, V>(node.key, node.value, node.red,
                    node.left, insert(node.right, key, value, order));
        } else {
            node = new Node<K, V>(
                    node.key, value, node.red, node.left, node.right);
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

    private static <K, V> Node<K, V> moveRedLeft(Node<K, V> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            Node<K, V> newRight = rotateRight(node.right);
            node = new Node<K, V>(
                    node.key, node.value, node.red, node.left, newRight);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <K, V> Node<K, V> moveRedRight(Node<K, V> node) {
        node = flipColors(node);
        if (node.left != null && isRed(node.left.left)) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <K, V> Node<K, V> balance(Node<K, V> node) {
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

    private static <K, V> Node<K, V> minimum(Node<K, V> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private static <K, V> Node<K, V> deleteMinimum(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }

        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<K, V>(node.key, node.value, node.red,
                deleteMinimum(node.left), node.right);
        return balance(node);
    }

    private static <K, V> Node<K, V> delete(
            Node<K, V> node, K key, Order<K> order) {
        if (order.compare(key, node.key) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<K, V>(node.key, node.value, node.red,
                    delete(node.left, key, order), node.right);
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
                Node<K, V> successor = minimum(node.right);
                node = new Node<K, V>(successor.key, successor.value, node.red,
                        node.left, deleteMinimum(node.right));
            } else {
                node = new Node<K, V>(node.key, node.value, node.red,
                        node.left, delete(node.right, key, order));
            }
        }
        return balance(node);
    }
}
