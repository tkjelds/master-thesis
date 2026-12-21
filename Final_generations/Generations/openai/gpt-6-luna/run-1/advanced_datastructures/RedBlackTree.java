interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E item;
        final boolean red;
        final Node<E> left;
        final Node<E> right;

        Node(E item, boolean red, Node<E> left, Node<E> right) {
            this.item = item;
            this.red = red;
            this.left = left;
            this.right = right;
        }
    }

    private static final class State<E> {
        final Node<E> root;
        final int size;

        State(Node<E> root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private final Order<T> order;
    private volatile State<T> state;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.state = new State<T>(null, 0);
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            State<T> observed = state;
            if (find(observed.root, item) != null) {
                return false;
            }

            Node<T> newRoot = insert(observed.root, item);
            if (newRoot.red) {
                newRoot = recolor(newRoot, BLACK);
            }
            State<T> replacement = new State<T>(newRoot, observed.size + 1);

            synchronized (this) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            State<T> observed = state;
            if (find(observed.root, item) == null) {
                return false;
            }

            Node<T> root = observed.root;
            if (!isRed(root.left) && !isRed(root.right)) {
                root = recolor(root, RED);
            }
            root = delete(root, item);
            if (root != null && root.red) {
                root = recolor(root, BLACK);
            }

            State<T> replacement = new State<T>(root, observed.size - 1);
            synchronized (this) {
                if (state == observed) {
                    state = replacement;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }
        State<T> observed = state;
        return find(observed.root, item) != null;
    }

    public T first() {
        State<T> observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("tree is empty");
        }
        Node<T> node = observed.root;
        while (node.left != null) {
            node = node.left;
        }
        return node.item;
    }

    public T last() {
        State<T> observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("tree is empty");
        }
        Node<T> node = observed.root;
        while (node.right != null) {
            node = node.right;
        }
        return node.item;
    }

    public int size() {
        return state.size;
    }

    public Object[] snapshot() {
        State<T> observed = state;
        Object[] result = new Object[observed.size];
        fillSnapshot(observed.root, result, new int[] { 0 });
        return result;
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
            return new Node<T>(item, RED, null, null);
        }

        int comparison = order.compare(item, node.item);
        Node<T> updated;
        if (comparison < 0) {
            updated = new Node<T>(node.item, node.red, insert(node.left, item), node.right);
        } else {
            updated = new Node<T>(node.item, node.red, node.left, insert(node.right, item));
        }
        return fixUp(updated);
    }

    private Node<T> delete(Node<T> node, T item) {
        Node<T> current = node;

        if (order.compare(item, current.item) < 0) {
            if (current.left != null) {
                if (!isRed(current.left) && !isRed(current.left.left)) {
                    current = moveRedLeft(current);
                }
                current = withLeft(current, delete(current.left, item));
            }
        } else {
            if (isRed(current.left)) {
                current = rotateRight(current);
            }

            if (order.compare(item, current.item) == 0 && current.right == null) {
                return null;
            }

            if (current.right != null) {
                if (!isRed(current.right) && !isRed(current.right.left)) {
                    current = moveRedRight(current);
                }

                if (order.compare(item, current.item) == 0) {
                    Node<T> successor = minimum(current.right);
                    current = new Node<T>(
                            successor.item,
                            current.red,
                            current.left,
                            deleteMinimum(current.right));
                } else {
                    current = withRight(current, delete(current.right, item));
                }
            }
        }

        return fixUp(current);
    }

    private Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }

        Node<T> current = node;
        if (!isRed(current.left) && !isRed(current.left.left)) {
            current = moveRedLeft(current);
        }
        current = withLeft(current, deleteMinimum(current.left));
        return fixUp(current);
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
            current = withRight(current, rotateRight(current.right));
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

    private Node<T> fixUp(Node<T> node) {
        Node<T> current = node;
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

    private Node<T> rotateLeft(Node<T> node) {
        Node<T> right = node.right;
        Node<T> newLeft = new Node<T>(node.item, RED, node.left, right.left);
        return new Node<T>(right.item, node.red, newLeft, right.right);
    }

    private Node<T> rotateRight(Node<T> node) {
        Node<T> left = node.left;
        Node<T> newRight = new Node<T>(node.item, RED, left.right, node.right);
        return new Node<T>(left.item, node.red, left.left, newRight);
    }

    private Node<T> flipColors(Node<T> node) {
        Node<T> left = node.left == null ? null : recolor(node.left, !node.left.red);
        Node<T> right = node.right == null ? null : recolor(node.right, !node.right.red);
        return new Node<T>(node.item, !node.red, left, right);
    }

    private Node<T> recolor(Node<T> node, boolean red) {
        return new Node<T>(node.item, red, node.left, node.right);
    }

    private Node<T> withLeft(Node<T> node, Node<T> left) {
        return new Node<T>(node.item, node.red, left, node.right);
    }

    private Node<T> withRight(Node<T> node, Node<T> right) {
        return new Node<T>(node.item, node.red, node.left, right);
    }

    private boolean isRed(Node<T> node) {
        return node != null && node.red == RED;
    }

    private void fillSnapshot(Node<T> node, Object[] result, int[] position) {
        if (node == null) {
            return;
        }
        fillSnapshot(node.left, result, position);
        result[position[0]++] = node.item;
        fillSnapshot(node.right, result, position);
    }
}
