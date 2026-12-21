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
            return entryAtRoot(root, index);
        }
    }

    // Writers wait for a per-instance monitor, with no fairness guarantee.
    // Reads and snapshots do not wait for writers. Missing get/remove return null;
    // containsKey returns false, and invalid indices throw. There is no capacity bound.
    private final Order<K> order;
    private final Object writeLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        requireNonNull(order);
        this.order = order;
    }

    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);
        synchronized (writeLock) {
            Node<K, V> old = find(root, key, order);
            Node<K, V> updated = insert(root, key, value, order);
            root = color(updated, BLACK);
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
            Node<K, V> old = find(root, key, order);
            if (old == null) {
                return null;
            }
            Node<K, V> current = root;
            if (!isRed(current.left) && !isRed(current.right)) {
                current = color(current, RED);
            }
            current = delete(current, key, order);
            root = current == null ? null : color(current, BLACK);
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
        return entryAtRoot(root, index);
    }

    public int rank(K key) {
        requireNonNull(key);
        Node<K, V> current = root;
        int result = 0;
        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison < 0) {
                current = current.left;
            } else if (comparison > 0) {
                result += count(current.left) + 1;
                current = current.right;
            } else {
                return result + count(current.left);
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<K, V>(order, root);
    }

    private static <T> void requireNonNull(T value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }

    private static <K, V> int count(Node<K, V> node) {
        return node == null ? 0 : node.count;
    }

    private static <K, V> boolean isRed(Node<K, V> node) {
        return node != null && node.red;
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

    private static <K, V> Entry<K, V> entryAtRoot(Node<K, V> root, int index) {
        if (index < 0 || index >= count(root)) {
            throw new IndexOutOfBoundsException();
        }
        Node<K, V> node = root;
        while (true) {
            int leftCount = count(node.left);
            if (index < leftCount) {
                node = node.left;
            } else if (index > leftCount) {
                index -= leftCount + 1;
                node = node.right;
            } else {
                return new Entry<K, V>(node.key, node.value);
            }
        }
    }

    private static <K, V> Node<K, V> color(Node<K, V> node, boolean red) {
        return new Node<K, V>(node.key, node.value, red, node.left, node.right);
    }

    private static <K, V> Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> left = new Node<K, V>(
                node.key, node.value, RED, node.left, right.left);
        return new Node<K, V>(right.key, right.value, node.red, left, right.right);
    }

    private static <K, V> Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> right = new Node<K, V>(
                node.key, node.value, RED, left.right, node.right);
        return new Node<K, V>(left.key, left.value, node.red, left.left, right);
    }

    private static <K, V> Node<K, V> flipColors(Node<K, V> node) {
        return new Node<K, V>(node.key, node.value, !node.red,
                color(node.left, !node.left.red), color(node.right, !node.right.red));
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
            node = new Node<K, V>(node.key, value, node.red, node.left, node.right);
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
        if (isRed(node.right.left)) {
            Node<K, V> right = rotateRight(node.right);
            node = new Node<K, V>(node.key, node.value, node.red, node.left, right);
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

    private static <K, V> Node<K, V> deleteMin(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<K, V>(node.key, node.value, node.red,
                deleteMin(node.left), node.right);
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
                Node<K, V> successor = node.right;
                while (successor.left != null) {
                    successor = successor.left;
                }
                node = new Node<K, V>(successor.key, successor.value, node.red,
                        node.left, deleteMin(node.right));
            } else {
                node = new Node<K, V>(node.key, node.value, node.red,
                        node.left, delete(node.right, key, order));
            }
        }
        return balance(node);
    }
}
