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
            requireNonNull(key, "key");
            Node<K, V> node = find(root, key, order);
            return node == null ? null : node.value;
        }

        public Entry<K, V> entryAt(int index) {
            checkIndex(index, nodeSize(root));
            Node<K, V> node = root;
            int remaining = index;
            while (node != null) {
                int leftSize = nodeSize(node.left);
                if (remaining < leftSize) {
                    node = node.left;
                } else if (remaining == leftSize) {
                    return new Entry<K, V>(node.key, node.value);
                } else {
                    remaining -= leftSize + 1;
                    node = node.right;
                }
            }
            throw new IndexOutOfBoundsException();
        }
    }

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private final Order<K> order;
    private volatile State<K, V> current;

    public TreeDictionary(Order<K> order) {
        this.order = requireNonNull(order, "order");
        this.current = new State<K, V>(null);
    }

    public V put(K key, V value) {
        requireNonNull(key, "key");
        requireNonNull(value, "value");

        for (;;) {
            State<K, V> observed = current;
            Node<K, V> previousNode = find(observed.root, key, order);
            Node<K, V> newRoot = insert(observed.root, key, value, order);
            newRoot = recolor(newRoot, BLACK);

            synchronized (observed) {
                if (current == observed) {
                    current = new State<K, V>(newRoot);
                    return previousNode == null ? null : previousNode.value;
                }
            }
        }
    }

    public V get(K key) {
        requireNonNull(key, "key");
        State<K, V> observed = current;
        Node<K, V> node = find(observed.root, key, order);
        return node == null ? null : node.value;
    }

    public V remove(K key) {
        requireNonNull(key, "key");

        for (;;) {
            State<K, V> observed = current;
            Node<K, V> previousNode = find(observed.root, key, order);
            if (previousNode == null) {
                return null;
            }

            Node<K, V> root = observed.root;
            if (!isRed(root.left) && !isRed(root.right)) {
                root = recolor(root, RED);
            }
            Node<K, V> newRoot = delete(root, key, order);
            if (newRoot != null) {
                newRoot = recolor(newRoot, BLACK);
            }

            synchronized (observed) {
                if (current == observed) {
                    current = new State<K, V>(newRoot);
                    return previousNode.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        requireNonNull(key, "key");
        State<K, V> observed = current;
        return find(observed.root, key, order) != null;
    }

    public int size() {
        State<K, V> observed = current;
        return nodeSize(observed.root);
    }

    public Entry<K, V> entryAt(int index) {
        State<K, V> observed = current;
        checkIndex(index, nodeSize(observed.root));

        Node<K, V> node = observed.root;
        int remaining = index;
        while (node != null) {
            int leftSize = nodeSize(node.left);
            if (remaining < leftSize) {
                node = node.left;
            } else if (remaining == leftSize) {
                return new Entry<K, V>(node.key, node.value);
            } else {
                remaining -= leftSize + 1;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    public int rank(K key) {
        requireNonNull(key, "key");
        State<K, V> observed = current;
        Node<K, V> node = observed.root;
        int result = 0;

        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                result += nodeSize(node.left) + 1;
                node = node.right;
            } else {
                return result + nodeSize(node.left);
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        State<K, V> observed = current;
        return new Snapshot<K, V>(order, observed.root);
    }

    private static final class State<K, V> {
        private final Node<K, V> root;

        private State(Node<K, V> root) {
            this.root = root;
        }
    }

    private static final class Node<K, V> {
        private final K key;
        private final V value;
        private final boolean red;
        private final Node<K, V> left;
        private final Node<K, V> right;
        private final int size;

        private Node(K key, V value, boolean red, Node<K, V> left, Node<K, V> right) {
            this.key = key;
            this.value = value;
            this.red = red;
            this.left = left;
            this.right = right;
            this.size = 1 + nodeSize(left) + nodeSize(right);
        }
    }

    private static <K, V> int nodeSize(Node<K, V> node) {
        return node == null ? 0 : node.size;
    }

    private static <K, V> boolean isRed(Node<K, V> node) {
        return node != null && node.red;
    }

    private static <K, V> Node<K, V> recolor(Node<K, V> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<K, V>(node.key, node.value, red, node.left, node.right);
    }

    private static <K, V> Node<K, V> find(
            Node<K, V> root, K key, Order<K> order) {
        Node<K, V> node = root;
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
            return new Node<K, V>(key, value, RED, null, null);
        }

        int comparison = order.compare(key, node.key);
        Node<K, V> updated;
        if (comparison < 0) {
            updated = new Node<K, V>(
                    node.key, node.value, node.red,
                    insert(node.left, key, value, order), node.right);
        } else if (comparison > 0) {
            updated = new Node<K, V>(
                    node.key, node.value, node.red,
                    node.left, insert(node.right, key, value, order));
        } else {
            updated = new Node<K, V>(
                    node.key, value, node.red, node.left, node.right);
        }
        return balanceAfterInsert(updated);
    }

    private static <K, V> Node<K, V> balanceAfterInsert(Node<K, V> node) {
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

    private static <K, V> Node<K, V> delete(
            Node<K, V> node, K key, Order<K> order) {
        if (order.compare(key, node.key) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = new Node<K, V>(
                        node.key, node.value, node.red,
                        delete(node.left, key, order), node.right);
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            int comparison = order.compare(key, node.key);
            if (comparison == 0 && node.right == null) {
                return null;
            }

            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }

                comparison = order.compare(key, node.key);
                if (comparison == 0) {
                    Node<K, V> successor = minimum(node.right);
                    node = new Node<K, V>(
                            successor.key, successor.value, node.red,
                            node.left, deleteMinimum(node.right));
                } else {
                    node = new Node<K, V>(
                            node.key, node.value, node.red,
                            node.left, delete(node.right, key, order));
                }
            }
        }
        return balanceAfterDelete(node);
    }

    private static <K, V> Node<K, V> deleteMinimum(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<K, V>(
                node.key, node.value, node.red,
                deleteMinimum(node.left), node.right);
        return balanceAfterDelete(node);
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
            node = new Node<K, V>(
                    node.key, node.value, node.red, node.left, right);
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

    private static <K, V> Node<K, V> balanceAfterDelete(Node<K, V> node) {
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
        Node<K, V> left = node.left == null
                ? null : recolor(node.left, !node.left.red);
        Node<K, V> right = node.right == null
                ? null : recolor(node.right, !node.right.red);
        return new Node<K, V>(
                node.key, node.value, !node.red, left, right);
    }

    private static void checkIndex(int index, int size) {
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }
    }

    private static <T> T requireNonNull(T value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
        return value;
    }
}
