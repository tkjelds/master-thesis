interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private final Object publishLock = new Object();
    private volatile State<T> state = new State<T>(null);

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public boolean add(T item) {
        requireItem(item);
        for (;;) {
            State<T> observed = state;
            if (find(observed.root, item) != null) {
                return false;
            }

            Node<T> root = insert(observed.root, item);
            if (isRed(root)) {
                root = recolor(root, false);
            }
            State<T> updated = new State<T>(root);

            synchronized (publishLock) {
                if (state == observed) {
                    state = updated;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireItem(item);
        for (;;) {
            State<T> observed = state;
            if (find(observed.root, item) == null) {
                return false;
            }

            Node<T> root = observed.root;
            if (!isRed(root.left) && !isRed(root.right)) {
                root = recolor(root, true);
            }
            root = delete(root, item);
            if (root != null && isRed(root)) {
                root = recolor(root, false);
            }
            State<T> updated = new State<T>(root);

            synchronized (publishLock) {
                if (state == observed) {
                    state = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        requireItem(item);
        return find(state.root, item) != null;
    }

    public int size() {
        return state.size;
    }

    public T get(int index) {
        State<T> observed = state;
        if (index < 0 || index >= observed.size) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<T> node = observed.root;
        int remaining = index;
        while (node != null) {
            int leftSize = sizeOf(node.left);
            if (remaining < leftSize) {
                node = node.left;
            } else if (remaining == leftSize) {
                return node.item;
            } else {
                remaining -= leftSize + 1;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException("index: " + index);
    }

    public int rank(T item) {
        requireItem(item);
        Node<T> node = state.root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                result += sizeOf(node.left) + 1;
                node = node.right;
            } else {
                return result + sizeOf(node.left);
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(state, order);
    }

    public static final class Snapshot<T> {
        private final State<T> captured;
        private final Order<T> order;

        private Snapshot(State<T> captured, Order<T> order) {
            this.captured = captured;
            this.order = order;
        }

        public int size() {
            return captured.size;
        }

        public T get(int index) {
            if (index < 0 || index >= captured.size) {
                throw new IndexOutOfBoundsException("index: " + index);
            }

            Node<T> node = captured.root;
            int remaining = index;
            while (node != null) {
                int leftSize = sizeOf(node.left);
                if (remaining < leftSize) {
                    node = node.left;
                } else if (remaining == leftSize) {
                    return node.item;
                } else {
                    remaining -= leftSize + 1;
                    node = node.right;
                }
            }
            throw new IndexOutOfBoundsException("index: " + index);
        }

        public boolean contains(T item) {
            requireItem(item);
            Node<T> node = captured.root;
            while (node != null) {
                int comparison = order.compare(item, node.item);
                if (comparison < 0) {
                    node = node.left;
                } else if (comparison > 0) {
                    node = node.right;
                } else {
                    return true;
                }
            }
            return false;
        }
    }

    private static void requireItem(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private Node<T> find(Node<T> node, T item) {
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

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, true, null, null);
        }

        int comparison = order.compare(item, node.item);
        Node<T> result;
        if (comparison < 0) {
            result = new Node<T>(node.item, node.red, insert(node.left, item), node.right);
        } else {
            result = new Node<T>(node.item, node.red, node.left, insert(node.right, item));
        }
        return fixUp(result);
    }

    private Node<T> delete(Node<T> node, T item) {
        Node<T> result = node;
        if (order.compare(item, result.item) < 0) {
            if (!isRed(result.left) && !isRed(result.left.left)) {
                result = moveRedLeft(result);
            }
            result = new Node<T>(result.item, result.red, delete(result.left, item), result.right);
        } else {
            if (isRed(result.left)) {
                result = rotateRight(result);
            }
            if (order.compare(item, result.item) == 0 && result.right == null) {
                return null;
            }
            if (!isRed(result.right) && !isRed(result.right.left)) {
                result = moveRedRight(result);
            }
            if (order.compare(item, result.item) == 0) {
                Node<T> successor = minimum(result.right);
                result = new Node<T>(successor.item, result.red, result.left, deleteMinimum(result.right));
            } else {
                result = new Node<T>(result.item, result.red, result.left, delete(result.right, item));
            }
        }
        return fixUp(result);
    }

    private Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }
        Node<T> result = node;
        if (!isRed(result.left) && !isRed(result.left.left)) {
            result = moveRedLeft(result);
        }
        result = new Node<T>(result.item, result.red, deleteMinimum(result.left), result.right);
        return fixUp(result);
    }

    private Node<T> minimum(Node<T> node) {
        Node<T> result = node;
        while (result.left != null) {
            result = result.left;
        }
        return result;
    }

    private Node<T> moveRedLeft(Node<T> node) {
        Node<T> result = flipColors(node);
        if (isRed(result.right.left)) {
            Node<T> right = rotateRight(result.right);
            result = new Node<T>(result.item, result.red, result.left, right);
            result = rotateLeft(result);
            result = flipColors(result);
        }
        return result;
    }

    private Node<T> moveRedRight(Node<T> node) {
        Node<T> result = flipColors(node);
        if (isRed(result.left.left)) {
            result = rotateRight(result);
            result = flipColors(result);
        }
        return result;
    }

    private Node<T> fixUp(Node<T> node) {
        Node<T> result = node;
        if (isRed(result.right) && !isRed(result.left)) {
            result = rotateLeft(result);
        }
        if (isRed(result.left) && isRed(result.left.left)) {
            result = rotateRight(result);
        }
        if (isRed(result.left) && isRed(result.right)) {
            result = flipColors(result);
        }
        return result;
    }

    private Node<T> rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        Node<T> left = new Node<T>(node.item, true, node.left, right.left);
        return new Node<T>(right.item, node.red, left, right.right);
    }

    private Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> right = new Node<T>(node.item, true, left.right, node.right);
        return new Node<T>(left.item, node.red, left.left, right);
    }

    private Node<T> flipColors(Node<T> node) {
        return new Node<T>(
            node.item,
            !node.red,
            recolor(node.left, !node.left.red),
            recolor(node.right, !node.right.red)
        );
    }

    private static <T> Node<T> recolor(Node<T> node, boolean red) {
        if (node == null) {
            return null;
        }
        return new Node<T>(node.item, red, node.left, node.right);
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static int sizeOf(Node<?> node) {
        return node == null ? 0 : node.size;
    }

    private static final class State<T> {
        final Node<T> root;
        final int size;

        State(Node<T> root) {
            this.root = root;
            this.size = sizeOf(root);
        }
    }

    private static final class Node<T> {
        final T item;
        final boolean red;
        final Node<T> left;
        final Node<T> right;
        final int size;

        Node(T item, boolean red, Node<T> left, Node<T> right) {
            this.item = item;
            this.red = red;
            this.left = left;
            this.right = right;
            this.size = 1 + sizeOf(left) + sizeOf(right);
        }
    }
}
