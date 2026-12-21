interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public boolean add(T item) {
        requireNonNull(item, "item");

        while (true) {
            Node<T> observed = root;
            Node<T> updated = insert(observed, item);
            if (updated == observed) {
                return false;
            }
            if (isRed(updated)) {
                updated = recolor(updated, false);
            }

            synchronized (commitLock) {
                if (root == observed) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item, "item");

        while (true) {
            Node<T> observed = root;
            if (find(observed, item) == null) {
                return false;
            }

            Node<T> updated = observed;
            if (!isRed(updated.left) && !isRed(updated.right)) {
                updated = recolor(updated, true);
            }
            updated = delete(updated, item);
            if (updated != null && isRed(updated)) {
                updated = recolor(updated, false);
            }

            synchronized (commitLock) {
                if (root == observed) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item, "item");
        return find(root, item) != null;
    }

    public int size() {
        return sizeOf(root);
    }

    public T get(int index) {
        Node<T> current = root;
        if (index < 0 || index >= sizeOf(current)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        int position = index;
        while (current != null) {
            int leftSize = sizeOf(current.left);
            if (position < leftSize) {
                current = current.left;
            } else if (position == leftSize) {
                return current.key;
            } else {
                position -= leftSize + 1;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException("index: " + index);
    }

    public int rank(T item) {
        requireNonNull(item, "item");

        int result = 0;
        Node<T> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.key);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += sizeOf(current.left) + 1;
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
            return sizeOf(root);
        }

        public E get(int index) {
            if (index < 0 || index >= sizeOf(root)) {
                throw new IndexOutOfBoundsException("index: " + index);
            }

            int position = index;
            Node<E> current = root;
            while (current != null) {
                int leftSize = sizeOf(current.left);
                if (position < leftSize) {
                    current = current.left;
                } else if (position == leftSize) {
                    return current.key;
                } else {
                    position -= leftSize + 1;
                    current = current.right;
                }
            }
            throw new IndexOutOfBoundsException("index: " + index);
        }

        public boolean contains(E item) {
            requireNonNull(item, "item");
            return find(root, item, order) != null;
        }
    }

    private static final class Node<E> {
        final E key;
        final Node<E> left;
        final Node<E> right;
        final boolean red;
        final int count;

        Node(E key, Node<E> left, Node<E> right, boolean red) {
            this.key = key;
            this.left = left;
            this.right = right;
            this.red = red;
            this.count = 1 + sizeOf(left) + sizeOf(right);
        }
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, null, null, true);
        }

        int comparison = order.compare(item, node.key);
        if (comparison < 0) {
            Node<T> left = insert(node.left, item);
            if (left == node.left) {
                return node;
            }
            node = new Node<T>(node.key, left, node.right, node.red);
        } else if (comparison > 0) {
            Node<T> right = insert(node.right, item);
            if (right == node.right) {
                return node;
            }
            node = new Node<T>(node.key, node.left, right, node.red);
        } else {
            return node;
        }
        return balance(node);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.key) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = new Node<T>(node.key, delete(node.left, item), node.right, node.red);
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }
            if (order.compare(item, node.key) == 0 && node.right == null) {
                return null;
            }
            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }
                if (order.compare(item, node.key) == 0) {
                    Node<T> successor = minimum(node.right);
                    node = new Node<T>(
                        successor.key,
                        node.left,
                        deleteMinimum(node.right),
                        node.red
                    );
                } else {
                    node = new Node<T>(
                        node.key,
                        node.left,
                        delete(node.right, item),
                        node.red
                    );
                }
            }
        }
        return balance(node);
    }

    private Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<T>(node.key, deleteMinimum(node.left), node.right, node.red);
        return balance(node);
    }

    private Node<T> moveRedLeft(Node<T> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            Node<T> right = rotateRight(node.right);
            node = new Node<T>(node.key, node.left, right, node.red);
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

    private Node<T> balance(Node<T> node) {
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
        Node<T> left = new Node<T>(node.key, node.left, right.left, true);
        return new Node<T>(right.key, left, right.right, node.red);
    }

    private Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> right = new Node<T>(node.key, left.right, node.right, true);
        return new Node<T>(left.key, left.left, right, node.red);
    }

    private Node<T> flipColors(Node<T> node) {
        Node<T> left = recolor(node.left, !node.left.red);
        Node<T> right = recolor(node.right, !node.right.red);
        return new Node<T>(node.key, left, right, !node.red);
    }

    private static <E> Node<E> recolor(Node<E> node, boolean red) {
        return new Node<E>(node.key, node.left, node.right, red);
    }

    private Node<T> find(Node<T> node, T item) {
        return find(node, item, order);
    }

    private static <E> Node<E> find(Node<E> node, E item, Order<E> order) {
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

    private Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static int sizeOf(Node<?> node) {
        return node == null ? 0 : node.count;
    }

    private static void requireNonNull(Object value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
    }
}
