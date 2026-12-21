@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    private static final class Node<E> {
        final E key;
        final int count;
        final Node<E> left;
        final Node<E> right;
        final boolean red;
        final int total;
        final int distinct;

        Node(E key, int count, Node<E> left, Node<E> right, boolean red) {
            this.key = key;
            this.count = count;
            this.left = left;
            this.right = right;
            this.red = red;
            this.total = total(left) + count + total(right);
            this.distinct = distinct(left) + 1 + distinct(right);
        }
    }

    private static final class State<E> {
        final Node<E> root;
        final int size;
        final int distinctSize;

        State(Node<E> root) {
            this.root = root;
            this.size = total(root);
            this.distinctSize = distinct(root);
        }
    }

    private final Order<T> order;
    private volatile State<T> state;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.state = new State<T>(null);
    }

    public void add(T item) {
        requireNonNull(item);

        for (;;) {
            State<T> observed = state;
            if (observed.size == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size would overflow");
            }

            Node<T> newRoot = insert(observed.root, item, order);
            newRoot = withColor(newRoot, false);
            State<T> updated = new State<T>(newRoot);

            synchronized (observed) {
                if (state == observed) {
                    state = updated;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);

        for (;;) {
            State<T> observed = state;
            Node<T> found = find(observed.root, item, order);
            if (found == null) {
                return false;
            }

            Node<T> newRoot;
            if (found.count > 1) {
                newRoot = changeCount(observed.root, item, found.count - 1, order);
            } else {
                Node<T> root = observed.root;
                if (!isRed(root.left) && !isRed(root.right)) {
                    root = withColor(root, true);
                }
                newRoot = delete(root, item, order);
                if (newRoot != null) {
                    newRoot = withColor(newRoot, false);
                }
            }

            State<T> updated = new State<T>(newRoot);
            synchronized (observed) {
                if (state == observed) {
                    state = updated;
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        requireNonNull(item);
        State<T> captured = state;
        Node<T> node = find(captured.root, item, order);
        return node == null ? 0 : node.count;
    }

    public int size() {
        return state.size;
    }

    public int distinctSize() {
        return state.distinctSize;
    }

    public T get(int index) {
        State<T> captured = state;
        if (index < 0 || index >= captured.size) {
            throw new IndexOutOfBoundsException();
        }

        Node<T> node = captured.root;
        int remaining = index;
        while (node != null) {
            int leftTotal = total(node.left);
            if (remaining < leftTotal) {
                node = node.left;
            } else if (remaining < leftTotal + node.count) {
                return node.key;
            } else {
                remaining -= leftTotal + node.count;
                node = node.right;
            }
        }

        throw new IndexOutOfBoundsException();
    }

    public int rank(T item) {
        requireNonNull(item);
        State<T> captured = state;
        int result = 0;
        Node<T> node = captured.root;

        while (node != null) {
            int comparison = order.compare(item, node.key);
            if (comparison <= 0) {
                node = node.left;
            } else {
                result += total(node.left) + node.count;
                node = node.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(order, state);
    }

    public static final class Snapshot<E> {
        private final Order<E> order;
        private final State<E> captured;

        private Snapshot(Order<E> order, State<E> captured) {
            this.order = order;
            this.captured = captured;
        }

        public int size() {
            return captured.size;
        }

        public int distinctSize() {
            return captured.distinctSize;
        }

        public int count(E item) {
            requireNonNull(item);
            Node<E> node = find(captured.root, item, order);
            return node == null ? 0 : node.count;
        }

        public E get(int index) {
            if (index < 0 || index >= captured.size) {
                throw new IndexOutOfBoundsException();
            }

            Node<E> node = captured.root;
            int remaining = index;
            while (node != null) {
                int leftTotal = total(node.left);
                if (remaining < leftTotal) {
                    node = node.left;
                } else if (remaining < leftTotal + node.count) {
                    return node.key;
                } else {
                    remaining -= leftTotal + node.count;
                    node = node.right;
                }
            }

            throw new IndexOutOfBoundsException();
        }
    }

    private static void requireNonNull(Object item) {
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

    private static <E> Node<E> find(Node<E> root, E key, Order<E> order) {
        Node<E> node = root;
        while (node != null) {
            int comparison = order.compare(key, node.key);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    private static <E> Node<E> insert(Node<E> node, E key, Order<E> order) {
        if (node == null) {
            return new Node<E>(key, 1, null, null, true);
        }

        int comparison = order.compare(key, node.key);
        Node<E> result;
        if (comparison < 0) {
            result = new Node<E>(node.key, node.count,
                    insert(node.left, key, order), node.right, node.red);
        } else if (comparison > 0) {
            result = new Node<E>(node.key, node.count,
                    node.left, insert(node.right, key, order), node.red);
        } else {
            result = new Node<E>(node.key, node.count + 1,
                    node.left, node.right, node.red);
        }
        return fixUp(result);
    }

    private static <E> Node<E> changeCount(Node<E> node, E key, int count,
                                            Order<E> order) {
        int comparison = order.compare(key, node.key);
        if (comparison == 0) {
            return new Node<E>(node.key, count, node.left, node.right, node.red);
        }
        if (comparison < 0) {
            return new Node<E>(node.key, node.count,
                    changeCount(node.left, key, count, order), node.right, node.red);
        }
        return new Node<E>(node.key, node.count, node.left,
                changeCount(node.right, key, count, order), node.red);
    }

    private static <E> Node<E> delete(Node<E> node, E key, Order<E> order) {
        Node<E> h = node;
        int comparison = order.compare(key, h.key);

        if (comparison < 0) {
            if (h.left != null) {
                if (!isRed(h.left) && !isRed(h.left.left)) {
                    h = moveRedLeft(h);
                }
                h = new Node<E>(h.key, h.count,
                        delete(h.left, key, order), h.right, h.red);
            }
        } else {
            if (isRed(h.left)) {
                h = rotateRight(h);
            }

            comparison = order.compare(key, h.key);
            if (comparison == 0 && h.right == null) {
                return null;
            }

            if (h.right != null) {
                if (!isRed(h.right) && !isRed(h.right.left)) {
                    h = moveRedRight(h);
                }

                comparison = order.compare(key, h.key);
                if (comparison == 0) {
                    Node<E> successor = minimum(h.right);
                    h = new Node<E>(successor.key, successor.count, h.left,
                            deleteMinimum(h.right), h.red);
                } else {
                    h = new Node<E>(h.key, h.count, h.left,
                            delete(h.right, key, order), h.red);
                }
            }
        }

        return fixUp(h);
    }

    private static <E> Node<E> deleteMinimum(Node<E> node) {
        if (node.left == null) {
            return null;
        }

        Node<E> h = node;
        if (!isRed(h.left) && !isRed(h.left.left)) {
            h = moveRedLeft(h);
        }

        h = new Node<E>(h.key, h.count,
                deleteMinimum(h.left), h.right, h.red);
        return fixUp(h);
    }

    private static <E> Node<E> minimum(Node<E> node) {
        Node<E> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private static <E> Node<E> fixUp(Node<E> node) {
        Node<E> h = node;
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

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        Node<E> h = flipColors(node);
        if (h.right != null && isRed(h.right.left)) {
            Node<E> newRight = rotateRight(h.right);
            h = new Node<E>(h.key, h.count, h.left, newRight, h.red);
            h = rotateLeft(h);
            h = flipColors(h);
        }
        return h;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        Node<E> h = flipColors(node);
        if (h.left != null && isRed(h.left.left)) {
            h = rotateRight(h);
            h = flipColors(h);
        }
        return h;
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(node.key, node.count,
                node.left, right.left, true);
        return new Node<E>(right.key, right.count, newLeft,
                right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(node.key, node.count,
                left.right, node.right, true);
        return new Node<E>(left.key, left.count, left.left,
                newRight, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = node.left == null ? null : withColor(node.left, !node.left.red);
        Node<E> right = node.right == null ? null : withColor(node.right, !node.right.red);
        return new Node<E>(node.key, node.count, left, right, !node.red);
    }

    private static <E> Node<E> withColor(Node<E> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<E>(node.key, node.count, node.left, node.right, red);
    }
}
