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
        final int occurrences;
        final boolean red;
        final Node<E> left;
        final Node<E> right;
        final int total;
        final int distinct;

        Node(E item, int occurrences, boolean red, Node<E> left, Node<E> right) {
            this.item = item;
            this.occurrences = occurrences;
            this.red = red;
            this.left = left;
            this.right = right;
            this.total = total(left) + occurrences + total(right);
            this.distinct = distinct(left) + 1 + distinct(right);
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public void add(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> oldRoot = root;
            if (total(oldRoot) == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size overflow");
            }
            root = recolor(insert(oldRoot, item, order), BLACK);
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writeLock) {
            Node<T> oldRoot = root;
            Node<T> found = find(oldRoot, item, order);
            if (found == null) {
                return false;
            }

            if (found.occurrences > 1) {
                root = decrement(oldRoot, item, order);
            } else {
                Node<T> working = oldRoot;
                if (!isRed(working.left) && !isRed(working.right)) {
                    working = recolor(working, RED);
                }
                working = delete(working, item, order);
                root = recolor(working, BLACK);
            }
            return true;
        }
    }

    public int count(T item) {
        requireItem(item);
        Node<T> currentRoot = root;
        Node<T> found = find(currentRoot, item, order);
        return found == null ? 0 : found.occurrences;
    }

    public int size() {
        return total(root);
    }

    public int distinctSize() {
        return distinct(root);
    }

    public T get(int index) {
        return select(root, index);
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
                result += total(current.left) + current.occurrences;
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(root, order);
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
            Node<E> found = find(root, item, order);
            return found == null ? 0 : found.occurrences;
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
        return node != null && node.red;
    }

    private static <E> Node<E> recolor(Node<E> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<E>(
                node.item, node.occurrences, red, node.left, node.right);
    }

    private static <E> Node<E> withLeft(Node<E> node, Node<E> left) {
        return new Node<E>(
                node.item, node.occurrences, node.red, left, node.right);
    }

    private static <E> Node<E> withRight(Node<E> node, Node<E> right) {
        return new Node<E>(
                node.item, node.occurrences, node.red, node.left, right);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(
                node.item, node.occurrences, RED, node.left, right.left);
        return new Node<E>(
                right.item, right.occurrences, node.red, newLeft, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(
                node.item, node.occurrences, RED, left.right, node.right);
        return new Node<E>(
                left.item, left.occurrences, node.red, left.left, newRight);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = node.left == null
                ? null : recolor(node.left, !node.left.red);
        Node<E> right = node.right == null
                ? null : recolor(node.right, !node.right.red);
        return new Node<E>(
                node.item, node.occurrences, !node.red, left, right);
    }

    private static <E> Node<E> insert(
            Node<E> node, E item, Order<E> order) {
        if (node == null) {
            return new Node<E>(item, 1, RED, null, null);
        }

        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            node = withLeft(node, insert(node.left, item, order));
        } else if (comparison > 0) {
            node = withRight(node, insert(node.right, item, order));
        } else {
            node = new Node<E>(
                    node.item, node.occurrences + 1,
                    node.red, node.left, node.right);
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

    private static <E> Node<E> decrement(
            Node<E> node, E item, Order<E> order) {
        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            return withLeft(node, decrement(node.left, item, order));
        }
        if (comparison > 0) {
            return withRight(node, decrement(node.right, item, order));
        }
        return new Node<E>(
                node.item, node.occurrences - 1,
                node.red, node.left, node.right);
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            node = withRight(node, rotateRight(node.right));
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

    private static <E> Node<E> deleteMin(Node<E> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = withLeft(node, deleteMin(node.left));
        return balance(node);
    }

    private static <E> Node<E> minimum(Node<E> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private static <E> Node<E> delete(
            Node<E> node, E item, Order<E> order) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = withLeft(node, delete(node.left, item, order));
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
                Node<E> successor = minimum(node.right);
                Node<E> right = deleteMin(node.right);
                node = new Node<E>(
                        successor.item, successor.occurrences,
                        node.red, node.left, right);
            } else {
                node = withRight(node, delete(node.right, item, order));
            }
        }
        return balance(node);
    }

    private static <E> Node<E> find(
            Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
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

    private static <E> E select(Node<E> node, int index) {
        if (index < 0 || index >= total(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (true) {
            int leftTotal = total(node.left);
            if (index < leftTotal) {
                node = node.left;
            } else {
                index -= leftTotal;
                if (index < node.occurrences) {
                    return node.item;
                }
                index -= node.occurrences;
                node = node.right;
            }
        }
    }
}
