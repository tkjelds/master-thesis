interface Order<K> {
    int compare(K left, K right);
}

@TreeDictionary.ThreadSafe
public final class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<K, V> {
        final K key;
        final V value;
        final Node<K, V> left;
        final Node<K, V> right;
        final boolean red;
        final int count;

        Node(K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
            this.key = key;
            this.value = value;
            this.left = left;
            this.right = right;
            this.red = red;
            this.count = 1 + sizeOf(left) + sizeOf(right);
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
            return sizeOf(root);
        }

        public V get(K key) {
            requireNonNull(key, "key");
            Node<K, V> node = find(root, key, order);
            return node == null ? null : node.value;
        }

        public Entry<K, V> entryAt(int index) {
            return entryAtRoot(root, index);
        }
    }

    private final Order<K> order;
    private final Object publicationLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        this.order = requireNonNull(order, "order");
    }

    public V put(K key, V value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");

        for (;;) {
            Node<K, V> observed = root;
            Node<K, V> existing = find(observed, key, order);
            Node<K, V> updated = insert(observed, key, value, order);
            if (updated.red) {
                updated = withColor(updated, BLACK);
            }

            synchronized (publicationLock) {
                if (root == observed) {
                    root = updated;
                    return existing == null ? null : existing.value;
                }
            }
        }
    }

    public V get(K key) {
        requireNonNull(key, "key");
        Node<K, V> node = find(root, key, order);
        return node == null ? null : node.value;
    }

    public V remove(K key) {
        requireNonNull(key, "key");

        for (;;) {
            Node<K, V> observed = root;
            Node<K, V> existing = find(observed, key, order);
            if (existing == null) {
                return null;
            }

            Node<K, V> updated = observed;
            if (!isRed(updated.left) && !isRed(updated.right)) {
                updated = withColor(updated, RED);
            }
            updated = delete(updated, key, order);
            if (updated != null && updated.red) {
                updated = withColor(updated, BLACK);
            }

            synchronized (publicationLock) {
                if (root == observed) {
                    root = updated;
                    return existing.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key, "key");
        return find(root, key, order) != null;
    }

    public int size() {
        return sizeOf(root);
    }

    public Entry<K, V> entryAt(int index) {
        return entryAtRoot(root, index);
    }

    public int rank(K key) {
        requireNonNull(key, "key");
        Node<K, V> node = root;
        int rank = 0;
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison <= 0) {
                node = node.left;
            } else {
                rank += sizeOf(node.left) + 1;
                node = node.right;
            }
        }
        return rank;
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<K, V>(order, root);
    }

    private static <T> T requireNonNull(T value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
        return value;
    }

    private static int sizeOf(Node<?, ?> node) {
        return node == null ? 0 : node.count;
    }

    private static boolean isRed(Node<?, ?> node) {
        return node != null && node.red;
    }

    private static <K, V> Node<K, V> node(
            K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
        return new Node<K, V>(key, value, left, right, red);
    }

    private static <K, V> Node<K, V> withColor(Node<K, V> node, boolean red) {
        return node(node.key, node.value, node.left, node.right, red);
    }

    private static <K, V> Node<K, V> find(Node<K, V> node, K key, Order<K> order) {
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

    private static <K, V> Node<K, V> insert(
            Node<K, V> node, K key, V value, Order<K> order) {
        if (node == null) {
            return node(key, value, null, null, RED);
        }

        int comparison = order.compare(key, node.key);
        Node<K, V> updated;
        if (comparison < 0) {
            updated = node(node.key, node.value,
                    insert(node.left, key, value, order), node.right, node.red);
        } else if (comparison > 0) {
            updated = node(node.key, node.value,
                    node.left, insert(node.right, key, value, order), node.red);
        } else {
            updated = node(node.key, value, node.left, node.right, node.red);
        }
        return fixUp(updated);
    }

    private static <K, V> Node<K, V> delete(
            Node<K, V> node, K key, Order<K> order) {
        if (order.compare(key, node.key) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = node(node.key, node.value,
                        delete(node.left, key, order), node.right, node.red);
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            if (order.compare(key, node.key) == 0 && node.right == null) {
                return null;
            }
            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }
                if (order.compare(key, node.key) == 0) {
                    Node<K, V> successor = minimum(node.right);
                    node = node(successor.key, successor.value, node.left,
                            deleteMinimum(node.right), node.red);
                } else {
                    node = node(node.key, node.value, node.left,
                            delete(node.right, key, order), node.red);
                }
            }
        }
        return fixUp(node);
    }

    private static <K, V> Node<K, V> deleteMinimum(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = node(node.key, node.value,
                deleteMinimum(node.left), node.right, node.red);
        return fixUp(node);
    }

    private static <K, V> Node<K, V> minimum(Node<K, V> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private static <K, V> Node<K, V> moveRedLeft(Node<K, V> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            Node<K, V> right = rotateRight(node.right);
            node = node(node.key, node.value, node.left, right, node.red);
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

    private static <K, V> Node<K, V> fixUp(Node<K, V> node) {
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

    private static <K, V> Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> pivot = node.right;
        Node<K, V> moved = node(node.key, node.value, node.left, pivot.left, RED);
        return node(pivot.key, pivot.value, moved, pivot.right, node.red);
    }

    private static <K, V> Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> pivot = node.left;
        Node<K, V> moved = node(node.key, node.value, pivot.right, node.right, RED);
        return node(pivot.key, pivot.value, pivot.left, moved, node.red);
    }

    private static <K, V> Node<K, V> flipColors(Node<K, V> node) {
        Node<K, V> left = node.left == null ? null : withColor(node.left, !node.left.red);
        Node<K, V> right = node.right == null ? null : withColor(node.right, !node.right.red);
        return node(node.key, node.value, left, right, !node.red);
    }

    private static <K, V> Entry<K, V> entryAtRoot(Node<K, V> root, int index) {
        if (index < 0 || index >= sizeOf(root)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<K, V> node = root;
        int remaining = index;
        while (node != null) {
            int leftSize = sizeOf(node.left);
            if (remaining < leftSize) {
                node = node.left;
            } else if (remaining == leftSize) {
                return new Entry<K, V>(node.key, node.value);
            } else {
                remaining -= leftSize + 1;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException("index: " + index);
    }
}
