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

        Node(E item, boolean red, Node<E> left, Node<E> right) {
            this.item = item;
            this.red = red;
            this.left = left;
            this.right = right;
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

    /*
     * Writers wait for other writers on this set. Readers use immutable nodes
     * and do not acquire the writer lock. Comparator calls are synchronized
     * individually so that the same Order can safely be shared by snapshots
     * and collections.
     */
    private static <E> int compare(Order<E> order, E left, E right) {
        synchronized (order) {
            return order.compare(left, right);
        }
    }

    private static int count(Node<?> node) {
        return node == null ? 0 : node.count;
    }

    private static boolean isRed(Node<?> node) {
        return node != null && node.red;
    }

    private static <E> Node<E> withColor(Node<E> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<E>(node.item, red, node.left, node.right);
    }

    private static <E> Node<E> rotateLeft(Node<E> h) {
        Node<E> x = h.right;
        Node<E> newLeft = new Node<E>(h.item, true, h.left, x.left);
        return new Node<E>(x.item, h.red, newLeft, x.right);
    }

    private static <E> Node<E> rotateRight(Node<E> h) {
        Node<E> x = h.left;
        Node<E> newRight = new Node<E>(h.item, true, x.right, h.right);
        return new Node<E>(x.item, h.red, x.left, newRight);
    }

    private static <E> Node<E> flipColors(Node<E> h) {
        Node<E> left = h.left == null ? null : withColor(h.left, !h.left.red);
        Node<E> right = h.right == null ? null : withColor(h.right, !h.right.red);
        return new Node<E>(h.item, !h.red, left, right);
    }

    private static <E> Node<E> fixUp(Node<E> h) {
        if (isRed(h.right)) {
            h = rotateLeft(h);
        }
        if (isRed(h.left) && isRed(h.left.left)) {
            h = rotateRight(h);
        }
        if (isRed(h.left) && isRed(h.right)) {
            h = flipColors(h);
        }
        return h;
    }

    private Node<T> insert(Node<T> h, T item) {
        if (h == null) {
            return new Node<T>(item, true, null, null);
        }

        int c = compare(order, item, h.item);
        if (c < 0) {
            h = new Node<T>(h.item, h.red, insert(h.left, item), h.right);
        } else if (c > 0) {
            h = new Node<T>(h.item, h.red, h.left, insert(h.right, item));
        } else {
            return h;
        }

        if (isRed(h.right) && !isRed(h.left)) {
            h = rotateLeft(h);
        }
        if (isRed(h.left) && isRed(h.left.left)) {
            h = rotateRight(h);
        }
        if (isRed(h.left) && isRed(h.right)) {
            h = flipColors(h);
        }
        return h;
    }

    private static <E> Node<E> moveRedLeft(Node<E> h) {
        h = flipColors(h);
        if (h.right != null && isRed(h.right.left)) {
            Node<E> right = rotateRight(h.right);
            h = new Node<E>(h.item, h.red, h.left, right);
            h = rotateLeft(h);
            h = flipColors(h);
        }
        return h;
    }

    private static <E> Node<E> moveRedRight(Node<E> h) {
        h = flipColors(h);
        if (h.left != null && isRed(h.left.left)) {
            h = rotateRight(h);
            h = flipColors(h);
        }
        return h;
    }

    private static <E> Node<E> minimum(Node<E> h) {
        while (h.left != null) {
            h = h.left;
        }
        return h;
    }

    private static <E> Node<E> deleteMinimum(Node<E> h) {
        if (h.left == null) {
            return null;
        }
        if (!isRed(h.left) && !isRed(h.left.left)) {
            h = moveRedLeft(h);
        }
        h = new Node<E>(h.item, h.red, deleteMinimum(h.left), h.right);
        return fixUp(h);
    }

    private Node<T> delete(Node<T> h, T item) {
        if (compare(order, item, h.item) < 0) {
            if (h.left != null) {
                if (!isRed(h.left) && !isRed(h.left.left)) {
                    h = moveRedLeft(h);
                }
                h = new Node<T>(h.item, h.red, delete(h.left, item), h.right);
            }
        } else {
            if (isRed(h.left)) {
                h = rotateRight(h);
            }
            if (compare(order, item, h.item) == 0 && h.right == null) {
                return null;
            }
            if (h.right != null) {
                if (!isRed(h.right) && !isRed(h.right.left)) {
                    h = moveRedRight(h);
                }
                if (compare(order, item, h.item) == 0) {
                    Node<T> successor = minimum(h.right);
                    h = new Node<T>(
                            successor.item, h.red, h.left, deleteMinimum(h.right));
                } else {
                    h = new Node<T>(h.item, h.red, h.left, delete(h.right, item));
                }
            }
        }
        return fixUp(h);
    }

    static <E> boolean containsIn(Node<E> node, Order<E> order, E item) {
        while (node != null) {
            int c = compare(order, item, node.item);
            if (c < 0) {
                node = node.left;
            } else if (c > 0) {
                node = node.right;
            } else {
                return true;
            }
        }
        return false;
    }

    static <E> E elementAt(Node<E> node, int index) {
        if (index < 0 || index >= count(node)) {
            throw new IndexOutOfBoundsException();
        }
        while (node != null) {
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
        throw new IndexOutOfBoundsException();
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writerLock) {
            Node<T> current = root;
            if (containsIn(current, order, item)) {
                return false;
            }
            if (count(current) == Integer.MAX_VALUE) {
                throw new IllegalStateException("Set size exceeds int capacity");
            }
            Node<T> updated = insert(current, item);
            root = withColor(updated, false);
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        synchronized (writerLock) {
            Node<T> current = root;
            if (!containsIn(current, order, item)) {
                return false;
            }
            if (!isRed(current.left) && !isRed(current.right)) {
                current = withColor(current, true);
            }
            Node<T> updated = delete(current, item);
            root = withColor(updated, false);
            return true;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Node<T> current = root;
        return containsIn(current, order, item);
    }

    public int size() {
        Node<T> current = root;
        return count(current);
    }

    public T get(int index) {
        Node<T> current = root;
        return elementAt(current, index);
    }

    public int rank(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        Node<T> node = root;
        int result = 0;
        while (node != null) {
            int c = compare(order, item, node.item);
            if (c < 0) {
                node = node.left;
            } else if (c > 0) {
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
        return root == null ? 0 : root.count;
    }

    public T get(int index) {
        return TreeSet.elementAt(root, index);
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        return TreeSet.containsIn(root, order, item);
    }
}
