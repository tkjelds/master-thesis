interface Order<K> {
    int compare(K left, K right);
}

@TreeDictionary.ThreadSafe
public class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private final Order<K> order;
    private final Object commitLock = new Object();
    private volatile Node<K, V> root;

    public TreeDictionary(Order<K> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public V put(K key, V value) {
        requireKey(key);
        if (value == null) {
            throw new NullPointerException("value");
        }

        for (;;) {
            Node<K, V> base = root;
            Node<K, V> existing = find(base, key);
            Node<K, V> updated = putNode(base, key, value);
            if (isRed(updated)) {
                updated = color(updated, false);
            }

            synchronized (commitLock) {
                if (root == base) {
                    root = updated;
                    return existing == null ? null : existing.value;
                }
            }
        }
    }

    public V get(K key) {
        requireKey(key);
        Node<K, V> found = find(root, key);
        return found == null ? null : found.value;
    }

    public V remove(K key) {
        requireKey(key);

        for (;;) {
            Node<K, V> base = root;
            Node<K, V> existing = find(base, key);
            if (existing == null) {
                return null;
            }

            Node<K, V> prepared = base;
            if (!isRed(prepared.left) && !isRed(prepared.right)) {
                prepared = color(prepared, true);
            }
            Node<K, V> updated = deleteNode(prepared, key);
            if (updated != null && isRed(updated)) {
                updated = color(updated, false);
            }

            synchronized (commitLock) {
                if (root == base) {
                    root = updated;
                    return existing.value;
                }
            }
        }
    }

    public boolean containsKey(K key) {
        requireKey(key);
        return find(root, key) != null;
    }

    public int size() {
        return sizeOf(root);
    }

    public Entry<K, V> entryAt(int index) {
        Node<K, V> captured = root;
        if (index < 0 || index >= sizeOf(captured)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        return entryAtNode(captured, index);
    }

    public int rank(K key) {
        requireKey(key);
        Node<K, V> captured = root;
        int result = 0;
        Node<K, V> current = captured;
        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison < 0) {
                current = current.left;
            } else if (comparison > 0) {
                result += sizeOf(current.left) + 1;
                current = current.right;
            } else {
                return result + sizeOf(current.left);
            }
        }
        return result;
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<K, V>(order, root);
    }

    private void requireKey(K key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
    }

    private Node<K, V> find(Node<K, V> node, K key) {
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

    private Node<K, V> putNode(Node<K, V> node, K key, V value) {
        if (node == null) {
            return new Node<K, V>(key, value, null, null, true);
        }

        int comparison = order.compare(key, node.key);
        Node<K, V> updated;
        if (comparison < 0) {
            updated = node(node.key, node.value, putNode(node.left, key, value),
                    node.right, node.red);
        } else if (comparison > 0) {
            updated = node(node.key, node.value, node.left,
                    putNode(node.right, key, value), node.red);
        } else {
            updated = node(node.key, value, node.left, node.right, node.red);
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

    private Node<K, V> deleteNode(Node<K, V> node, K key) {
        Node<K, V> updated = node;
        int comparison = order.compare(key, updated.key);

        if (comparison < 0) {
            if (updated.left != null) {
                if (!isRed(updated.left) && !isRed(updated.left.left)) {
                    updated = moveRedLeft(updated);
                }
                updated = node(updated.key, updated.value,
                        deleteNode(updated.left, key), updated.right, updated.red);
            }
        } else {
            if (isRed(updated.left)) {
                updated = rotateRight(updated);
            }
            comparison = order.compare(key, updated.key);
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
                    updated = node(successor.key, successor.value, updated.left,
                            deleteMin(updated.right), updated.red);
                } else {
                    updated = node(updated.key, updated.value, updated.left,
                            deleteNode(updated.right, key), updated.red);
                }
            }
        }
        return balance(updated);
    }

    private Node<K, V> deleteMin(Node<K, V> node) {
        if (node.left == null) {
            return null;
        }
        Node<K, V> updated = node;
        if (!isRed(updated.left) && !isRed(updated.left.left)) {
            updated = moveRedLeft(updated);
        }
        updated = node(updated.key, updated.value, deleteMin(updated.left),
                updated.right, updated.red);
        return balance(updated);
    }

    private Node<K, V> minimum(Node<K, V> node) {
        Node<K, V> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private Node<K, V> moveRedLeft(Node<K, V> node) {
        Node<K, V> updated = flipColors(node);
        if (updated.right != null && isRed(updated.right.left)) {
            Node<K, V> right = rotateRight(updated.right);
            updated = node(updated.key, updated.value, updated.left, right, updated.red);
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
        Node<K, V> left = TreeDictionary.node(node.key, node.value, node.left,
                right.left, true);
        return TreeDictionary.node(right.key, right.value, left, right.right, node.red);
    }

    private Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> right = TreeDictionary.node(node.key, node.value, left.right,
                node.right, true);
        return TreeDictionary.node(left.key, left.value, left.left, right, node.red);
    }

    private Node<K, V> flipColors(Node<K, V> node) {
        return TreeDictionary.node(node.key, node.value, toggle(node.left),
                toggle(node.right), !node.red);
    }

    private Node<K, V> color(Node<K, V> node, boolean red) {
        return TreeDictionary.node(node.key, node.value, node.left, node.right, red);
    }

    private Node<K, V> toggle(Node<K, V> node) {
        return node == null ? null : color(node, !node.red);
    }

    private boolean isRed(Node<K, V> node) {
        return node != null && node.red;
    }

    private int sizeOf(Node<K, V> node) {
        return node == null ? 0 : node.size;
    }

    private Node<K, V> node(K key, V value, Node<K, V> left,
                            Node<K, V> right, boolean red) {
        return new Node<K, V>(key, value, left, right, red);
    }

    private static <K, V> Entry<K, V> entryAtNode(Node<K, V> node, int index) {
        Node<K, V> current = node;
        int remaining = index;
        while (current != null) {
            int leftSize = current.left == null ? 0 : current.left.size;
            if (remaining < leftSize) {
                current = current.left;
            } else if (remaining == leftSize) {
                return new Entry<K, V>(current.key, current.value);
            } else {
                remaining -= leftSize + 1;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException("index: " + index);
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
            this.size = 1 + (left == null ? 0 : left.size)
                    + (right == null ? 0 : right.size);
        }
    }

    public static final class Entry<K, V> {
        private final K key;
        private final V value;

        public Entry(K key, V value) {
            if (key == null) {
                throw new NullPointerException("key");
            }
            if (value == null) {
                throw new NullPointerException("value");
            }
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
            return root == null ? 0 : root.size;
        }

        public V get(K key) {
            if (key == null) {
                throw new NullPointerException("key");
            }
            Node<K, V> current = root;
            while (current != null) {
                int comparison = order.compare(key, current.key);
                if (comparison < 0) {
                    current = current.left;
                } else if (comparison > 0) {
                    current = current.right;
                } else {
                    return current.value;
                }
            }
            return null;
        }

        public Entry<K, V> entryAt(int index) {
            if (index < 0 || index >= size()) {
                throw new IndexOutOfBoundsException("index: " + index);
            }
            return TreeDictionary.entryAtNode(root, index);
        }
    }
}
