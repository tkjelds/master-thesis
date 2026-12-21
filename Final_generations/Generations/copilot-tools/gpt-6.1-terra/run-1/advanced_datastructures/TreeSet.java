interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
public final class TreeSet<T> {
    @interface ThreadSafe {}

    static final class Node<E> {
        final E item;
        final Node<E> left;
        final Node<E> right;
        final boolean red;
        final int count;

        Node(E item, boolean red, Node<E> left, Node<E> right) {
            this.item = item;
            this.red = red;
            this.left = left;
            this.right = right;
            this.count = 1 + count(left) + count(right);
        }
    }

    private final Order<T> order;
    // Writers wait for each other; readers and snapshots never acquire this lock.
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public boolean add(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> current = root;
            if (contains(current, item, order)) {
                return false;
            }
            if (count(current) == Integer.MAX_VALUE) {
                throw new IllegalStateException("Tree is too large");
            }
            root = color(insert(current, item, order), false);
            return true;
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> current = root;
            if (!contains(current, item, order)) {
                return false;
            }
            if (!isRed(current.left) && !isRed(current.right)) {
                current = color(current, true);
            }
            current = delete(current, item, order);
            root = current == null ? null : color(current, false);
            return true;
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        return contains(root, item, order);
    }

    public int size() {
        return count(root);
    }

    public T get(int index) {
        return get(root, index);
    }

    public int rank(T item) {
        requireItem(item);
        Node<T> node = root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison <= 0) {
                node = node.left;
            } else {
                result += count(node.left) + 1;
                node = node.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(root, order);
    }

    static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    static int count(Node<?> node) {
        return node == null ? 0 : node.count;
    }

    static <E> boolean contains(Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) {
                return true;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return false;
    }

    static <E> E get(Node<E> node, int index) {
        if (index < 0 || index >= count(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (true) {
            int leftCount = count(node.left);
            if (index < leftCount) {
                node = node.left;
            } else if (index == leftCount) {
                return node.item;
            } else {
                index -= leftCount + 1;
                node = node.right;
            }
        }
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> color(Node<E> node, boolean red) {
        return new Node<E>(node.item, red, node.left, node.right);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> left = new Node<E>(node.item, true, node.left, right.left);
        return new Node<E>(right.item, node.red, left, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> right = new Node<E>(node.item, true, left.right, node.right);
        return new Node<E>(left.item, node.red, left.left, right);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        return new Node<E>(node.item, !node.red,
                color(node.left, !node.left.red),
                color(node.right, !node.right.red));
    }

    private static <E> Node<E> insert(Node<E> node, E item, Order<E> order) {
        if (node == null) {
            return new Node<E>(item, true, null, null);
        }
        if (order.compare(item, node.item) < 0) {
            node = new Node<E>(node.item, node.red,
                    insert(node.left, item, order), node.right);
        } else {
            node = new Node<E>(node.item, node.red,
                    node.left, insert(node.right, item, order));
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

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (isRed(node.right.left)) {
            Node<E> right = rotateRight(node.right);
            node = new Node<E>(node.item, node.red, node.left, right);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        node = flipColors(node);
        if (isRed(node.left.left)) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> balance(Node<E> node) {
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

    private static <E> Node<E> deleteMin(Node<E> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<E>(node.item, node.red, deleteMin(node.left), node.right);
        return balance(node);
    }

    private static <E> Node<E> delete(Node<E> node, E item, Order<E> order) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<E>(node.item, node.red,
                    delete(node.left, item, order), node.right);
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            if (order.compare(item, node.item) == 0 && node.right == null) {
                return null;
            }
            if (!isRed(node.right) && !isRed(node.right.left)) {
                node = moveRedRight(node);
            }
            if (order.compare(item, node.item) == 0) {
                Node<E> successor = node.right;
                while (successor.left != null) {
                    successor = successor.left;
                }
                node = new Node<E>(successor.item, node.red,
                        node.left, deleteMin(node.right));
            } else {
                node = new Node<E>(node.item, node.red,
                        node.left, delete(node.right, item, order));
            }
        }
        return balance(node);
    }
}

@Snapshot.ThreadSafe
final class Snapshot<T> {
    @interface ThreadSafe {}

    private final TreeSet.Node<T> root;
    private final Order<T> order;

    Snapshot(TreeSet.Node<T> root, Order<T> order) {
        this.root = root;
        this.order = order;
    }

    public int size() {
        return TreeSet.count(root);
    }

    public T get(int index) {
        return TreeSet.get(root, index);
    }

    public boolean contains(T item) {
        TreeSet.requireItem(item);
        return TreeSet.contains(root, item, order);
    }
}
