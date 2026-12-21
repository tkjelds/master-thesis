interface Order<T> {
    int compare(T left, T right);
}

@TreeBag.ThreadSafe
public class TreeBag<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E item;
        final int count;
        final boolean color;
        final Node<E> left;
        final Node<E> right;
        final int total;
        final int distinct;

        Node(E item, int count, boolean color, Node<E> left, Node<E> right) {
            this.item = item;
            this.count = count;
            this.color = color;
            this.left = left;
            this.right = right;
            this.total = count + total(left) + total(right);
            this.distinct = 1 + distinct(left) + distinct(right);
        }
    }

    private final Order<T> order;
    private final Object writerLock = new Object();
    private volatile Node<T> root;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    /*
     * Writers wait for the per-instance writer monitor. Readers and snapshots
     * never acquire it: they use one immutable root captured by a volatile read.
     * No operation waits for an element or for capacity.
     */
    public void add(T item) {
        requireItem(item);
        synchronized (writerLock) {
            Node<T> current = root;
            if (total(current) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size overflow");
            }
            Node<T> updated = insert(current, item);
            root = withColor(updated, BLACK);
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writerLock) {
            Node<T> current = root;
            int occurrences = findCount(current, item, order);
            if (occurrences == 0) {
                return false;
            }

            Node<T> updated;
            if (occurrences > 1) {
                updated = decrement(current, item);
            } else {
                if (!isRed(current.left) && !isRed(current.right)) {
                    current = withColor(current, RED);
                }
                updated = delete(current, item);
                if (updated != null) {
                    updated = withColor(updated, BLACK);
                }
            }
            root = updated;
            return true;
        }
    }

    public int count(T item) {
        requireItem(item);
        Node<T> current = root;
        return findCount(current, item, order);
    }

    public int size() {
        Node<T> current = root;
        return total(current);
    }

    public int distinctSize() {
        Node<T> current = root;
        return distinct(current);
    }

    public T get(int index) {
        Node<T> current = root;
        return select(current, index);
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
                result += total(current.left) + current.count;
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        Node<T> current = root;
        return new Snapshot<T>(current, order);
    }

    public static final class Snapshot<E> {
        private final Node<E> root;
        private final Order<E> order;

        private Snapshot(Node<E> root, Order<E> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return total(root);
        }

        public int distinctSize() {
            return distinct(root);
        }

        public int count(E item) {
            requireItem(item);
            return findCount(root, item, order);
        }

        public E get(int index) {
            return select(root, index);
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private static int total(Node<?> node) {
        return node == null ? 0 : node.total;
    }

    private static int distinct(Node<?> node) {
        return node == null ? 0 : node.distinct;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.color == RED;
    }

    private static <E> Node<E> leftOf(Node<E> node) {
        return node == null ? null : node.left;
    }

    private static <E> Node<E> withColor(Node<E> node, boolean color) {
        if (node == null || node.color == color) {
            return node;
        }
        return new Node<E>(node.item, node.count, color, node.left, node.right);
    }

    private static <E> int findCount(Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                node = node.right;
            } else {
                return node.count;
            }
        }
        return 0;
    }

    private static <E> E select(Node<E> node, int index) {
        if (index < 0 || index >= total(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (node != null) {
            int leftTotal = total(node.left);
            if (index < leftTotal) {
                node = node.left;
            } else if (index - leftTotal < node.count) {
                return node.item;
            } else {
                index -= leftTotal + node.count;
                node = node.right;
            }
        }
        throw new AssertionError();
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(
                node.item, node.count, RED, node.left, right.left);
        return new Node<E>(
                right.item, right.count, node.color, newLeft, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(
                node.item, node.count, RED, left.right, node.right);
        return new Node<E>(
                left.item, left.count, node.color, left.left, newRight);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = withColor(node.left, !node.left.color);
        Node<E> right = withColor(node.right, !node.right.color);
        return new Node<E>(node.item, node.count, !node.color, left, right);
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, 1, RED, null, null);
        }

        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            node = new Node<T>(node.item, node.count, node.color,
                    insert(node.left, item), node.right);
        } else if (comparison > 0) {
            node = new Node<T>(node.item, node.count, node.color,
                    node.left, insert(node.right, item));
        } else {
            node = new Node<T>(node.item, node.count + 1, node.color,
                    node.left, node.right);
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

    private Node<T> decrement(Node<T> node, T item) {
        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            return new Node<T>(node.item, node.count, node.color,
                    decrement(node.left, item), node.right);
        }
        if (comparison > 0) {
            return new Node<T>(node.item, node.count, node.color,
                    node.left, decrement(node.right, item));
        }
        return new Node<T>(node.item, node.count - 1, node.color,
                node.left, node.right);
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (isRed(leftOf(node.right))) {
            Node<E> right = rotateRight(node.right);
            node = new Node<E>(node.item, node.count, node.color,
                    node.left, right);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        node = flipColors(node);
        if (isRed(leftOf(node.left))) {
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
        node = new Node<E>(node.item, node.count, node.color,
                deleteMinimum(node.left), node.right);
        return balance(node);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(leftOf(node.left))) {
                node = moveRedLeft(node);
            }
            node = new Node<T>(node.item, node.count, node.color,
                    delete(node.left, item), node.right);
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            if (order.compare(item, node.item) == 0 && node.right == null) {
                return null;
            }
            if (!isRed(node.right) && !isRed(leftOf(node.right))) {
                node = moveRedRight(node);
            }
            if (order.compare(item, node.item) == 0) {
                Node<T> successor = minimum(node.right);
                node = new Node<T>(successor.item, successor.count, node.color,
                        node.left, deleteMinimum(node.right));
            } else {
                node = new Node<T>(node.item, node.count, node.color,
                        node.left, delete(node.right, item));
            }
        }
        return balance(node);
    }
}
