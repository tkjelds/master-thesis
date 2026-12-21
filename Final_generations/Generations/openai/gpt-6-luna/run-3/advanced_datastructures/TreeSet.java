interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E item;
        final Node<E> left;
        final Node<E> right;
        final boolean red;
        final int count;

        Node(E item, Node<E> left, Node<E> right, boolean red) {
            this.item = item;
            this.left = left;
            this.right = right;
            this.red = red;
            this.count = 1 + nodeSize(left) + nodeSize(right);
        }
    }

    private static final class State<E> {
        final Node<E> root;

        State(Node<E> root) {
            this.root = root;
        }
    }

    private final Order<T> order;
    private volatile State<T> state;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
        this.state = new State<T>(null);
    }

    public boolean add(T item) {
        requireNonNull(item);

        for (;;) {
            State<T> base = state;
            if (find(base.root, item) != null) {
                return false;
            }

            Node<T> newRoot = put(base.root, item);
            if (newRoot.red) {
                newRoot = recolor(newRoot, BLACK);
            }
            State<T> updated = new State<T>(newRoot);

            synchronized (base) {
                if (state == base) {
                    state = updated;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);

        for (;;) {
            State<T> base = state;
            if (find(base.root, item) == null) {
                return false;
            }

            Node<T> root = base.root;
            if (!isRed(root.left) && !isRed(root.right)) {
                root = recolor(root, RED);
            }
            Node<T> newRoot = delete(root, item);
            if (newRoot != null && newRoot.red) {
                newRoot = recolor(newRoot, BLACK);
            }
            State<T> updated = new State<T>(newRoot);

            synchronized (base) {
                if (state == base) {
                    state = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        State<T> observed = state;
        return find(observed.root, item) != null;
    }

    public int size() {
        State<T> observed = state;
        return nodeSize(observed.root);
    }

    public T get(int index) {
        State<T> observed = state;
        Node<T> root = observed.root;
        if (index < 0 || index >= nodeSize(root)) {
            throw new IndexOutOfBoundsException();
        }

        Node<T> current = root;
        int remaining = index;
        while (current != null) {
            int leftSize = nodeSize(current.left);
            if (remaining < leftSize) {
                current = current.left;
            } else if (remaining == leftSize) {
                return current.item;
            } else {
                remaining -= leftSize + 1;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    public int rank(T item) {
        requireNonNull(item);
        State<T> observed = state;
        Node<T> current = observed.root;
        int result = 0;

        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison < 0) {
                current = current.left;
            } else if (comparison == 0) {
                return result + nodeSize(current.left);
            } else {
                result += nodeSize(current.left) + 1;
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        State<T> observed = state;
        return new Snapshot<T>(order, observed.root);
    }

    public static final class Snapshot<E> {
        private final Order<E> order;
        private final Node<E> root;

        private Snapshot(Order<E> order, Node<E> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return nodeSize(root);
        }

        public E get(int index) {
            if (index < 0 || index >= nodeSize(root)) {
                throw new IndexOutOfBoundsException();
            }

            Node<E> current = root;
            int remaining = index;
            while (current != null) {
                int leftSize = nodeSize(current.left);
                if (remaining < leftSize) {
                    current = current.left;
                } else if (remaining == leftSize) {
                    return current.item;
                } else {
                    remaining -= leftSize + 1;
                    current = current.right;
                }
            }
            throw new IndexOutOfBoundsException();
        }

        public boolean contains(E item) {
            requireNonNull(item);
            return find(root, item, order) != null;
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }

    private static int nodeSize(Node<?> node) {
        return node == null ? 0 : node.count;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> recolor(Node<E> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<E>(node.item, node.left, node.right, red);
    }

    private static <E> Node<E> find(Node<E> root, E item, Order<E> order) {
        Node<E> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison < 0) {
                current = current.left;
            } else if (comparison > 0) {
                current = current.right;
            } else {
                return current;
            }
        }
        return null;
    }

    private Node<T> find(Node<T> root, T item) {
        return find(root, item, order);
    }

    private static <E> Node<E> put(Node<E> node, E item, Order<E> order) {
        if (node == null) {
            return new Node<E>(item, null, null, RED);
        }

        int comparison = order.compare(item, node.item);
        Node<E> result;
        if (comparison < 0) {
            result = new Node<E>(node.item, put(node.left, item, order), node.right, node.red);
        } else if (comparison > 0) {
            result = new Node<E>(node.item, node.left, put(node.right, item, order), node.red);
        } else {
            return node;
        }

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

    private Node<T> put(Node<T> node, T item) {
        return put(node, item, order);
    }

    private static <E> Node<E> delete(Node<E> node, E item, Order<E> order) {
        Node<E> result = node;

        if (order.compare(item, result.item) < 0) {
            if (result.left != null) {
                if (!isRed(result.left) && !isRed(result.left.left)) {
                    result = moveRedLeft(result);
                }
                result = new Node<E>(
                    result.item,
                    delete(result.left, item, order),
                    result.right,
                    result.red
                );
            }
        } else {
            if (isRed(result.left)) {
                result = rotateRight(result);
            }

            int comparison = order.compare(item, result.item);
            if (comparison == 0 && result.right == null) {
                return null;
            }

            if (result.right != null) {
                if (!isRed(result.right) && !isRed(result.right.left)) {
                    result = moveRedRight(result);
                }

                comparison = order.compare(item, result.item);
                if (comparison == 0) {
                    Node<E> successor = minimum(result.right);
                    result = new Node<E>(
                        successor.item,
                        result.left,
                        deleteMinimum(result.right),
                        result.red
                    );
                } else {
                    result = new Node<E>(
                        result.item,
                        result.left,
                        delete(result.right, item, order),
                        result.red
                    );
                }
            }
        }
        return balance(result);
    }

    private Node<T> delete(Node<T> node, T item) {
        return delete(node, item, order);
    }

    private static <E> Node<E> deleteMinimum(Node<E> node) {
        if (node.left == null) {
            return null;
        }

        Node<E> result = node;
        if (!isRed(result.left) && !isRed(result.left.left)) {
            result = moveRedLeft(result);
        }
        result = new Node<E>(
            result.item,
            deleteMinimum(result.left),
            result.right,
            result.red
        );
        return balance(result);
    }

    private static <E> Node<E> minimum(Node<E> node) {
        Node<E> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(node.item, node.left, right.left, RED);
        return new Node<E>(right.item, newLeft, right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(node.item, left.right, node.right, RED);
        return new Node<E>(left.item, left.left, newRight, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = recolor(node.left, !node.left.red);
        Node<E> right = recolor(node.right, !node.right.red);
        return new Node<E>(node.item, left, right, !node.red);
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        Node<E> result = flipColors(node);
        if (isRed(result.right.left)) {
            Node<E> newRight = rotateRight(result.right);
            result = new Node<E>(result.item, result.left, newRight, result.red);
            result = rotateLeft(result);
            result = flipColors(result);
        }
        return result;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        Node<E> result = flipColors(node);
        if (isRed(result.left.left)) {
            result = rotateRight(result);
            result = flipColors(result);
        }
        return result;
    }

    private static <E> Node<E> balance(Node<E> node) {
        Node<E> result = node;
        if (isRed(result.right)) {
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
}
