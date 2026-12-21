interface Order<K> {
    int compare(K left, K right);
}

@Entry.ThreadSafe
class Entry<K, V> {
    @interface ThreadSafe {}

    private final K key;
    private final V value;

    public Entry(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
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

@Snapshot.ThreadSafe
class Snapshot<K, V> {
    @interface ThreadSafe {}

    private final int size;
    private final TreeDictionary<K, V> tree;

    public Snapshot(TreeDictionary<K, V> tree) {
        this.size = tree.size;
        this.tree = tree.root != null ? new TreeDictionary<>(tree.root) : null;
    }

    public int size() {
        return size;
    }

    public V get(K key) {
        if (tree == null) return null;
        return tree.find(key);
    }

    public Entry<K, V> entryAt(int index) {
        if (tree == null || index < 0 || index >= size) throw new IndexOutOfBoundsException();
        return tree.entryAt(index);
    }
}

@TreeDictionary.ThreadSafe
class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private final Order<K> order;
    private Node root = null;
    private int size = 0;

    public TreeDictionary(Order<K> order) {
        this.order = order;
    }

    private static class Node<K, V> {
        K key;
        V value;
        Node<K, V> left = null;
        Node<K, V> right = null;
        Node<K, V> parent = null;
        boolean isRed = true;

        Node(K key, V value) {
            this.key = key;
            this.value = value;
        }
    }

    private boolean isRed(Node n) {
        return (n == null) ? false : n.isRed;
    }

    private Node<K, V> rotateLeft(Node node) {
        Node right = node.right;
        node.right = right.left;

        if (right.left != null) {
            right.left.parent = node;
        }

        right.parent = node.parent;

        if (node.parent == null) {
            root = right;
        } else if (node == node.parent.left) {
            node.parent.left = right;
        } else {
            node.parent.right = right;
        }

        right.left = node;
        node.parent = right;

        return right;
    }

    private Node<K, V> rotateRight(Node node) {
        Node left = node.left;
        node.left = left.right;

        if (left.right != null) {
            left.right.parent = node;
        }

        left.parent = node.parent;

        if (node.parent == null) {
            root = left;
        } else if (node == node.parent.right) {
            node.parent.right = left;
        } else {
            node.parent.left = left;
        }

        left.right = node;
        node.parent = left;

        return left;
    }

    private void flipColors(Node node) {
        node.isRed = !node.isRed;
        node.left.isRed = !node.left.isRed;
        node.right.isRed = !node.right.isRed;
    }

    private Node<K, V> insert(Node node, K key, V value) {
        if (node == null) return new Node<>(key, value);

        int cmp = order.compare(key, node.key);
        if (cmp < 0) {
            Node<K, V> left = insert(node.left, key, value);
            node.left = left;
            left.parent = node;
        } else if (cmp > 0) {
            Node<K, V> right = insert(node.right, key, value);
            node.right = right;
            right.parent = node;
        } else {
            V oldValue = node.value;
            node.value = value;
            return node; // Duplicate key, replace the value
        }

        if (isRed(node.right) && !isRed(node.left)) {
            node = rotateLeft(node);
        }
        if (isRed(node.left) && isRed(node.left.left)) {
            node = rotateRight(node);
        }
        if (isRed(node.left) && isRed(node.right)) {
            flipColors(node);
        }

        return node;
    }

    private Node<K, V> balance(Node node) {
        if (isRed(node.right)) node = rotateLeft(node);
        if (isRed(node.left) && isRed(node.left.left)) node = rotateRight(node);
        if (isRed(node.left) && isRed(node.right)) flipColors(node);

        return node;
    }

    public V put(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();
        root = insert(root, key, value);
        root.isRed = false;
        size++;
        return null; // Return the previous value or null if absent
    }

    private V find(K key) {
        Node<K, V> current = root;
        while (current != null) {
            int cmp = order.compare(key, current.key);
            if (cmp < 0) current = current.left;
            else if (cmp > 0) current = current.right;
            else return current.value; // Found the key
        }
        return null; // Key not found
    }

    private Node<K, V> getMinNode(Node node) {
        while (node.left != null) node = node.left;
        return node;
    }

    private Node<K, V> delete(Node node, K key) {
        if (key == null) throw new NullPointerException();
        if (node == null) return node;

        int cmp = order.compare(key, node.key);
        if (cmp < 0) {
            node.left = delete(node.left, key);
        } else if (cmp > 0) {
            node.right = delete(node.right, key);
        } else {
            if (node.left == null) return node.right;
            if (node.right == null) return node.left;

            Node<K, V> successor = getMinNode(node.right);
            node.key = successor.key;
            node.value = successor.value;
            node.right = delete(node.right, successor.key);
        }

        if (node == null) return node;

        node = balance(node);

        return node;
    }

    public V remove(K key) {
        if (key == null) throw new NullPointerException();
        V oldValue = find(key);
        if (oldValue != null) {
            root = delete(root, key);
            size--;
        }
        return oldValue;
    }

    public boolean containsKey(K key) {
        if (key == null) throw new NullPointerException();
        return find(key) != null;
    }

    public int size() {
        return size;
    }

    private Entry<K, V> entryAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        Node<K, V> current = root;
        int count = 0;
        while (current != null) {
            int leftSize = size(current.left);
            if (index < leftSize) {
                current = current.left;
            } else if (index == leftSize) {
                return new Entry<>(current.key, current.value);
            } else {
                index -= leftSize + 1;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    private int size(Node node) {
        if (node == null) return 0;
        return size(node.left) + size(node.right) + 1;
    }

    private int rank(K key) {
        Node<K, V> current = root;
        int count = 0;
        while (current != null) {
            int cmp = order.compare(key, current.key);
            if (cmp < 0) {
                current = current.left;
            } else if (cmp > 0) {
                count += size(current.left) + 1;
                current = current.right;
            } else {
                return count; // Key found
            }
        }
        return count; // Key not found, return the number of keys smaller than key
    }

    public Snapshot<K, V> snapshot() {
        return new Snapshot<>(this);
    }
}
