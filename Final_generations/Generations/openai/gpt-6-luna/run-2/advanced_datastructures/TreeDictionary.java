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
            Node<K, V> current = root;
            while (current != null) {
                int comparison = order.compare(key, current.key);
                if (comparison == 0) {
                    return current.value;
                }
                current = comparison < 0 ? current.left : current.right;
            }
            return null;
        }

        public Entry<K, V> entryAt(int index) {
            int count = nodeSize(root);
            if (index < 0 || index >= count) {
                throw new IndexOutOfBoundsException();
            }

            Node<K, V> current = root;
            int position = index;
            while (current != null) {
                int leftSize = nodeSize(current.left);
                if (position < leftSize) {
                    current = current.left;
                } else if (position == leftSize) {
                    return new Entry<K, V>(current.key, current.value);
                } else {
                    position -= leftSize + 1;
                    current = current.right;
                }
            }
            throw new IndexOutOfBoundsException();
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
    private final Object publicationLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        requireNonNull(order);
        this.order = order;
    }

    public V put(K key, V value) {
        requireNonNull(key);
        requireNonNull(value);

        while (true) {
            Node<K, V> base = root;
            ValueBox<V> previous = new ValueBox<V>();
            Node<K, V> updated = putNode(base, key, value, previous);
            if (updated != null && updated.red) {
                updated = recolor(updated, false);
            }

            synchronized (publicationLock) {
                if (root == base) {
                    root = updated;
                    return previous.value;
                }
            }
        }
    }

    public V get(K key) {
        requireNonNull(key);
        Node<K, V> current = root;
        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison == 0) {
                return current.value;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return null;
    }

    public V remove(K key) {
        requireNonNull(key);

        while (true) {
            Node<K, V> base = root;
            Node<K, V> found = find(base, key);
            if (found == null) {
                return null;
            }

            Node<K, V> updated = base;
            if (!isRed(updated.left) && !isRed(updated.right)) {
                updated = recolor(updated, true);
            }
            updated = deleteNode(updated, key);
            if (updated != null && updated.red) {
                updated = recolor(updated, false);
            }

            synchronized (publicationLock) {
                if (root == base) {
                    root = updated;
                    return found.value;
                }
            }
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
        Node<K, V> capturedRoot = root;
        int count = nodeSize(capturedRoot);
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException();
        }

        Node<K, V> current = capturedRoot;
        int position = index;
        while (current != null) {
            int leftSize = nodeSize(current.left);
            if (position < leftSize) {
                current = current.left;
            } else if (position == leftSize) {
                return new Entry<K, V>(current.key, current.value);
            } else {
                position -= leftSize + 1;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    public int rank(K key) {
        requireNonNull(key);
        Node<K, V> current = root;
        int result = 0;
        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += nodeSize(current.left) + 1;
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<K, V>(order, root);
    }

    private Node<K, V> find(Node<K, V> start, K key) {
        Node<K, V> current = start;
        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison == 0) {
                return current;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return null;
    }

    private Node<K, V> putNode(
            Node<K, V> node, K key, V value, ValueBox<V> previous) {
        if (node == null) {
            return new Node<K, V>(key, value, null, null, true);
        }

        int comparison = order.compare(key, node.key);
        Node<K, V> updated;
        if (comparison < 0) {
            updated = make(
                    node.key, node.value,
                    putNode(node.left, key, value, previous),
                    node.right, node.red);
        } else if (comparison > 0) {
            updated = make(
                    node.key, node.value,
                    node.left,
                    putNode(node.right, key, value, previous),
                    node.red);
        } else {
            previous.value = node.value;
            updated = make(node.key, value, node.left, node.right, node.red);
        }
        return balance(updated);
    }

    private Node<K, V> deleteNode(Node<K, V> node, K key) {
        int comparison = order.compare(key, node.key);

        if (comparison < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(leftOf(node.left))) {
                    node = moveRedLeft(node);
                }
                node = make(
                        node.key, node.value,
                        deleteNode(node.left, key),
                        node.right, node.red);
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            comparison = order.compare(key, node.key);
            if (comparison == 0 && node.right == null) {
                return null;
            }

            if (node.right != null) {
                if (!isRed(node.right) && !isRed(leftOf(node.right))) {
                    node = moveRedRight(node);
                }

                comparison = order.compare(key, node.key);
                if (comparison == 0) {
                    Node<K, V> successor = minimum(node.right);
                    node = make(
                            successor.key, successor.value,
                            node.left, deleteMinNode(node.right), node.red);
                } else {
                    node = make(
                            node.key, node.value,
                            node.left, deleteNode(node.right, key), node.red);
                }
            }
        }
        return balance(node);
    }

    private Node<K, V> deleteMinNode(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }

        if (!isRed(node.left) && !isRed(leftOf(node.left))) {
            node = moveRedLeft(node);
        }
        node = make(
                node.key, node.value,
                deleteMinNode(node.left), node.right, node.red);
        return balance(node);
    }

    private Node<K, V> minimum(Node<K, V> node) {
        Node<K, V> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private Node<K, V> moveRedLeft(Node<K, V> node) {
        node = flipColors(node);
        if (node.right != null && isRed(leftOf(node.right))) {
            Node<K, V> right = rotateRight(node.right);
            node = make(node.key, node.value, node.left, right, node.red);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<K, V> moveRedRight(Node<K, V> node) {
        node = flipColors(node);
        if (isRed(leftOf(node.left))) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<K, V> balance(Node<K, V> node) {
        if (isRed(node.right)) {
            node = rotateLeft(node);
        }
        if (isRed(node.left) && isRed(leftOf(node.left))) {
            node = rotateRight(node);
        }
        if (isRed(node.left) && isRed(node.right)) {
            node = flipColors(node);
        }
        return node;
    }

    private Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> newLeft = make(
                node.key, node.value, node.left, right.left, true);
        return make(right.key, right.value, newLeft, right.right, node.red);
    }

    private Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> newRight = make(
                node.key, node.value, left.right, node.right, true);
        return make(left.key, left.value, left.left, newRight, node.red);
    }

    private Node<K, V> flipColors(Node<K, V> node) {
        Node<K, V> left = node.left == null
                ? null : recolor(node.left, !node.left.red);
        Node<K, V> right = node.right == null
                ? null : recolor(node.right, !node.right.red);
        return make(node.key, node.value, left, right, !node.red);
    }

    private Node<K, V> recolor(Node<K, V> node, boolean red) {
        return make(node.key, node.value, node.left, node.right, red);
    }

    private Node<K, V> make(
            K key, V value, Node<K, V> left, Node<K, V> right, boolean red) {
        return new Node<K, V>(key, value, left, right, red);
    }

    private static <K, V> Node<K, V> leftOf(Node<K, V> node) {
        return node == null ? null : node.left;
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
