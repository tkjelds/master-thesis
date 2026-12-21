interface Order<T> {
    int compare(T left, T right);
}

@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E item;
        final int count;
        final int total;
        final boolean red;
        final Node<E> left;
        final Node<E> right;

        Node(E item, int count, boolean red, Node<E> left, Node<E> right) {
            this.item = item;
            this.count = count;
            this.red = red;
            this.left = left;
            this.right = right;
            this.total = total(left) + count + total(right);
        }
    }

    private static final class State<E> {
        final Node<E> root;
        final int distinctSize;

        State(Node<E> root, int distinctSize) {
            this.root = root;
            this.distinctSize = distinctSize;
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile State<T> state;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.state = new State<T>(null, 0);
    }

    /*
     * Writers wait for other writers on writeLock. Readers and snapshots never
     * acquire that lock: they operate on one immutable, published state.
     * There is no capacity wait; size overflow throws, and absent removals
     * return false.
     */
    public void add(T item) {
        requireItem(item);
        synchronized (writeLock) {
            State<T> old = state;
            if (total(old.root) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size overflow");
            }

            Node<T> existing = find(old.root, item, order);
            Node<T> root;
            int distinct = old.distinctSize;
            if (existing == null) {
                root = insert(old.root, item, order);
                root = withColor(root, BLACK);
                distinct++;
            } else {
                root = changeCount(old.root, item, 1, order);
            }
            state = new State<T>(root, distinct);
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writeLock) {
            State<T> old = state;
            Node<T> existing = find(old.root, item, order);
            if (existing == null) {
                return false;
            }

            Node<T> root;
            int distinct = old.distinctSize;
            if (existing.count > 1) {
                root = changeCount(old.root, item, -1, order);
            } else {
                root = old.root;
                if (!isRed(root.left) && !isRed(root.right)) {
                    root = withColor(root, RED);
                }
                root = delete(root, item, order);
                if (root != null) {
                    root = withColor(root, BLACK);
                }
                distinct--;
            }
            state = new State<T>(root, distinct);
            return true;
        }
    }

    public int count(T item) {
        requireItem(item);
        State<T> current = state;
        Node<T> node = find(current.root, item, order);
        return node == null ? 0 : node.count;
    }

    public int size() {
        State<T> current = state;
        return total(current.root);
    }

    public int distinctSize() {
        State<T> current = state;
        return current.distinctSize;
    }

    public T get(int index) {
        State<T> current = state;
        return select(current.root, index);
    }

    public int rank(T item) {
        requireItem(item);
        State<T> current = state;
        Node<T> node = current.root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(item, node.item);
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
        State<T> current = state;
        return new Snapshot<T>(current, order);
    }

    public static final class Snapshot<E> {
        private final State<E> state;
        private final Order<E> order;

        private Snapshot(State<E> state, Order<E> order) {
            this.state = state;
            this.order = order;
        }

        public int size() {
            return total(state.root);
        }

        public int distinctSize() {
            return state.distinctSize;
        }

        public int count(E item) {
            requireItem(item);
            Node<E> node = find(state.root, item, order);
            return node == null ? 0 : node.count;
        }

        public E get(int index) {
            return select(state.root, index);
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException();
        }
    }

    private static <E> int total(Node<E> node) {
        return node == null ? 0 : node.total;
    }

    private static <E> boolean isRed(Node<E> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> find(Node<E> node, E item, Order<E> order) {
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

    private static <E> E select(Node<E> root, int index) {
        if (index < 0 || index >= total(root)) {
            throw new IndexOutOfBoundsException();
        }
        Node<E> node = root;
        while (true) {
            int leftTotal = total(node.left);
            if (index < leftTotal) {
                node = node.left;
            } else {
                index -= leftTotal;
                if (index < node.count) {
                    return node.item;
                }
                index -= node.count;
                node = node.right;
            }
        }
    }

    private static <E> Node<E> withColor(Node<E> node, boolean red) {
        if (node.red == red) {
            return node;
        }
        return new Node<E>(node.item, node.count, red, node.left, node.right);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(
                node.item, node.count, RED, node.left, right.left);
        return new Node<E>(
                right.item, right.count, node.red, newLeft, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(
                node.item, node.count, RED, left.right, node.right);
        return new Node<E>(
                left.item, left.count, node.red, left.left, newRight);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = withColor(node.left, !node.left.red);
        Node<E> right = withColor(node.right, !node.right.red);
        return new Node<E>(node.item, node.count, !node.red, left, right);
    }

    private static <E> Node<E> insert(Node<E> node, E item, Order<E> order) {
        if (node == null) {
            return new Node<E>(item, 1, RED, null, null);
        }

        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            node = new Node<E>(node.item, node.count, node.red,
                    insert(node.left, item, order), node.right);
        } else {
            node = new Node<E>(node.item, node.count, node.red,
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

    private static <E> Node<E> changeCount(
            Node<E> node, E item, int delta, Order<E> order) {
        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            return new Node<E>(node.item, node.count, node.red,
                    changeCount(node.left, item, delta, order), node.right);
        }
        if (comparison > 0) {
            return new Node<E>(node.item, node.count, node.red,
                    node.left, changeCount(node.right, item, delta, order));
        }
        return new Node<E>(node.item, node.count + delta, node.red,
                node.left, node.right);
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (isRed(node.right.left)) {
            Node<E> right = rotateRight(node.right);
            node = new Node<E>(node.item, node.count, node.red, node.left, right);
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

    private static <E> Node<E> minimum(Node<E> node) {
        while (node.left != null) {
            node = node.left;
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
        node = new Node<E>(node.item, node.count, node.red,
                deleteMin(node.left), node.right);
        return balance(node);
    }

    private static <E> Node<E> delete(Node<E> node, E item, Order<E> order) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<E>(node.item, node.count, node.red,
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
                Node<E> successor = minimum(node.right);
                Node<E> right = deleteMin(node.right);
                node = new Node<E>(successor.item, successor.count, node.red,
                        node.left, right);
            } else {
                node = new Node<E>(node.item, node.count, node.red,
                        node.left, delete(node.right, item, order));
            }
        }
        return balance(node);
    }
}
