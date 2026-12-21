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
            Node<K, V> found = find(root, key, order);
            return found == null ? null : found.value;
        }

        public Entry<K, V> entryAt(int index) {
            checkIndex(index, nodeSize(root));
            Node<K, V> node = nodeAt(root, index);
            return new Entry<K, V>(node.key, node.value);
        }
    }

    private static final boolean RED = true;
    private static final boolean BLACK = false;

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
    private final Object publicationLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        requireNonNull(order);
        this.order = order;
    }

    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);

        for (;;) {
            Node<K, V> base = root;
            Node<K, V> previous = find(base, key, order);
            Node<K, V> updated = insert(base, key, value, order);
            if (updated.red) {
                updated = recolor(updated, BLACK);
            }

            synchronized (publicationLock) {
                if (root == base) {
                    root = updated;
                    return previous == null ? null : previous.value;
                }
            }
        }
    }

    public V get(K key) {
        requireNonNull(key);
        Node<K, V> observed = root;
        Node<K, V> found = find(observed, key, order);
        return found == null ? null : found.value;
    }

    public V remove(K key) {
        requireNonNull(key);

        for (;;) {
            Node<K, V> base = root;
            Node<K, V> previous = find(base, key, order);
            if (previous == null) {
                return null;
            }

            Node<K, V> prepared = base;
            if (!isRed(prepared.left) && !isRed(prepared.right)) {
                prepared = recolor(prepared, RED);
            }

            Node<K, V> updated = delete(prepared, key, order);
            if (updated != null && updated.red) {
                updated = recolor(updated, BLACK);
            }

            synchronized (publicationLock) {
                if (root == base) {
                    root = updated;
                    return previous.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key);
        Node<K, V> observed = root;
        return find(observed, key, order) != null;
    }

    public int size() {
        return nodeSize(root);
    }

    public Entry<K, V> entryAt(int index) {
        Node<K, V> observed = root;
        checkIndex(index, nodeSize(observed));
        Node<K, V> node = nodeAt(observed, index);
        return new Entry<K, V>(node.key, node.value);
    }

    public int rank(K key) {
        requireNonNull(key);
        Node<K, V> observed = root;
        int result = 0;
        Node<K, V> current = observed;

        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += 1 + nodeSize(current.left);
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        Node<K, V> observed = root;
        return new Snapshot<K, V>(order, observed);
    }

    private static <K, V> Node<K, V> find(
            Node<K, V> node, K key, Order<K> order) {
        Node<K, V> current = node;
        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison < 0) {
                current = current.left;
            } else if (comparison > 0) {
                current = current.right;
            } else {
                return current;
            }
        }
        return null;
    }

    private static <K, V> Node<K, V> nodeAt(Node<K, V> node, int index) {
        Node<K, V> current = node;
        int remaining = index;

        while (current != null) {
            int leftSize = nodeSize(current.left);
            if (remaining < leftSize) {
                current = current.left;
            } else if (remaining == leftSize) {
                return current;
            } else {
                remaining -= leftSize + 1;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    private static int nodeSize(Node<?, ?> node) {
        return node == null ? 0 : node.size;
    }

    private static void checkIndex(int index, int size) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }

    private static boolean isRed(Node<?, ?> node) {
        return node != null && node.red;
    }

    private static <K, V> Node<K, V> make(
            K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
        return new Node<K, V>(key, value, left, right, red);
    }

    private static <K, V> Node<K, V> recolor(Node<K, V> node, boolean red) {
        return make(node.key, node.value, node.left, node.right, red);
    }

    private static <K, V> Node<K, V> toggleColor(Node<K, V> node) {
        return node == null ? null : recolor(node, !node.red);
    }

    private static <K, V> Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> newLeft = make(
                node.key, node.value, node.left, right.left, RED);
        return make(right.key, right.value, newLeft, right.right, node.red);
    }

    private static <K, V> Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> newRight = make(
                node.key, node.value, left.right, node.right, RED);
        return make(left.key, left.value, left.left, newRight, node.red);
    }

    private static <K, V> Node<K, V> flipColors(Node<K, V> node) {
        return make(node.key, node.value,
                toggleColor(node.left), toggleColor(node.right), !node.red);
    }

    private static <K, V> Node<K, V> insert(
            Node<K, V> node, K key, V value, Order<K> order) {
        if (node == null) {
            return make(key, value, null, null, RED);
        }

        int comparison = order.compare(key, node.key);
        Node<K, V> updated;
        if (comparison < 0) {
            updated = make(node.key, node.value,
                    insert(node.left, key, value, order), node.right, node.red);
        } else if (comparison > 0) {
            updated = make(node.key, node.value,
                    node.left, insert(node.right, key, value, order), node.red);
        } else {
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

    private static <K, V> Node<K, V> moveRedLeft(Node<K, V> node) {
        Node<K, V> updated = flipColors(node);
        if (updated.right != null && isRed(updated.right.left)) {
            Node<K, V> newRight = rotateRight(updated.right);
            updated = make(updated.key, updated.value,
                    updated.left, newRight, updated.red);
            updated = rotateLeft(updated);
            updated = flipColors(updated);
        }
        return updated;
    }

    private static <K, V> Node<K, V> moveRedRight(Node<K, V> node) {
        Node<K, V> updated = flipColors(node);
        if (updated.left != null && isRed(updated.left.left)) {
            updated = rotateRight(updated);
            updated = flipColors(updated);
        }
        return updated;
    }

    private static <K, V> Node<K, V> fixUp(Node<K, V> node) {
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

    private static <K, V> Node<K, V> delete(
            Node<K, V> node, K key, Order<K> order) {
        Node<K, V> updated = node;

        if (order.compare(key, updated.key) < 0) {
            if (!isRed(updated.left) && !isRedLeftLeft(updated.left)) {
                updated = moveRedLeft(updated);
            }
            updated = make(updated.key, updated.value,
                    delete(updated.left, key, order), updated.right, updated.red);
        } else {
            if (isRed(updated.left)) {
                updated = rotateRight(updated);
            }

            int comparison = order.compare(key, updated.key);
            if (comparison == 0 && updated.right == null) {
                return null;
            }

            if (!isRed(updated.right) && !isRedLeftLeft(updated.right)) {
                updated = moveRedRight(updated);
            }

            comparison = order.compare(key, updated.key);
            if (comparison == 0) {
                Node<K, V> minimum = minimum(updated.right);
                updated = make(minimum.key, minimum.value,
                        updated.left, deleteMinimum(updated.right), updated.red);
            } else {
                updated = make(updated.key, updated.value, updated.left,
                        delete(updated.right, key, order), updated.red);
            }
        }

        return fixUp(updated);
    }

    private static boolean isRedLeftLeft(Node<?, ?> node) {
        return node != null && isRed(node.left);
    }

    private static <K, V> Node<K, V> minimum(Node<K, V> node) {
        Node<K, V> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private static <K, V> Node<K, V> deleteMinimum(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }

        Node<K, V> updated = node;
        if (!isRed(updated.left) && !isRedLeftLeft(updated.left)) {
            updated = moveRedLeft(updated);
        }

        updated = make(updated.key, updated.value,
                deleteMinimum(updated.left), updated.right, updated.red);
        return fixUp(updated);
    }
}
