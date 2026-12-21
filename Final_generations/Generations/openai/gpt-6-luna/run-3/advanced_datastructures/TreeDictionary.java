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
            Node<K, V> node = root;
            while (node != null) {
                int comparison = order.compare(key, node.key);
                if (comparison == 0) {
                    return node.value;
                }
                node = comparison < 0 ? node.left : node.right;
            }
            return null;
        }

        public Entry<K, V> entryAt(int index) {
            return findEntryAt(root, index);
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

    private static final class ValueBox<V> {
        V value;
    }

    private final Order<K> order;
    private final Object updateLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        requireNonNull(order);
        this.order = order;
    }

    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);

        synchronized (updateLock) {
            ValueBox<V> previous = new ValueBox<V>();
            Node<K, V> updated = insert(root, key, value, previous);
            if (updated.red) {
                updated = recolor(updated, false);
            }
            root = updated;
            return previous.value;
        }
    }

    public V get(K key) {
        requireNonNull(key);
        Node<K, V> node = root;
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison == 0) {
                return node.value;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    public V remove(K key) {
        requireNonNull(key);

        synchronized (updateLock) {
            Node<K, V> current = root;
            Node<K, V> found = find(current, key);
            if (found == null) {
                return null;
            }

            V previous = found.value;
            if (!isRed(current.left) && !isRed(current.right)) {
                current = recolor(current, true);
            }
            Node<K, V> updated = delete(current, key);
            if (updated != null && updated.red) {
                updated = recolor(updated, false);
            }
            root = updated;
            return previous;
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key);
        return find(root, key) != null;
    }

    public int size() {
        return nodeSize(root);
    }

    public Entry<K, V> entryAt(int index) {
        return findEntryAt(root, index);
    }

    public int rank(K key) {
        requireNonNull(key);
        int result = 0;
        Node<K, V> node = root;
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison <= 0) {
                if (comparison == 0) {
                    return result + nodeSize(node.left);
                }
                node = node.left;
            } else {
                result += nodeSize(node.left) + 1;
                node = node.right;
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        Node<K, V> capturedRoot = root;
        return new Snapshot<K, V>(order, capturedRoot);
    }

    private Node<K, V> insert(Node<K, V> node, K key, V value, ValueBox<V> previous) {
        if (node == null) {
            return new Node<K, V>(key, value, null, null, true);
        }

        int comparison = order.compare(key, node.key);
        Node<K, V> updated;
        if (comparison < 0) {
            updated = make(node.key, node.value,
                    insert(node.left, key, value, previous), node.right, node.red);
        } else if (comparison > 0) {
            updated = make(node.key, node.value, node.left,
                    insert(node.right, key, value, previous), node.red);
        } else {
            previous.value = node.value;
            updated = make(node.key, value, node.left, node.right, node.red);
        }

        if (isRed(updated.right) && !isRed(updated.left)) {
            updated = rotateLeft(updated);
        }
        if (isRed(updated.left) && isRed(updated.left.left)) {
            updated = rotateRight(updated);
        }
        if (isRed(updated.left) && isRed(updated.right)) {
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<K, V> delete(Node<K, V> node, K key) {
        Node<K, V> updated = node;

        if (order.compare(key, updated.key) < 0) {
            if (updated.left != null) {
                if (!isRed(updated.left) && !isRed(updated.left.left)) {
                    updated = moveRedLeft(updated);
                }
                updated = make(updated.key, updated.value,
                        delete(updated.left, key), updated.right, updated.red);
            }
        } else {
            if (isRed(updated.left)) {
                updated = rotateRight(updated);
            }

            int comparison = order.compare(key, updated.key);
            if (comparison == 0 && updated.right == null) {
                return null;
            }

            if (updated.right != null) {
                if (!isRed(updated.right) && !isRed(updated.right.left)) {
                    updated = moveRedRight(updated);
                }

                comparison = order.compare(key, updated.key);
                if (comparison == 0) {
                    Node<K, V> successor = minimum(updated.right);
                    updated = make(successor.key, successor.value, updated.left,
                            deleteMinimum(updated.right), updated.red);
                } else {
                    updated = make(updated.key, updated.value, updated.left,
                            delete(updated.right, key), updated.red);
                }
            }
        }

        return balance(updated);
    }

    private Node<K, V> deleteMinimum(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }

        Node<K, V> updated = node;
        if (!isRed(updated.left) && !isRed(updated.left.left)) {
            updated = moveRedLeft(updated);
        }
        updated = make(updated.key, updated.value,
                deleteMinimum(updated.left), updated.right, updated.red);
        return balance(updated);
    }

    private Node<K, V> moveRedLeft(Node<K, V> node) {
        Node<K, V> updated = flipColors(node);
        if (updated.right != null && isRed(updated.right.left)) {
            Node<K, V> newRight = rotateRight(updated.right);
            updated = make(updated.key, updated.value, updated.left, newRight, updated.red);
            updated = rotateLeft(updated);
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<K, V> moveRedRight(Node<K, V> node) {
        Node<K, V> updated = flipColors(node);
        if (updated.left != null && isRed(updated.left.left)) {
            updated = rotateRight(updated);
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<K, V> balance(Node<K, V> node) {
        Node<K, V> updated = node;
        if (isRed(updated.right)) {
            updated = rotateLeft(updated);
        }
        if (isRed(updated.left) && isRed(updated.left.left)) {
            updated = rotateRight(updated);
        }
        if (isRed(updated.left) && isRed(updated.right)) {
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> newLeft = make(node.key, node.value, node.left, right.left, true);
        return make(right.key, right.value, newLeft, right.right, node.red);
    }

    private Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> newRight = make(node.key, node.value, left.right, node.right, true);
        return make(left.key, left.value, left.left, newRight, node.red);
    }

    private Node<K, V> flipColors(Node<K, V> node) {
        Node<K, V> left = node.left == null ? null : recolor(node.left, !node.left.red);
        Node<K, V> right = node.right == null ? null : recolor(node.right, !node.right.red);
        return make(node.key, node.value, left, right, !node.red);
    }

    private Node<K, V> find(Node<K, V> node, K key) {
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    private static <K, V> Node<K, V> minimum(Node<K, V> node) {
        Node<K, V> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private static <K, V> Entry<K, V> findEntryAt(Node<K, V> root, int index) {
        int count = nodeSize(root);
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException();
        }

        Node<K, V> node = root;
        int position = index;
        while (node != null) {
            int leftSize = nodeSize(node.left);
            if (position < leftSize) {
                node = node.left;
            } else if (position == leftSize) {
                return new Entry<K, V>(node.key, node.value);
            } else {
                position -= leftSize + 1;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    private static <K, V> Node<K, V> make(
            K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
        return new Node<K, V>(key, value, left, right, red);
    }

    private static <K, V> Node<K, V> recolor(Node<K, V> node, boolean red) {
        return new Node<K, V>(node.key, node.value, node.left, node.right, red);
    }

    private static boolean isRed(Node<?, ?> node) {
        return node != null && node.red;
    }

    private static int nodeSize(Node<?, ?> node) {
        return node == null ? 0 : node.size;
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }
}
