interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public final class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final boolean RED = true;
    private static final boolean BLACK = false;

    private static final class Node<E> {
        final E item;
        final Node<E> left;
        final Node<E> right;
        final boolean red;

        Node(E item, Node<E> left, Node<E> right, boolean red) {
            this.item = item;
            this.left = left;
            this.right = right;
            this.red = red;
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
    private final Object writeLock = new Object();
    private volatile State<T> state = new State<T>(null, 0);

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException();
        }
        this.order = order;
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (writeLock) {
            State<T> current = state;
            if (find(current.root, item) != null) {
                return false;
            }

            Node<T> root = insert(current.root, item);
            if (root.red) {
                root = recolor(root, BLACK);
            }
            state = new State<T>(root, current.size + 1);
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (writeLock) {
            State<T> current = state;
            if (find(current.root, item) == null) {
                return false;
            }

            Node<T> root = current.root;
            if (!isRed(root.left) && !isRed(root.right)) {
                root = recolor(root, RED);
            }
            root = delete(root, item);
            if (root != null && root.red) {
                root = recolor(root, BLACK);
            }
            state = new State<T>(root, current.size - 1);
            return true;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        State<T> observed = state;
        return find(observed.root, item) != null;
    }

    public T first() {
        State<T> observed = state;
        if (observed.root == null) {
            throw new IllegalStateException();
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
            throw new IllegalStateException();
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
        writeSnapshot(observed.root, result, 0);
        return result;
    }

    private Node<T> find(Node<T> node, T item) {
        while (node != null) {
            int comparison = order.compare(item, node.item);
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

    private Node<T> insert(Node<T> node, T item) {
        if (node == null) {
            return new Node<T>(item, null, null, RED);
        }

        int comparison = order.compare(item, node.item);
        if (comparison < 0) {
            node = withLeft(node, insert(node.left, item));
        } else if (comparison > 0) {
            node = withRight(node, insert(node.right, item));
        } else {
            return node;
        }
        return balance(node);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.item) < 0) {
            if (node.left != null) {
                if (!isRed(node.left) && !isRed(node.left.left)) {
                    node = moveRedLeft(node);
                }
                node = withLeft(node, delete(node.left, item));
            }
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            int comparison = order.compare(item, node.item);
            if (comparison == 0 && node.right == null) {
                return null;
            }

            if (node.right != null) {
                if (!isRed(node.right) && !isRed(node.right.left)) {
                    node = moveRedRight(node);
                }

                comparison = order.compare(item, node.item);
                if (comparison == 0) {
                    Node<T> successor = minimum(node.right);
                    node = new Node<T>(
                        successor.item,
                        node.left,
                        deleteMinimum(node.right),
                        node.red
                    );
                } else {
                    node = withRight(node, delete(node.right, item));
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
        node = withLeft(node, deleteMinimum(node.left));
        return balance(node);
    }

    private Node<T> moveRedLeft(Node<T> node) {
        node = flipColors(node);
        if (node.right != null && isRed(node.right.left)) {
            node = withRight(node, rotateRight(node.right));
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
        Node<T> left = node.left == null ? null : recolor(node.left, !node.left.red);
        Node<T> right = node.right == null ? null : recolor(node.right, !node.right.red);
        return new Node<T>(node.item, left, right, !node.red);
    }

    private Node<T> recolor(Node<T> node, boolean red) {
        return new Node<T>(node.item, node.left, node.right, red);
    }

    private Node<T> withLeft(Node<T> node, Node<T> left) {
        return new Node<T>(node.item, left, node.right, node.red);
    }

    private Node<T> withRight(Node<T> node, Node<T> right) {
        return new Node<T>(node.item, node.left, right, node.red);
    }

    private static <E> boolean isRed(Node<E> node) {
        return node != null && node.red == RED;
    }

    private Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private int writeSnapshot(Node<T> node, Object[] result, int index) {
        if (node == null) {
            return index;
        }
        index = writeSnapshot(node.left, result, index);
        result[index++] = node.item;
        return writeSnapshot(node.right, result, index);
    }
}
