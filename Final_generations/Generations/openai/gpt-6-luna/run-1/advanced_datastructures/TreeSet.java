@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    public interface Order<E> {
        int compare(E left, E right);
    }

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private final Order<T> order;
    private final Object publicationLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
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
            updated = recolor(updated, BLACK);

            synchronized (publicationLock) {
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
            updated = recolor(updated, BLACK);

            synchronized (publicationLock) {
                if (root == base) {
                    root = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        requireNonNull(item);
        Node<T> captured = root;
        return find(captured, item) != null;
    }

    public int size() {
        Node<T> captured = root;
        return sizeOf(captured);
    }

    public T get(int index) {
        Node<T> captured = root;
        int count = sizeOf(captured);
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException();
        }

        Node<T> current = captured;
        int remaining = index;
        while (current != null) {
            int leftSize = sizeOf(current.left);
            if (remaining < leftSize) {
                current = current.left;
            } else if (remaining == leftSize) {
                return current.key;
            } else {
                remaining -= leftSize + 1;
                current = current.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }

    public int rank(T item) {
        requireNonNull(item);
        Node<T> captured = root;
        int result = 0;
        Node<T> current = captured;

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
        Node<T> captured = root;
        return new Snapshot<T>(order, captured);
    }

    public static final class Snapshot<E> {
        private final Order<E> order;
        private final Node<E> root;

        private Snapshot(Order<E> order, Node<E> root) {
            this.order = order;
            this.root = root;
        }

        public int size() {
            return sizeOf(root);
        }

        public E get(int index) {
            int count = sizeOf(root);
            if (index < 0 || index >= count) {
                throw new IndexOutOfBoundsException();
            }

            Node<E> current = root;
            int remaining = index;
            while (current != null) {
                int leftSize = sizeOf(current.left);
                if (remaining < leftSize) {
                    current = current.left;
                } else if (remaining == leftSize) {
                    return current.key;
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

    private static final class Node<E> {
        final E key;
        final Node<E> left;
        final Node<E> right;
        final boolean color;
        final int size;

        Node(E key, Node<E> left, Node<E> right, boolean color) {
            this.key = key;
            this.left = left;
            this.right = right;
            this.color = color;
            this.size = 1 + sizeOf(left) + sizeOf(right);
        }
    }

    private static void requireNonNull(Object value) {
        if (value == null) {
            throw new NullPointerException();
        }
    }

    private static int sizeOf(Node<?> node) {
        return node == null ? 0 : node.size;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.color == RED;
    }

    private static <E> Node<E> recolor(Node<E> node, boolean color) {
        if (node == null || node.color == color) {
            return node;
        }
        return new Node<E>(node.key, node.left, node.right, color);
    }

    private static <E> Node<E> find(Node<E> node, E item, Order<E> order) {
        Node<E> current = node;
        while (current != null) {
            int comparison = order.compare(item, current.key);
            if (comparison == 0) {
                return current;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return null;
    }

    private Node<T> find(Node<T> node, T item) {
        return find(node, item, order);
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, null, null, RED);
        }

        int comparison = order.compare(item, node.key);
        Node<T> updated;
        if (comparison < 0) {
            updated = new Node<T>(node.key, insert(node.left, item), node.right, node.color);
        } else if (comparison > 0) {
            updated = new Node<T>(node.key, node.left, insert(node.right, item), node.color);
        } else {
            return node;
        }

        if (isRed(updated.right) && !isRed(updated.left)) {
            updated = rotateLeft(updated);
        }
        if (isRed(updated.left) && isRed(updated.left.left)) {
            updated = rotateRight(updated);
        }
        if (isRed(updated.left) && isRed(updated.right)) {
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<T> delete(Node<T> node, T item) {
        Node<T> current = node;
        int comparison = order.compare(item, current.key);

        if (comparison < 0) {
            if (current.left != null) {
                if (!isRed(current.left) && !isRed(current.left.left)) {
                    current = moveRedLeft(current);
                }
                current = new Node<T>(
                    current.key,
                    delete(current.left, item),
                    current.right,
                    current.color
                );
            }
        } else {
            if (isRed(current.left)) {
                current = rotateRight(current);
            }

            comparison = order.compare(item, current.key);
            if (comparison == 0 && current.right == null) {
                return null;
            }

            if (current.right != null) {
                if (!isRed(current.right) && !isRed(current.right.left)) {
                    current = moveRedRight(current);
                }

                comparison = order.compare(item, current.key);
                if (comparison == 0) {
                    Node<T> successor = minimum(current.right);
                    current = new Node<T>(
                        successor.key,
                        current.left,
                        deleteMinimum(current.right),
                        current.color
                    );
                } else {
                    current = new Node<T>(
                        current.key,
                        current.left,
                        delete(current.right, item),
                        current.color
                    );
                }
            }
        }
        return balance(current);
    }

    private Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }

        Node<T> current = node;
        if (!isRed(current.left) && !isRed(current.left.left)) {
            current = moveRedLeft(current);
        }
        current = new Node<T>(
            current.key,
            deleteMinimum(current.left),
            current.right,
            current.color
        );
        return balance(current);
    }

    private Node<T> minimum(Node<T> node) {
        Node<T> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private Node<T> moveRedLeft(Node<T> node) {
        Node<T> current = flipColors(node);
        if (current.right != null && isRed(current.right.left)) {
            Node<T> newRight = rotateRight(current.right);
            current = new Node<T>(current.key, current.left, newRight, current.color);
            current = rotateLeft(current);
            current = flipColors(current);
        }
        return current;
    }

    private Node<T> moveRedRight(Node<T> node) {
        Node<T> current = flipColors(node);
        if (current.left != null && isRed(current.left.left)) {
            current = rotateRight(current);
            current = flipColors(current);
        }
        return current;
    }

    private Node<T> balance(Node<T> node) {
        Node<T> current = node;
        if (isRed(current.right)) {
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

    private Node<T> rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        Node<T> newLeft = new Node<T>(node.key, node.left, right.left, RED);
        return new Node<T>(right.key, newLeft, right.right, node.color);
    }

    private Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> newRight = new Node<T>(node.key, left.right, node.right, RED);
        return new Node<T>(left.key, left.left, newRight, node.color);
    }

    private Node<T> flipColors(Node<T> node) {
        return new Node<T>(
            node.key,
            recolor(node.left, !node.left.color),
            recolor(node.right, !node.right.color),
            !node.color
        );
    }
}
