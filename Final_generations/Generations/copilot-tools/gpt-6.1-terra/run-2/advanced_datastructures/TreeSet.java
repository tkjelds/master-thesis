interface Order<T> {
    int compare(T left, T right);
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
        return TreeSet.getFrom(root, index);
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        return TreeSet.containsIn(root, item, order);
    }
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
            this.count = 1 + TreeSet.count(left) + TreeSet.count(right);
        }
    }

    private final Order<T> order;
    private final Object writeLock = new Object();
    private volatile Node<T> root;

    public TreeSet(Order<T> order) {
        if (order == null) throw new NullPointerException();
        this.order = order;
    }

    // Writers serialize with each other; reads and snapshots never wait for them.
    public boolean add(T item) {
        if (item == null) throw new NullPointerException();
        synchronized (writeLock) {
            Node<T> oldRoot = root;
            Node<T> newRoot = insert(oldRoot, item);
            if (newRoot == oldRoot) return false;
            root = color(newRoot, false);
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) throw new NullPointerException();
        synchronized (writeLock) {
            Node<T> oldRoot = root;
            if (!containsIn(oldRoot, item, order)) return false;
            Node<T> newRoot = oldRoot;
            if (!isRed(newRoot.left) && !isRed(newRoot.right)) {
                newRoot = color(newRoot, true);
            }
            newRoot = delete(newRoot, item);
            root = color(newRoot, false);
            return true;
        }
    }

    public boolean contains(T item) {
        if (item == null) throw new NullPointerException();
        return containsIn(root, item, order);
    }

    public int size() {
        return count(root);
    }

    public T get(int index) {
        return getFrom(root, index);
    }

    public int rank(T item) {
        if (item == null) throw new NullPointerException();
        Node<T> node = root;
        int result = 0;
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison < 0) {
                node = node.left;
            } else if (comparison > 0) {
                result += 1 + count(node.left);
                node = node.right;
            } else {
                return result + count(node.left);
            }
        }
        return result;
    }

    public Snapshot<T> snapshot() {
        return new Snapshot<T>(root, order);
    }

    static <E> int count(Node<E> node) {
        return node == null ? 0 : node.count;
    }

    static <E> boolean containsIn(Node<E> node, E item, Order<E> order) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
            if (comparison < 0) node = node.left;
            else if (comparison > 0) node = node.right;
            else return true;
        }
        return false;
    }

    static <E> E getFrom(Node<E> node, int index) {
        if (index < 0 || index >= count(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (true) {
            int leftCount = count(node.left);
            if (index < leftCount) {
                node = node.left;
            } else if (index > leftCount) {
                index -= leftCount + 1;
                node = node.right;
            } else {
                return node.item;
            }
        }
    }

    private static <E> boolean isRed(Node<E> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> color(Node<E> node, boolean red) {
        if (node == null || node.red == red) return node;
        return new Node<E>(node.item, node.left, node.right, red);
    }

    private static <E> Node<E> rotateLeft(Node<E> node) {
        Node<E> right = node.right;
        Node<E> left = new Node<E>(node.item, node.left, right.left, true);
        return new Node<E>(right.item, left, right.right, node.red);
    }

    private static <E> Node<E> rotateRight(Node<E> node) {
        Node<E> left = node.left;
        Node<E> right = new Node<E>(node.item, left.right, node.right, true);
        return new Node<E>(left.item, left.left, right, node.red);
    }

    private static <E> Node<E> flipColors(Node<E> node) {
        return new Node<E>(node.item, color(node.left, !node.left.red),
                color(node.right, !node.right.red), !node.red);
    }

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) return new Node<T>(item, null, null, true);
        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            Node<T> left = insert(node.left, item);
            if (left == node.left) return node;
            node = new Node<T>(node.item, left, node.right, node.red);
        } else if (comparison > 0) {
            Node<T> right = insert(node.right, item);
            if (right == node.right) return node;
            node = new Node<T>(node.item, node.left, right, node.red);
        } else {
            return node;
        }

        if (isRed(node.right) && !isRed(node.left)) node = rotateLeft(node);
        if (isRed(node.left) && isRed(node.left.left)) node = rotateRight(node);
        if (isRed(node.left) && isRed(node.right)) node = flipColors(node);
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
        if (isRed(node.right)) node = rotateLeft(node);
        if (isRed(node.left) && isRed(node.left.left)) node = rotateRight(node);
        if (isRed(node.left) && isRed(node.right)) node = flipColors(node);
        return node;
    }

    private static <E> Node<E> deleteMin(Node<E> node) {
        if (node.left == null) return null;
        if (!isRed(node.left) && !isRed(node.left.left)) {
            node = moveRedLeft(node);
        }
        Node<E> left = deleteMin(node.left);
        return balance(new Node<E>(node.item, left, node.right, node.red));
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(node.left.left)) {
                node = moveRedLeft(node);
            }
            Node<T> left = delete(node.left, item);
            node = new Node<T>(node.item, left, node.right, node.red);
        } else {
            if (isRed(node.left)) node = rotateRight(node);
            if (order.compare(item, node.item) == 0 && node.right == null) {
                return null;
            }
            if (!isRed(node.right) && !isRed(node.right.left)) {
                node = moveRedRight(node);
            }
            if (order.compare(item, node.item) == 0) {
                Node<T> min = node.right;
                while (min.left != null) min = min.left;
                node = new Node<T>(min.item, node.left, deleteMin(node.right), node.red);
            } else {
                Node<T> right = delete(node.right, item);
                node = new Node<T>(node.item, node.left, right, node.red);
            }
        }
        return balance(node);
    }
}
