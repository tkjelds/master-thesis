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

    public TreeDictionary(Order<K> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public V put(K key, V value) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        if (value == null) {
            throw new NullPointerException("value");
        }

        synchronized (writeLock) {
            Node<K, V> oldRoot = root;
            Node<K, V> existing = find(oldRoot, key, order);
            Node<K, V> newRoot = insert(oldRoot, key, value, order);
            root = withColor(newRoot, BLACK);
            return existing == null ? null : existing.value;
        }
    }

    public V get(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        Node<K, V> found = find(root, key, order);
        return found == null ? null : found.value;
    }

    public V remove(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }

        synchronized (writeLock) {
            Node<K, V> oldRoot = root;
            Node<K, V> existing = find(oldRoot, key, order);
            if (existing == null) {
                return null;
            }

            Node<K, V> workingRoot = oldRoot;
            if (!isRed(workingRoot.left) && !isRed(workingRoot.right)) {
                workingRoot = withColor(workingRoot, RED);
            }
            Node<K, V> newRoot = delete(workingRoot, key, order);
            if (newRoot != null) {
                newRoot = withColor(newRoot, BLACK);
            }
            root = newRoot;
            return existing.value;
        }
    }

    public boolean containsKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        return find(root, key, order) != null;
    }

    public int size() {
        return count(root);
    }

    public Entry<K, V> entryAt(int index) {
        return entryAtNode(root, index);
    }

    public int rank(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }

        Node<K, V> node = root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison <= 0) {
                node = node.left;
            } else {
                result += count(node.left) + 1;
                node = node.right;
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<K, V>(root, order);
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
        private final Node<K, V> root;
        private final Order<K> order;

        private Snapshot(Node<K, V> root, Order<K> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return count(root);
        }

        public V get(K key) {
            if (key == null) {
                throw new NullPointerException("key");
            }
            Node<K, V> found = find(root, key, order);
            return found == null ? null : found.value;
        }

        public Entry<K, V> entryAt(int index) {
            return entryAtNode(root, index);
        }
    }

    private static final class Node<K, V> {
        final K key;
        final V value;
        final boolean color;
        final Node<K, V> left;
        final Node<K, V> right;
        final int count;

        Node(K key, V value, boolean color, Node<K, V> left, Node<K, V> right) {
            long total = 1L + count(left) + count(right);
            if (total > 2147483647L) {
                throw new IllegalStateException("tree is too large");
            }
            this.key = key;
            this.value = value;
            this.color = color;
            this.left = left;
            this.right = right;
            this.count = (int) total;
        }
    }

    private static <K, V> int count(Node<K, V> node) {
        return node == null ? 0 : node.count;
    }

    private static <K, V> boolean isRed(Node<K, V> node) {
        return node != null && node.color == RED;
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

    private static <K, V> Entry<K, V> entryAtNode(Node<K, V> node, int index) {
        if (index < 0 || index >= count(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (node != null) {
            int leftCount = count(node.left);
            if (index < leftCount) {
                node = node.left;
            } else if (index == leftCount) {
                return new Entry<K, V>(node.key, node.value);
            } else {
                index -= leftCount + 1;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    private static <K, V> Node<K, V> withColor(Node<K, V> node, boolean color) {
        if (node.color == color) {
            return node;
        }
        return new Node<K, V>(node.key, node.value, color, node.left, node.right);
    }

    private static <K, V> Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> newLeft = new Node<K, V>(
                node.key, node.value, RED, node.left, right.left);
        return new Node<K, V>(
                right.key, right.value, node.color, newLeft, right.right);
    }

    private static <K, V> Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> newRight = new Node<K, V>(
                node.key, node.value, RED, left.right, node.right);
        return new Node<K, V>(
                left.key, left.value, node.color, left.left, newRight);
    }

    private static <K, V> Node<K, V> flipColors(Node<K, V> node) {
        Node<K, V> left = withColor(node.left, !node.left.color);
        Node<K, V> right = withColor(node.right, !node.right.color);
        return new Node<K, V>(node.key, node.value, !node.color, left, right);
    }

    private static <K, V> Node<K, V> insert(
            Node<K, V> node, K key, V value, Order<K> order) {
        if (node == null) {
            return new Node<K, V>(key, value, RED, null, null);
        }

        int comparison = order.compare(key, node.key);
        if (comparison < 0) {
            node = new Node<K, V>(node.key, node.value, node.color,
                    insert(node.left, key, value, order), node.right);
        } else if (comparison > 0) {
            node = new Node<K, V>(node.key, node.value, node.color,
                    node.left, insert(node.right, key, value, order));
        } else {
            node = new Node<K, V>(
                    node.key, value, node.color, node.left, node.right);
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
            node = new Node<K, V>(
                    node.key, node.value, node.color, node.left, right);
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

    private static <K, V> Node<K, V> minimum(Node<K, V> node) {
        while (node.left != null) {
            node = node.left;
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
        node = new Node<K, V>(node.key, node.value, node.color,
                deleteMin(node.left), node.right);
        return balance(node);
    }

    private static <K, V> Node<K, V> delete(
            Node<K, V> node, K key, Order<K> order) {
        if (order.compare(key, node.key) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<K, V>(node.key, node.value, node.color,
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
                node = new Node<K, V>(successor.key, successor.value, node.color,
                        node.left, deleteMin(node.right));
            } else {
                node = new Node<K, V>(node.key, node.value, node.color,
                        node.left, delete(node.right, key, order));
            }
        }
        return balance(node);
    }
}
