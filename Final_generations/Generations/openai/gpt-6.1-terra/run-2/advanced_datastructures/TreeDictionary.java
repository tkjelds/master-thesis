interface Order<K> {
    int compare(K left, K right);
}

@TreeDictionary.ThreadSafe
public class TreeDictionary<K, V> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private final Order<K> order;
    private final Object publicationLock = new Object();
    private volatile Node<K, V> root;

    // Protected by publicationLock. Readers never acquire this lock.
    private boolean writerReserved;

    public TreeDictionary(Order<K> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public V put(K key, V value) {
        if (key == null || value == null) {
            throw new NullPointerException();
        }
        return update(key, value, false);
    }

    public V get(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        Node<K, V> found = find(root, key, order);
        return found == null ? null : found.value;
    }

    public V remove(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        return update(key, null, true);
    }

    public boolean containsKey(K key) {
        if (key == null) {
            throw new NullPointerException();
        }
        return find(root, key, order) != null;
    }

    public int size() {
        return count(root);
    }

    public Entry<K, V> entryAt(int index) {
        return entryAtRoot(root, index);
    }

    public int rank(K key) {
        if (key == null) {
            throw new NullPointerException();
        }

        Node<K, V> current = root;
        int result = 0;
        while (current != null) {
            int comparison = order.compare(key, current.key);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += 1 + count(current.left);
                current = current.right;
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
                throw new NullPointerException();
            }
            Node<K, V> found = find(root, key, order);
            return found == null ? null : found.value;
        }

        public Entry<K, V> entryAt(int index) {
            return entryAtRoot(root, index);
        }
    }

    private static final class Node<K, V> {
        final K key;
        final V value;
        final Node<K, V> left;
        final Node<K, V> right;
        final boolean color;
        final int count;

        Node(K key, V value, Node<K, V> left, Node<K, V> right,
             boolean color) {
            this.key = key;
            this.value = value;
            this.left = left;
            this.right = right;
            this.color = color;
            this.count = 1 + count(left) + count(right);
        }
    }

    private static final class Change<K, V> {
        final Node<K, V> root;
        final V previous;
        final boolean modified;

        Change(Node<K, V> root, V previous, boolean modified) {
            this.root = root;
            this.previous = previous;
            this.modified = modified;
        }
    }

    /*
     * Writers normally construct their new trees concurrently and only
     * synchronize to publish. After a conflict, one writer reserves
     * publication and recomputes; other writers wait without spinning.
     * An absent removal never waits for a mapping to appear.
     */
    private V update(K key, V value, boolean remove) {
        Node<K, V> base = root;
        Change<K, V> change = makeChange(base, key, value, remove);

        if (!change.modified) {
            return change.previous;
        }

        synchronized (publicationLock) {
            awaitWriter();
            if (root == base) {
                root = change.root;
                return change.previous;
            }
            writerReserved = true;
            base = root;
        }

        try {
            change = makeChange(base, key, value, remove);
            synchronized (publicationLock) {
                if (change.modified) {
                    root = change.root;
                }
            }
            return change.previous;
        } finally {
            synchronized (publicationLock) {
                writerReserved = false;
                publicationLock.notifyAll();
            }
        }
    }

    // Called with publicationLock held. Preserve interruption without spinning.
    private void awaitWriter() {
        boolean interrupted = false;
        while (writerReserved) {
            try {
                publicationLock.wait();
            } catch (InterruptedException exception) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private Change<K, V> makeChange(
            Node<K, V> base, K key, V value, boolean remove) {
        Node<K, V> existing = find(base, key, order);
        V previous = existing == null ? null : existing.value;

        if (remove) {
            if (existing == null) {
                return new Change<K, V>(base, null, false);
            }
            Node<K, V> work = base;
            if (!isRed(work.left) && !isRed(work.right)) {
                work = withColor(work, RED);
            }
            work = delete(work, key);
            if (work != null) {
                work = withColor(work, BLACK);
            }
            return new Change<K, V>(work, previous, true);
        }

        Node<K, V> work = insert(base, key, value);
        work = withColor(work, BLACK);
        return new Change<K, V>(work, previous, true);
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

    private static <K, V> Entry<K, V> entryAtRoot(
            Node<K, V> root, int index) {
        if (index < 0 || index >= count(root)) {
            throw new IndexOutOfBoundsException();
        }
        Node<K, V> node = root;
        while (true) {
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
    }

    private static <K, V> int count(Node<K, V> node) {
        return node == null ? 0 : node.count;
    }

    private static <K, V> boolean isRed(Node<K, V> node) {
        return node != null && node.color == RED;
    }

    private static <K, V> Node<K, V> withColor(
            Node<K, V> node, boolean color) {
        if (node.color == color) {
            return node;
        }
        return new Node<K, V>(
                node.key, node.value, node.left, node.right, color);
    }

    private static <K, V> Node<K, V> rotateLeft(Node<K, V> node) {
        Node<K, V> right = node.right;
        Node<K, V> newLeft = new Node<K, V>(
                node.key, node.value, node.left, right.left, RED);
        return new Node<K, V>(
                right.key, right.value, newLeft, right.right, node.color);
    }

    private static <K, V> Node<K, V> rotateRight(Node<K, V> node) {
        Node<K, V> left = node.left;
        Node<K, V> newRight = new Node<K, V>(
                node.key, node.value, left.right, node.right, RED);
        return new Node<K, V>(
                left.key, left.value, left.left, newRight, node.color);
    }

    private static <K, V> Node<K, V> flipColors(Node<K, V> node) {
        Node<K, V> left = node.left == null
                ? null : withColor(node.left, !node.left.color);
        Node<K, V> right = node.right == null
                ? null : withColor(node.right, !node.right.color);
        return new Node<K, V>(
                node.key, node.value, left, right, !node.color);
    }

    private Node<K, V> insert(Node<K, V> node, K key, V value) {
        if (node == null) {
            return new Node<K, V>(key, value, null, null, RED);
        }

        int comparison = order.compare(key, node.key);
        if (comparison < 0) {
            node = new Node<K, V>(
                    node.key, node.value, insert(node.left, key, value),
                    node.right, node.color);
        } else if (comparison > 0) {
            node = new Node<K, V>(
                    node.key, node.value, node.left,
                    insert(node.right, key, value), node.color);
        } else {
            // Preserve the original representative for comparison-equal keys.
            node = new Node<K, V>(
                    node.key, value, node.left, node.right, node.color);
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
                    node.key, node.value, node.left, newRight, node.color);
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
        node = new Node<K, V>(
                node.key, node.value, deleteMinimum(node.left),
                node.right, node.color);
        return balance(node);
    }

    private Node<K, V> delete(Node<K, V> node, K key) {
        if (order.compare(key, node.key) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = new Node<K, V>(
                        node.key, node.value, delete(node.left, key),
                        node.right, node.color);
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
                    node = new Node<K, V>(
                            successor.key, successor.value, node.left,
                            deleteMinimum(node.right), node.color);
                } else {
                    node = new Node<K, V>(
                            node.key, node.value, node.left,
                            delete(node.right, key), node.color);
                }
            }
        }
        return balance(node);
    }
}
