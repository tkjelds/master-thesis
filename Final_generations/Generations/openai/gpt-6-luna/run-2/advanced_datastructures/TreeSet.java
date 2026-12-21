@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E value;
        final Node<E> left;
        final Node<E> right;
        final boolean red;
        final int size;

        Node(E value, Node<E> left, Node<E> right, boolean red) {
            this.value = value;
            this.left = left;
            this.right = right;
            this.red = red;
            this.size = 1 + nodeSize(left) + nodeSize(right);
        }
    }

    private final Order<? super T> order;
    private final Object commitLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<? super T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
    }

    public boolean add(T item) {
        requireNonNull(item);

        for (;;) {
            Node<T> base = root;
            if (find(base, item) != null) {
                return false;
            }

            Node<T> updated = insert(base, item);
            if (updated.red) {
                updated = recolor(updated, BLACK);
            }

            synchronized (commitLock) {
                if (root == base) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        requireNonNull(item);

        for (;;) {
            Node<T> base = root;
            if (find(base, item) == null) {
                return false;
            }

            Node<T> prepared = base;
            if (!isRed(prepared.left) && !isRed(prepared.right)) {
                prepared = recolor(prepared, RED);
            }

            Node<T> updated = delete(prepared, item);
            if (updated != null && updated.red) {
                updated = recolor(updated, BLACK);
            }

            synchronized (commitLock) {
                if (root == base) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        return find(root, item) != null;
    }

    public int size() {
        return nodeSize(root);
    }

    public T get(int index) {
        Node<T> captured = root;
        if (index < 0 || index >= nodeSize(captured)) {
            throw new IndexOutOfBoundsException("index: " + index);
        }

        Node<T> current = captured;
        int position = index;
        while (current != null) {
            int leftSize = nodeSize(current.left);
            if (position < leftSize) {
                current = current.left;
            } else if (position == leftSize) {
                return current.value;
            } else {
                position -= leftSize + 1;
                current = current.right;
            }
        }

        throw new IndexOutOfBoundsException("index: " + index);
    }

    public int rank(T item) {
        requireNonNull(item);

        int result = 0;
        Node<T> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.value);
            if (comparison <= 0) {
                current = current.left;
            } else {
                result += nodeSize(current.left) + 1;
                current = current.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(order, root);
    }

    public static final class Snapshot<E> {
        private final Order<? super E> order;
        private final Node<E> root;

        private Snapshot(Order<? super E> order, Node<E> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return nodeSize(root);
        }

        public E get(int index) {
            if (index < 0 || index >= nodeSize(root)) {
                throw new IndexOutOfBoundsException("index: " + index);
            }

            Node<E> current = root;
            int position = index;
            while (current != null) {
                int leftSize = nodeSize(current.left);
                if (position < leftSize) {
                    current = current.left;
                } else if (position == leftSize) {
                    return current.value;
                } else {
                    position -= leftSize + 1;
                    current = current.right;
                }
            }

            throw new IndexOutOfBoundsException("index: " + index);
        }

        public boolean contains(E item) {
            requireNonNull(item);
            return find(root, item, order) != null;
        }
    }

    private static void requireNonNull(Object item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
    }

    private static int nodeSize(Node<?> node) {
        return node == null ? 0 : node.size;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> recolor(Node<E> node, boolean red) {
        return new Node<E>(node.value, node.left, node.right, red);
    }

    private Node<T> find(Node<T> node, T item) {
        return find(node, item, order);
    }

    private static <E> Node<E> find(
            Node<E> node, E item, Order<? super E> order) {
        Node<E> current = node;
        while (current != null) {
            int comparison = order.compare(item, current.value);
            if (comparison == 0) {
                return current;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return null;
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, null, null, RED);
        }

        int comparison = order.compare(item, node.value);
        Node<T> updated;
        if (comparison < 0) {
            updated = new Node<T>(node.value, insert(node.left, item),
                    node.right, node.red);
        } else {
            updated = new Node<T>(node.value, node.left,
                    insert(node.right, item), node.red);
        }
        return fixUp(updated);
    }

    private Node<T> delete(Node<T> node, T item) {
        Node<T> current = node;

        if (order.compare(item, current.value) < 0) {
            if (current.left != null) {
                if (!isRed(current.left) && !isRed(current.left.left)) {
                    current = moveRedLeft(current);
                }
                current = new Node<T>(current.value,
                        delete(current.left, item), current.right, current.red);
            }
        } else {
            if (isRed(current.left)) {
                current = rotateRight(current);
            }

            int comparison = order.compare(item, current.value);
            if (comparison == 0 && current.right == null) {
                return null;
            }

            if (current.right != null) {
                if (!isRed(current.right) && !isRed(current.right.left)) {
                    current = moveRedRight(current);
                }

                comparison = order.compare(item, current.value);
                if (comparison == 0) {
                    Node<T> successor = minimum(current.right);
                    current = new Node<T>(successor.value, current.left,
                            deleteMin(current.right), current.red);
                } else {
                    current = new Node<T>(current.value, current.left,
                            delete(current.right, item), current.red);
                }
            }
        }

        return fixUp(current);
    }

    private Node<T> deleteMin(Node<T> node) {
        if (node.left == null) {
            return null;
        }

        Node<T> current = node;
        if (!isRed(current.left) && !isRed(current.left.left)) {
            current = moveRedLeft(current);
        }
        current = new Node<T>(current.value, deleteMin(current.left),
                current.right, current.red);
        return fixUp(current);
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
        Node<E> newLeft = new Node<E>(node.value, node.left, right.left, RED);
        return new Node<E>(right.value, newLeft, right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(node.value, left.right, node.right, RED);
        return new Node<E>(left.value, left.left, newRight, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = node.left == null ? null
                : recolor(node.left, !node.left.red);
        Node<E> right = node.right == null ? null
                : recolor(node.right, !node.right.red);
        return new Node<E>(node.value, left, right, !node.red);
    }

    private static <E> Node<E> moveRedLeft(Node<E> node) {
        Node<E> current = flipColors(node);
        if (current.right != null && isRed(current.right.left)) {
            Node<E> newRight = rotateRight(current.right);
            current = new Node<E>(current.value, current.left, newRight,
                    current.red);
            current = rotateLeft(current);
            current = flipColors(current);
        }
        return current;
    }

    private static <E> Node<E> moveRedRight(Node<E> node) {
        Node<E> current = flipColors(node);
        if (current.left != null && isRed(current.left.left)) {
            current = rotateRight(current);
            current = flipColors(current);
        }
        return current;
    }

    private static <E> Node<E> fixUp(Node<E> node) {
        Node<E> current = node;
        if (isRed(current.right) && !isRed(current.left)) {
            current = rotateLeft(current);
        }
        if (isRed(current.left) && isRed(current.left.left)) {
            current = rotateRight(current);
        }
        if (isRed(current.left) && isRed(current.right)) {
            current = flipColors(current);
        }
        return current;
    }
}
