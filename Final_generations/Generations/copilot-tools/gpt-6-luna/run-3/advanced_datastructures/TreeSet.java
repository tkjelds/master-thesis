@TreeSet.ThreadSafe
public final class TreeSet<T> {
    @interface ThreadSafe {}

    public interface Order<T> {
        int compare(T left, T right);
    }

    public static final class Snapshot<T> {
        private final Node<T> root;
        private final Order<T> order;

        private Snapshot(Node<T> root, Order<T> order) {
            this.root = root;
            this.order = order;
        }

        public int size() {
            return count(root);
        }

        public T get(int index) {
            return valueAt(root, index);
        }

        public boolean contains(T item) {
            if (item == null) {
                throw new NullPointerException();
            }

            Node<T> node = root;
            while (node != null) {
                int comparison = order.compare(item, node.item);
                if (comparison == 0) {
                    return true;
                }
                node = comparison < 0 ? node.left : node.right;
            }
            return false;
        }
    }

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<T> {
        final T item;
        final Node<T> left;
        final Node<T> right;
        final boolean red;
        final int count;

        Node(T item, Node<T> left, Node<T> right, boolean red) {
            this.item = item;
            this.left = left;
            this.right = right;
            this.red = red;
            this.count = 1 + count(left) + count(right);
        }
    }

    private final Order<T> order;
    private final Object writerLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (writerLock) {
            Node<T> current = root;
            if (find(current, item) != null) {
                return false;
            }

            Node<T> updated = insert(current, item);
            root = paint(updated, BLACK);
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (writerLock) {
            Node<T> current = root;
            if (find(current, item) == null) {
                return false;
            }

            Node<T> prepared = current;
            if (!isRed(prepared.left) && !isRed(prepared.right)) {
                prepared = paint(prepared, RED);
            }
            Node<T> updated = delete(prepared, item);
            root = paint(updated, BLACK);
            return true;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        return find(root, item) != null;
    }

    public int size() {
        return count(root);
    }

    public T get(int index) {
        return valueAt(root, index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        int result = 0;
        Node<T> node = root;
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison <= 0) {
                if (comparison == 0) {
                    return result + count(node.left);
                }
                node = node.left;
            } else {
                result += count(node.left) + 1;
                node = node.right;
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(root, order);
    }

    private Node<T> find(Node<T> node, T item) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison == 0) {
                return node;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return null;
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, null, null, RED);
        }

        int comparison = order.compare(item, node.item);
        Node<T> updated;
        if (comparison < 0) {
            updated = new Node<T>(node.item, insert(node.left, item), node.right, node.red);
        } else {
            updated = new Node<T>(node.item, node.left, insert(node.right, item), node.red);
        }
        return balance(updated);
    }

    private Node<T> delete(Node<T> node, T item) {
        Node<T> updated = node;

        if (order.compare(item, updated.item) < 0) {
            if (!isRed(updated.left) && !isRed(leftOf(updated.left))) {
                updated = moveRedLeft(updated);
            }
            updated = withLeft(updated, delete(updated.left, item));
        } else {
            if (isRed(updated.left)) {
                updated = rotateRight(updated);
            }

            if (order.compare(item, updated.item) == 0 && updated.right == null) {
                return null;
            }

            if (!isRed(updated.right) && !isRed(leftOf(updated.right))) {
                updated = moveRedRight(updated);
            }

            if (order.compare(item, updated.item) == 0) {
                Node<T> successor = minimum(updated.right);
                updated = new Node<T>(
                    successor.item,
                    updated.left,
                    deleteMinimum(updated.right),
                    updated.red
                );
            } else {
                updated = withRight(updated, delete(updated.right, item));
            }
        }

        return balance(updated);
    }

    private Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }

        Node<T> updated = node;
        if (!isRed(updated.left) && !isRed(leftOf(updated.left))) {
            updated = moveRedLeft(updated);
        }
        updated = withLeft(updated, deleteMinimum(updated.left));
        return balance(updated);
    }

    private Node<T> minimum(Node<T> node) {
        Node<T> current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private Node<T> moveRedLeft(Node<T> node) {
        Node<T> updated = flipColors(node);
        if (isRed(leftOf(updated.right))) {
            updated = withRight(updated, rotateRight(updated.right));
            updated = rotateLeft(updated);
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<T> moveRedRight(Node<T> node) {
        Node<T> updated = flipColors(node);
        if (isRed(leftOf(updated.left))) {
            updated = rotateRight(updated);
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<T> balance(Node<T> node) {
        Node<T> updated = node;
        if (isRed(updated.right) && !isRed(updated.left)) {
            updated = rotateLeft(updated);
        }
        if (isRed(updated.left) && isRed(leftOf(updated.left))) {
            updated = rotateRight(updated);
        }
        if (isRed(updated.left) && isRed(updated.right)) {
            updated = flipColors(updated);
        }
        return updated;
    }

    private Node<T> rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        Node<T> newLeft = new Node<T>(node.item, node.left, right.left, RED);
        return new Node<T>(right.item, newLeft, right.right, node.red);
    }

    private Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> newRight = new Node<T>(node.item, left.right, node.right, RED);
        return new Node<T>(left.item, left.left, newRight, node.red);
    }

    private Node<T> flipColors(Node<T> node) {
        return new Node<T>(
            node.item,
            toggleColor(node.left),
            toggleColor(node.right),
            !node.red
        );
    }

    private Node<T> toggleColor(Node<T> node) {
        return node == null ? null : paint(node, !node.red);
    }

    private Node<T> paint(Node<T> node, boolean red) {
        return node == null ? null : new Node<T>(node.item, node.left, node.right, red);
    }

    private Node<T> withLeft(Node<T> node, Node<T> left) {
        return new Node<T>(node.item, left, node.right, node.red);
    }

    private Node<T> withRight(Node<T> node, Node<T> right) {
        return new Node<T>(node.item, node.left, right, node.red);
    }

    private static <T> Node<T> leftOf(Node<T> node) {
        return node == null ? null : node.left;
    }

    private static <T> boolean isRed(Node<T> node) {
        return node != null && node.red;
    }

    private static <T> int count(Node<T> node) {
        return node == null ? 0 : node.count;
    }

    private static <T> T valueAt(Node<T> root, int index) {
        int size = count(root);
        if (index < 0 || index >= size) {
            throw new IndexOutOfBoundsException();
        }

        Node<T> node = root;
        int position = index;
        while (node != null) {
            int leftCount = count(node.left);
            if (position < leftCount) {
                node = node.left;
            } else if (position == leftCount) {
                return node.item;
            } else {
                position -= leftCount + 1;
                node = node.right;
            }
        }
        throw new IndexOutOfBoundsException();
    }
}
