@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    private static final class Node<T> {
        final T key;
        final int count;
        final Node<T> left;
        final Node<T> right;
        final boolean red;
        final int size;
        final int distinctSize;

        Node(T key, int count, Node<T> left, Node<T> right, boolean red) {
            this.key = key;
            this.count = count;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = sizeOf(left) + count + sizeOf(right);
            this.distinctSize = distinctSizeOf(left) + 1 + distinctSizeOf(right);
        }
    }

    private static final class Version<T> {
        final Node<T> root;

        Version(Node<T> root) {
            this.root = root;
        }
    }

    private final Order<T> order;
    private volatile Version<T> state;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.state = new Version<>(null);
    }

    public void add(T item) {
        requireItem(item);
        for (;;) {
            Version<T> observed = state;
            Node<T> root = observed.root;
            if (sizeOf(root) == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size would overflow");
            }
            Node<T> updated = put(root, item, order);
            if (updated.red) {
                updated = recolor(updated, false);
            }
            if (publish(observed, updated)) {
                return;
            }
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        for (;;) {
            Version<T> observed = state;
            Node<T> root = observed.root;
            Node<T> found = find(root, item, order);
            if (found == null) {
                return false;
            }

            Node<T> updated;
            if (found.count > 1) {
                updated = decrement(root, item, order);
            } else {
                Node<T> prepared = root;
                if (!isRed(prepared.left) && !isRed(prepared.right)) {
                    prepared = recolor(prepared, true);
                }
                updated = delete(prepared, item, order);
                if (updated != null && updated.red) {
                    updated = recolor(updated, false);
                }
            }

            if (publish(observed, updated)) {
                return true;
            }
        }
    }

    public int count(T item) {
        requireItem(item);
        return countIn(state.root, item, order);
    }

    public int size() {
        return sizeOf(state.root);
    }

    public int distinctSize() {
        return distinctSizeOf(state.root);
    }

    public T get(int index) {
        Node<T> root = state.root;
        if (index < 0 || index >= sizeOf(root)) {
            throw new IndexOutOfBoundsException();
        }
        Node<T> current = root;
        int remaining = index;
        while (current != null) {
            int leftSize = sizeOf(current.left);
            if (remaining < leftSize) {
                current = current.left;
            } else if (remaining < leftSize + current.count) {
                return current.key;
            } else {
                remaining -= leftSize + current.count;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    public int rank(T item) {
        requireItem(item);
        Node<T> current = state.root;
        int result = 0;
        while (current != null) {
            int comparison = order.compare(item, current.key);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += sizeOf(current.left) + current.count;
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<>(state.root);
    }

    public static final class Snapshot<T> {
        private final Node<T> root;

        private Snapshot(Node<T> root) {
            this.root = root;
        }

        public int size() {
            return sizeOf(root);
        }

        public int distinctSize() {
            return distinctSizeOf(root);
        }

        public int count(T item) {
            requireItem(item);
            return countIn(root, item, snapshotOrderRequired());
        }

        public T get(int index) {
            if (index < 0 || index >= sizeOf(root)) {
                throw new IndexOutOfBoundsException();
            }
            Node<T> current = root;
            int remaining = index;
            while (current != null) {
                int leftSize = sizeOf(current.left);
                if (remaining < leftSize) {
                    current = current.left;
                } else if (remaining < leftSize + current.count) {
                    return current.key;
                } else {
                    remaining -= leftSize + current.count;
                    current = current.right;
                }
            }
            throw new IndexOutOfBoundsException();
        }

        private Order<T> snapshotOrderRequired() {
            throw new UnsupportedOperationException();
        }
    }

    private boolean publish(Version<T> expected, Node<T> root) {
        synchronized (expected) {
            if (state != expected) {
                return false;
            }
            state = new Version<>(root);
            return true;
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private static int sizeOf(Node<?> node) {
        return node == null ? 0 : node.size;
    }

    private static int distinctSizeOf(Node<?> node) {
        return node == null ? 0 : node.distinctSize;
    }

    private static <T> Node<T> node(
            T key, int count, Node<T> left, Node<T> right, boolean red) {
        return new Node<>(key, count, left, right, red);
    }

    private static <T> Node<T> recolor(Node<T> node, boolean red) {
        return node(node.key, node.count, node.left, node.right, red);
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <T> Node<T> find(Node<T> root, T item, Order<T> order) {
        Node<T> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.key);
            if (comparison == 0) {
                return current;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return null;
    }

    private static <T> int countIn(Node<T> root, T item, Order<T> order) {
        Node<T> found = find(root, item, order);
        return found == null ? 0 : found.count;
    }

    private static <T> Node<T> put(Node<T> h, T item, Order<T> order) {
        if (h == null) {
            return node(item, 1, null, null, true);
        }

        int comparison = order.compare(item, h.key);
        if (comparison < 0) {
            h = node(h.key, h.count, put(h.left, item, order), h.right, h.red);
        } else if (comparison > 0) {
            h = node(h.key, h.count, h.left, put(h.right, item, order), h.red);
        } else {
            h = node(h.key, h.count + 1, h.left, h.right, h.red);
        }
        return balance(h);
    }

    private static <T> Node<T> decrement(Node<T> h, T item, Order<T> order) {
        int comparison = order.compare(item, h.key);
        if (comparison < 0) {
            return node(h.key, h.count, decrement(h.left, item, order), h.right, h.red);
        }
        if (comparison > 0) {
            return node(h.key, h.count, h.left, decrement(h.right, item, order), h.red);
        }
        return node(h.key, h.count - 1, h.left, h.right, h.red);
    }

    private static <T> Node<T> delete(Node<T> h, T item, Order<T> order) {
        if (order.compare(item, h.key) < 0) {
            if (!isRed(h.left) && !isRed(h.left.left)) {
                h = moveRedLeft(h);
            }
            h = node(h.key, h.count, delete(h.left, item, order), h.right, h.red);
        } else {
            if (isRed(h.left)) {
                h = rotateRight(h);
            }
            int comparison = order.compare(item, h.key);
            if (comparison == 0 && h.right == null) {
                return null;
            }
            if (!isRed(h.right) && !isRed(h.right.left)) {
                h = moveRedRight(h);
            }
            comparison = order.compare(item, h.key);
            if (comparison == 0) {
                Node<T> successor = minimum(h.right);
                h = node(successor.key, successor.count, h.left, deleteMin(h.right), h.red);
            } else {
                h = node(h.key, h.count, h.left, delete(h.right, item, order), h.red);
            }
        }
        return balance(h);
    }

    private static <T> Node<T> deleteMin(Node<T> h) {
        if (h.left == null) {
            return null;
        }
        if (!isRed(h.left) && !isRed(h.left.left)) {
            h = moveRedLeft(h);
        }
        h = node(h.key, h.count, deleteMin(h.left), h.right, h.red);
        return balance(h);
    }

    private static <T> Node<T> minimum(Node<T> h) {
        Node<T> current = h;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private static <T> Node<T> moveRedLeft(Node<T> h) {
        h = flipColors(h);
        if (h.right != null && isRed(h.right.left)) {
            Node<T> newRight = rotateRight(h.right);
            h = node(h.key, h.count, h.left, newRight, h.red);
            h = rotateLeft(h);
            h = flipColors(h);
        }
        return h;
    }

    private static <T> Node<T> moveRedRight(Node<T> h) {
        h = flipColors(h);
        if (h.left != null && isRed(h.left.left)) {
            h = rotateRight(h);
            h = flipColors(h);
        }
        return h;
    }

    private static <T> Node<T> balance(Node<T> h) {
        if (isRed(h.right) && !isRed(h.left)) {
            h = rotateLeft(h);
        }
        if (isRed(h.left) && isRed(h.left.left)) {
            h = rotateRight(h);
        }
        if (isRed(h.left) && isRed(h.right)) {
            h = flipColors(h);
        }
        return h;
    }

    private static <T> Node<T> rotateLeft(Node<T> h) {
        Node<T> x = h.right;
        Node<T> newLeft = node(h.key, h.count, h.left, x.left, true);
        return node(x.key, x.count, newLeft, x.right, h.red);
    }

    private static <T> Node<T> rotateRight(Node<T> h) {
        Node<T> x = h.left;
        Node<T> newRight = node(h.key, h.count, x.right, h.right, true);
        return node(x.key, x.count, x.left, newRight, h.red);
    }

    private static <T> Node<T> flipColors(Node<T> h) {
        Node<T> left = recolor(h.left, !h.left.red);
        Node<T> right = recolor(h.right, !h.right.red);
        return node(h.key, h.count, left, right, !h.red);
    }
}
