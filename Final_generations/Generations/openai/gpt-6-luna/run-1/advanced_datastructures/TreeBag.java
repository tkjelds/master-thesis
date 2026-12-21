@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    public interface Order<E> {
        int compare(E left, E right);
    }

    public static final class Snapshot<E> {
        private final Order<E> order;
        private final Node<E> root;

        private Snapshot(Order<E> order, Node<E> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return total(root);
        }

        public int distinctSize() {
            return distinct(root);
        }

        public int count(E item) {
            if (item == null) {
                throw new NullPointerException("item");
            }
            Node<E> node = find(root, item, order);
            return node == null ? 0 : node.count;
        }

        public E get(int index) {
            int size = total(root);
            if (index < 0 || index >= size) {
                throw new IndexOutOfBoundsException("index: " + index);
            }

            Node<E> node = root;
            int remaining = index;
            while (node != null) {
                int leftSize = total(node.left);
                if (remaining < leftSize) {
                    node = node.left;
                } else if (remaining < leftSize + node.count) {
                    return node.key;
                } else {
                    remaining -= leftSize + node.count;
                    node = node.right;
                }
            }
            throw new IndexOutOfBoundsException("index: " + index);
        }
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

        State(Node<E> root) {
            this.root = root;
        }
    }

    private final Order<T> order;
    private volatile State<T> state;

    public TreeBag(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.state = new State<T>(null);
    }

    public void add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            State<T> before = state;
            if (total(before.root) == Integer.MAX_VALUE) {
                throw new IllegalStateException("size would overflow");
            }

            Node<T> changed = insert(before.root, item);
            State<T> after = new State<T>(changed);
            synchronized (before) {
                if (state == before) {
                    state = after;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            State<T> before = state;
            Node<T> found = find(before.root, item, order);
            if (found == null) {
                return false;
            }

            Node<T> changed;
            if (found.count > 1) {
                changed = changeCount(before.root, item, found.count - 1);
            } else {
                Node<T> root = before.root;
                if (!isRed(root.left) && !isRed(root.right)) {
                    root = recolor(root, true);
                }
                changed = delete(root, item);
                if (changed != null && changed.red) {
                    changed = recolor(changed, false);
                }
            }

            State<T> after = new State<T>(changed);
            synchronized (before) {
                if (state == before) {
                    state = after;
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        State<T> observed = state;
        Node<T> node = find(observed.root, item, order);
        return node == null ? 0 : node.count;
    }

    public int size() {
        State<T> observed = state;
        return total(observed.root);
    }

    public int distinctSize() {
        State<T> observed = state;
        return distinct(observed.root);
    }

    public T get(int index) {
        State<T> observed = state;
        Node<T> root = observed.root;
        int size = total(root);
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<T> node = root;
        int remaining = index;
        while (node != null) {
            int leftSize = total(node.left);
            if (remaining < leftSize) {
                node = node.left;
            } else if (remaining < leftSize + node.count) {
                return node.key;
            } else {
                remaining -= leftSize + node.count;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException("index: " + index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        State<T> observed = state;
        Node<T> node = observed.root;
        int result = 0;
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
        State<T> observed = state;
        return new Snapshot<T>(order, observed.root);
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, 1, null, null, true);
        }

        int comparison = order.compare(item, node.key);
        Node<T> changed;
        if (comparison < 0) {
            changed = new Node<T>(node.key, node.count, insert(node.left, item),
                    node.right, node.red);
        } else if (comparison > 0) {
            changed = new Node<T>(node.key, node.count, node.left,
                    insert(node.right, item), node.red);
        } else {
            changed = new Node<T>(node.key, node.count + 1, node.left,
                    node.right, node.red);
        }
        return fixUp(changed);
    }

    private Node<T> changeCount(Node<T> node, T item, int newCount) {
        int comparison = order.compare(item, node.key);
        if (comparison < 0) {
            return new Node<T>(node.key, node.count,
                    changeCount(node.left, item, newCount), node.right, node.red);
        }
        if (comparison > 0) {
            return new Node<T>(node.key, node.count, node.left,
                    changeCount(node.right, item, newCount), node.red);
        }
        return new Node<T>(node.key, newCount, node.left, node.right, node.red);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.key) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = new Node<T>(node.key, node.count,
                        delete(node.left, item), node.right, node.red);
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            int comparison = order.compare(item, node.key);
            if (comparison == 0 && node.right == null) {
                return null;
            }

            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }

                comparison = order.compare(item, node.key);
                if (comparison == 0) {
                    Node<T> successor = minimum(node.right);
                    node = new Node<T>(successor.key, successor.count, node.left,
                            deleteMinimum(node.right), node.red);
                } else {
                    node = new Node<T>(node.key, node.count, node.left,
                            delete(node.right, item), node.red);
                }
            }
        }
        return fixUp(node);
    }

    private Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<T>(node.key, node.count,
                deleteMinimum(node.left), node.right, node.red);
        return fixUp(node);
    }

    private Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private Node<T> moveRedLeft(Node<T> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            Node<T> newRight = rotateRight(node.right);
            node = new Node<T>(node.key, node.count, node.left, newRight, node.red);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<T> moveRedRight(Node<T> node) {
        node = flipColors(node);
        if (node.left != null && isRed(node.left.left)) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<T> fixUp(Node<T> node) {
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

    private Node<T> rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        Node<T> newLeft = new Node<T>(node.key, node.count, node.left,
                right.left, true);
        return new Node<T>(right.key, right.count, newLeft, right.right, node.red);
    }

    private Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> newRight = new Node<T>(node.key, node.count, left.right,
                node.right, true);
        return new Node<T>(left.key, left.count, left.left, newRight, node.red);
    }

    private Node<T> flipColors(Node<T> node) {
        Node<T> left = node.left == null ? null : recolor(node.left, !node.left.red);
        Node<T> right = node.right == null ? null : recolor(node.right, !node.right.red);
        return new Node<T>(node.key, node.count, left, right, !node.red);
    }

    private Node<T> recolor(Node<T> node, boolean red) {
        return new Node<T>(node.key, node.count, node.left, node.right, red);
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static int total(Node<?> node) {
        return node == null ? 0 : node.total;
    }

    private static int distinct(Node<?> node) {
        return node == null ? 0 : node.distinct;
    }

    private static <E> Node<E> find(Node<E> root, E item, Order<E> order) {
        Node<E> node = root;
        while (node != null) {
            int comparison = order.compare(item, node.key);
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
}
