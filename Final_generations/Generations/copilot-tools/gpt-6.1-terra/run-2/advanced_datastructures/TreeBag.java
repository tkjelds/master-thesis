interface Order<T> {
    int compare(T left, T right);
}

@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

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
            this.total = count + total(left) + total(right);
        }
    }

    private static final class State<E> {
        final Node<E> root;
        final int distinct;

        State(Node<E> root, int distinct) {
            this.root = root;
            this.distinct = distinct;
        }
    }

    public static final class Snapshot<E> {
        private final Order<E> order;
        private final Node<E> root;
        private final int distinct;

        private Snapshot(Order<E> order, State<E> state) {
            this.order = order;
            this.root = state.root;
            this.distinct = state.distinct;
        }

        public int size() {
            return total(root);
        }

        public int distinctSize() {
            return distinct;
        }

        public int count(E item) {
            requireItem(item);
            Node<E> node = find(root, item, order);
            return node == null ? 0 : node.count;
        }

        public E get(int index) {
            return select(root, index);
        }
    }

    private final Order<T> order;
    // Writers publish immutable versions; readers never acquire this lock.
    private final Object writeLock = new Object();
    private volatile State<T> state;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.state = new State<T>(null, 0);
    }

    public void add(T item) {
        requireItem(item);
        synchronized (writeLock) {
            State<T> current = state;
            if (total(current.root) == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size overflow");
            }
            Node<T> existing = find(current.root, item, order);
            Node<T> root;
            int distinct = current.distinct;
            if (existing != null) {
                root = changeCount(current.root, item, 1, order);
            } else {
                root = insert(current.root, item, order);
                root = color(root, false);
                distinct++;
            }
            state = new State<T>(root, distinct);
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        synchronized (writeLock) {
            State<T> current = state;
            Node<T> existing = find(current.root, item, order);
            if (existing == null) {
                return false;
            }
            Node<T> root;
            int distinct = current.distinct;
            if (existing.count > 1) {
                root = changeCount(current.root, item, -1, order);
            } else {
                root = current.root;
                if (!isRed(root.left) && !isRed(root.right)) {
                    root = color(root, true);
                }
                root = delete(root, item, order);
                if (root != null) {
                    root = color(root, false);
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
        return total(state.root);
    }

    public int distinctSize() {
        return state.distinct;
    }

    public T get(int index) {
        return select(state.root, index);
    }

    public int rank(T item) {
        requireItem(item);
        Node<T> node = state.root;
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
        return new Snapshot<T>(order, state);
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

    private static <E> Node<E> color(Node<E> node, boolean red) {
        return new Node<E>(node.item, node.count, red, node.left, node.right);
    }

    private static <E> Node<E> find(Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    private static <E> E select(Node<E> root, int index) {
        if (index < 0 || index >= total(root)) {
            throw new IndexOutOfBoundsException();
        }
        Node<E> node = root;
        while (true) {
            int left = total(node.left);
            if (index < left) {
                node = node.left;
            } else if (index - left < node.count) {
                return node.item;
            } else {
                index -= left + node.count;
                node = node.right;
            }
        }
    }

    private static <E> Node<E> changeCount(
            Node<E> node, E item, int delta, Order<E> order) {
        int comparison = order.compare(item, node.item);
        if (comparison == 0) {
            return new Node<E>(node.item, node.count + delta, node.red,
                    node.left, node.right);
        }
        if (comparison < 0) {
            return new Node<E>(node.item, node.count, node.red,
                    changeCount(node.left, item, delta, order), node.right);
        }
        return new Node<E>(node.item, node.count, node.red,
                node.left, changeCount(node.right, item, delta, order));
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> left = new Node<E>(node.item, node.count, true,
                node.left, right.left);
        return new Node<E>(right.item, right.count, node.red, left, right.right);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> right = new Node<E>(node.item, node.count, true,
                left.right, node.right);
        return new Node<E>(left.item, left.count, node.red, left.left, right);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = node.left == null ? null : color(node.left, !node.left.red);
        Node<E> right = node.right == null ? null : color(node.right, !node.right.red);
        return new Node<E>(node.item, node.count, !node.red, left, right);
    }

    private static <E> Node<E> insert(Node<E> node, E item, Order<E> order) {
        if (node == null) {
            return new Node<E>(item, 1, true, null, null);
        }
        if (order.compare(item, node.item) < 0) {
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

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            Node<E> right = rotateRight(node.right);
            node = new Node<E>(node.item, node.count, node.red, node.left, right);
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
                Node<E> successor = node.right;
                while (successor.left != null) {
                    successor = successor.left;
                }
                node = new Node<E>(successor.item, successor.count, node.red,
                        node.left, deleteMin(node.right));
            } else {
                node = new Node<E>(node.item, node.count, node.red,
                        node.left, delete(node.right, item, order));
            }
        }
        return balance(node);
    }
}
