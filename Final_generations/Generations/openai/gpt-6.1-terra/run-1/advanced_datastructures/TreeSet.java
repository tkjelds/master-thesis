interface Order<T> {
    int compare(T left, T right);
}

@TreeSet.ThreadSafe
public class TreeSet<T> {
    @interface ThreadSafe {}

    static final class Node<E> {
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
            this.count = 1 + count(left) + count(right);
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    static int count(Node<?> node) {
        return node == null ? 0 : node.count;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> withColor(Node<E> node, boolean red) {
        return new Node<E>(node.item, node.left, node.right, red);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> newLeft = new Node<E>(
                node.item, node.left, right.left, true);
        return new Node<E>(right.item, newLeft, right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> newRight = new Node<E>(
                node.item, left.right, node.right, true);
        return new Node<E>(left.item, left.left, newRight, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        Node<E> left = withColor(node.left, !node.left.red);
        Node<E> right = withColor(node.right, !node.right.red);
        return new Node<E>(node.item, left, right, !node.red);
    }

    private static <E> Node<E> insert(
            Node<E> node, E item, Order<E> order) {
        if (node == null) {
            return new Node<E>(item, null, null, true);
        }

        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            node = new Node<E>(node.item,
                    insert(node.left, item, order), node.right, node.red);
        } else if (comparison > 0) {
            node = new Node<E>(node.item,
                    node.left, insert(node.right, item, order), node.red);
        } else {
            return node;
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
        if (isRed(node.right.left)) {
            Node<E> right = rotateRight(node.right);
            node = new Node<E>(node.item, node.left, right, node.red);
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

    private static <E> Node<E> deleteMinimum(Node<E> node) {
        if (node.left == null) {
            return null;
        }
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        node = new Node<E>(node.item, deleteMinimum(node.left),
                node.right, node.red);
        return balance(node);
    }

    private static <E> Node<E> delete(
            Node<E> node, E item, Order<E> order) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            node = new Node<E>(node.item,
                    delete(node.left, item, order), node.right, node.red);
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
                node = new Node<E>(successor.item, node.left,
                        deleteMinimum(node.right), node.red);
            } else {
                node = new Node<E>(node.item, node.left,
                        delete(node.right, item, order), node.red);
            }
        }
        return balance(node);
    }

    static <E> boolean containsNode(Node<E> node, E item, Order<E> order) {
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

    static <E> E getNode(Node<E> node, int index) {
        if (index < 0 || index >= count(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (true) {
            int leftCount = count(node.left);
            if (index < leftCount) {
                node = node.left;
            } else if (index == leftCount) {
                return node.item;
            } else {
                index -= leftCount + 1;
                node = node.right;
            }
        }
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writeLock) {
            Node<T> current = root;
            if (containsNode(current, item, order)) {
                return false;
            }
            Node<T> updated = insert(current, item, order);
            root = withColor(updated, false);
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writeLock) {
            Node<T> current = root;
            if (!containsNode(current, item, order)) {
                return false;
            }
            if (!isRed(current.left) && !isRed(current.right)) {
                current = withColor(current, true);
            }
            Node<T> updated = delete(current, item, order);
            if (updated != null) {
                updated = withColor(updated, false);
            }
            root = updated;
            return true;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Node<T> current = root;
        return containsNode(current, item, order);
    }

    public int size() {
        Node<T> current = root;
        return count(current);
    }

    public T get(int index) {
        Node<T> current = root;
        return getNode(current, index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Node<T> node = root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                result += count(node.left) + 1;
                node = node.right;
            } else {
                return result + count(node.left);
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        Node<T> current = root;
        return new Snapshot<T>(current, order);
    }
}

@Snapshot.ThreadSafe
final class Snapshot<T> {
    @interface ThreadSafe {}

    private final TreeSet.Node<T> root;
    private final Order<T> order;

    Snapshot(TreeSet.Node<T> root, Order<T> order) {
        this.root = root;
        this.order = order;
    }

    public int size() {
        return TreeSet.count(root);
    }

    public T get(int index) {
        return TreeSet.getNode(root, index);
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        return TreeSet.containsNode(root, item, order);
    }
}
