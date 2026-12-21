interface Order<T> {
    int compare(T left, T right);
}

interface Snapshot<T> {
    int size();
    T get(int index);
    boolean contains(T item);
}

@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    private static final class Node<E> {
        final E item;
        final boolean red;
        final Node<E> left;
        final Node<E> right;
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
    private final Object writerLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    /*
     * Writers are serialized by writerLock. Readers and snapshot creation
     * never acquire it: they operate on one immutable root obtained through
     * the volatile field. No operation waits for an element or a capacity.
     */
    public boolean add(T item) {
        requireItem(item);
        synchronized (writerLock) {
            Node<T> current = root;
            if (containsIn(current, item, order)) {
                return false;
            }
            Node<T> updated = insert(current, item);
            root = withColor(updated, false);
            return true;
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writerLock) {
            Node<T> current = root;
            if (!containsIn(current, item, order)) {
                return false;
            }

            if (!isRed(current.left) && !isRed(current.right)) {
                current = withColor(current, true);
            }
            Node<T> updated = delete(current, item);
            if (updated != null) {
                updated = withColor(updated, false);
            }
            root = updated;
            return true;
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        Node<T> current = root;
        return containsIn(current, item, order);
    }

    public int size() {
        Node<T> current = root;
        return count(current);
    }

    public T get(int index) {
        Node<T> current = root;
        return getFrom(current, index);
    }

    public int rank(T item) {
        requireItem(item);
        Node<T> current = root;
        int result = 0;

        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += 1 + count(current.left);
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        Node<T> current = root;
        return new SnapshotView<T>(current, order);
    }

    private static final class SnapshotView<E> implements Snapshot<E> {
        private final Node<E> root;
        private final Order<E> order;

        SnapshotView(Node<E> root, Order<E> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return count(root);
        }

        public E get(int index) {
            return getFrom(root, index);
        }

        public boolean contains(E item) {
            requireItem(item);
            return containsIn(root, item, order);
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private static int count(Node<?> node) {
        return node == null ? 0 : node.count;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> boolean containsIn(
            Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) {
                return true;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return false;
    }

    private static <E> E getFrom(Node<E> node, int index) {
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

    private static <E> Node<E> withColor(Node<E> node, boolean red) {
        if (node.red == red) {
            return node;
        }
        return new Node<E>(node.item, red, node.left, node.right);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft =
                new Node<E>(node.item, true, node.left, right.left);
        return new Node<E>(right.item, node.red, newLeft, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight =
                new Node<E>(node.item, true, left.right, node.right);
        return new Node<E>(left.item, node.red, left.left, newRight);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = node.left;
        Node<E> right = node.right;
        if (left != null) {
            left = withColor(left, !left.red);
        }
        if (right != null) {
            right = withColor(right, !right.red);
        }
        return new Node<E>(node.item, !node.red, left, right);
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, true, null, null);
        }

        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            node = new Node<T>(
                    node.item, node.red, insert(node.left, item), node.right);
        } else if (comparison > 0) {
            node = new Node<T>(
                    node.item, node.red, node.left, insert(node.right, item));
        } else {
            return node;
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
        if (node.right != null && isRed(node.right.left)) {
            Node<E> newRight = rotateRight(node.right);
            node = new Node<E>(node.item, node.red, node.left, newRight);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        node = flipColors(node);
        if (node.left != null && isRed(node.left.left)) {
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

    private static <E> Node<E> minimum(Node<E> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private static <E> Node<E> deleteMinimum(Node<E> node) {
        if (node.left == null) {
            return null;
        }

        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<E>(
                node.item, node.red, deleteMinimum(node.left), node.right);
        return balance(node);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<T>(
                    node.item, node.red, delete(node.left, item), node.right);
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            int comparison = order.compare(item, node.item);
            if (comparison == 0 && node.right == null) {
                return null;
            }

            if (!isRed(node.right) && !isRed(node.right.left)) {
                node = moveRedRight(node);
            }

            comparison = order.compare(item, node.item);
            if (comparison == 0) {
                Node<T> successor = minimum(node.right);
                node = new Node<T>(
                        successor.item, node.red, node.left,
                        deleteMinimum(node.right));
            } else {
                node = new Node<T>(
                        node.item, node.red, node.left,
                        delete(node.right, item));
            }
        }
        return balance(node);
    }
}
