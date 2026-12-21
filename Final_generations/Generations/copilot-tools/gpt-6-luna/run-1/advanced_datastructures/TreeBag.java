@TreeBag.ThreadSafe
public final class TreeBag<T> {
    @interface ThreadSafe {}

    public interface Order<E> {
        int compare(E left, E right);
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

    private static final class Version<E> {
        final Node<E> root;

        Version(Node<E> root) {
            this.root = root;
        }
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
            requireNonNull(item);
            return findCount(order, root, item);
        }

        public E get(int index) {
            return select(root, index);
        }
    }

    private final Order<T> order;
    private volatile Version<T> current;

    public TreeBag(Order<T> order) {
        this.order = requireNonNull(order);
        this.current = new Version<T>(null);
    }

    public void add(T item) {
        requireNonNull(item);
        for (;;) {
            Version<T> base = current;
            Node<T> root = base.root;
            if (total(root) == Integer.MAX_VALUE) {
                throw new IllegalStateException("TreeBag size would overflow");
            }

            Node<T> updated = put(order, root, item);
            if (updated.red) {
                updated = color(updated, false);
            }
            Version<T> next = new Version<T>(updated);

            synchronized (base) {
                if (current == base) {
                    current = next;
                    return;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);
        for (;;) {
            Version<T> base = current;
            Node<T> root = base.root;
            int oldCount = findCount(order, root, item);
            if (oldCount == 0) {
                return false;
            }

            Node<T> updated;
            if (oldCount > 1) {
                updated = changeCount(order, root, item, oldCount - 1);
            } else {
                Node<T> prepared = root;
                if (!isRed(prepared.left) && !isRed(prepared.right)) {
                    prepared = color(prepared, true);
                }
                updated = delete(order, prepared, item);
                if (updated != null && updated.red) {
                    updated = color(updated, false);
                }
            }

            Version<T> next = new Version<T>(updated);
            synchronized (base) {
                if (current == base) {
                    current = next;
                    return true;
                }
            }
        }
    }

    public int count(T item) {
        requireNonNull(item);
        Version<T> version = current;
        return findCount(order, version.root, item);
    }

    public int size() {
        Version<T> version = current;
        return total(version.root);
    }

    public int distinctSize() {
        Version<T> version = current;
        return distinct(version.root);
    }

    public T get(int index) {
        Version<T> version = current;
        return select(version.root, index);
    }

    public int rank(T item) {
        requireNonNull(item);
        Version<T> version = current;
        Node<T> node = version.root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(item, node.key);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                result += total(node.left) + node.count;
                node = node.right;
            } else {
                return result + total(node.left);
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        Version<T> version = current;
        return new Snapshot<T>(order, version.root);
    }

    private static <E> E requireNonNull(E value) {
        if (value == null) {
            throw new NullPointerException();
        }
        return value;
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

    private static <E> Node<E> color(Node<E> node, boolean red) {
        return new Node<E>(node.key, node.count, node.left, node.right, red);
    }

    private static <E> Node<E> findNode(Order<E> order, Node<E> node, E key) {
        while (node != null) {
            int comparison = order.compare(key, node.key);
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

    private static <E> int findCount(Order<E> order, Node<E> root, E key) {
        Node<E> node = findNode(order, root, key);
        return node == null ? 0 : node.count;
    }

    private static <E> E select(Node<E> root, int index) {
        if (index < 0 || index >= total(root)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }
        Node<E> node = root;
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
        throw new IndexOutOfBoundsException("index: " + index);
    }

    private static <E> Node<E> put(Order<E> order, Node<E> node, E key) {
        if (node == null) {
            return new Node<E>(key, 1, null, null, true);
        }

        int comparison = order.compare(key, node.key);
        Node<E> updated;
        if (comparison < 0) {
            updated = new Node<E>(node.key, node.count,
                    put(order, node.left, key), node.right, node.red);
        } else if (comparison > 0) {
            updated = new Node<E>(node.key, node.count,
                    node.left, put(order, node.right, key), node.red);
        } else {
            updated = new Node<E>(node.key, node.count + 1,
                    node.left, node.right, node.red);
        }
        return fixUp(updated);
    }

    private static <E> Node<E> changeCount(
            Order<E> order, Node<E> node, E key, int count) {
        int comparison = order.compare(key, node.key);
        if (comparison < 0) {
            return new Node<E>(node.key, node.count,
                    changeCount(order, node.left, key, count), node.right, node.red);
        }
        if (comparison > 0) {
            return new Node<E>(node.key, node.count,
                    node.left, changeCount(order, node.right, key, count), node.red);
        }
        return new Node<E>(node.key, count, node.left, node.right, node.red);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(
                node.key, node.count, node.left, right.left, true);
        return new Node<E>(
                right.key, right.count, newLeft, right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(
                node.key, node.count, left.right, node.right, true);
        return new Node<E>(
                left.key, left.count, left.left, newRight, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        return new Node<E>(
                node.key, node.count,
                color(node.left, !node.left.red),
                color(node.right, !node.right.red),
                !node.red);
    }

    private static <E> Node<E> fixUp(Node<E> node) {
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
        if (isRed(node.right.left)) {
            Node<E> newRight = rotateRight(node.right);
            node = new Node<E>(
                    node.key, node.count, node.left, newRight, node.red);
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

    private static <E> Node<E> min(Node<E> node) {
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
        node = new Node<E>(node.key, node.count,
                deleteMin(node.left), node.right, node.red);
        return fixUp(node);
    }

    private static <E> Node<E> delete(Order<E> order, Node<E> node, E key) {
        if (order.compare(key, node.key) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = new Node<E>(node.key, node.count,
                        delete(order, node.left, key), node.right, node.red);
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            int comparison = order.compare(key, node.key);
            if (comparison == 0 && node.right == null) {
                return null;
            }

            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }
                comparison = order.compare(key, node.key);
                if (comparison == 0) {
                    Node<E> successor = min(node.right);
                    node = new Node<E>(successor.key, successor.count,
                            node.left, deleteMin(node.right), node.red);
                } else {
                    node = new Node<E>(node.key, node.count, node.left,
                            delete(order, node.right, key), node.red);
                }
            }
        }
        return fixUp(node);
    }
}
