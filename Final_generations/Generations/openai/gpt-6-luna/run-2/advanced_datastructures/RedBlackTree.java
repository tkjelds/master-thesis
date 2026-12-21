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
    private final Object writerMonitor = new Object();

    /*
     * Nodes are immutable. A writer builds a replacement tree and publishes
     * its root and size together; readers capture one State without locking.
     */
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

        synchronized (writerMonitor) {
            State<T> oldState = state;
            if (find(oldState.root, item) != null) {
                return false;
            }

            Node<T> root = insert(oldState.root, item);
            root = paint(root, BLACK);
            state = new State<T>(root, oldState.size + 1);
            return true;
        }
    }

    public boolean remove(T item) {
        if (item == null) {
            throw new NullPointerException();
        }

        synchronized (writerMonitor) {
            State<T> oldState = state;
            if (find(oldState.root, item) == null) {
                return false;
            }

            Node<T> root = oldState.root;
            if (!isRed(root.left) && !isRed(root.right)) {
                root = paint(root, RED);
            }
            root = delete(root, item);
            if (root != null) {
                root = paint(root, BLACK);
            }
            state = new State<T>(root, oldState.size - 1);
            return true;
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException();
        }
        State<T> captured = state;
        return find(captured.root, item) != null;
    }

    public T first() {
        State<T> captured = state;
        if (captured.root == null) {
            throw new IllegalStateException();
        }

        Node<T> node = captured.root;
        while (node.left != null) {
            node = node.left;
        }
        return node.item;
    }

    public T last() {
        State<T> captured = state;
        if (captured.root == null) {
            throw new IllegalStateException();
        }

        Node<T> node = captured.root;
        while (node.right != null) {
            node = node.right;
        }
        return node.item;
    }

    public int size() {
        return state.size;
    }

    public Object[] snapshot() {
        State<T> captured = state;
        Object[] result = new Object[captured.size];
        if (captured.root == null) {
            return result;
        }

        Node<T>[] stack = (Node<T>[]) new Node<?>[captured.size];
        int stackSize = 0;
        int index = 0;
        Node<T> current = captured.root;

        while (current != null || stackSize > 0) {
            while (current != null) {
                stack[stackSize++] = current;
                current = current.left;
            }
            current = stack[--stackSize];
            result[index++] = current.item;
            current = current.right;
        }
        return result;
    }

    private Node<T> find(Node<T> root, T item) {
        Node<T> current = root;
        while (current != null) {
            int comparison = order.compare(item, current.item);
            if (comparison < 0) {
                current = current.left;
            } else if (comparison > 0) {
                current = current.right;
            } else {
                return current;
            }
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
        return fixUp(updated);
    }

    private Node<T> delete(Node<T> node, T item) {
        if (order.compare(item, node.item) < 0) {
            if (!isRed(node.left) && !isRed(leftOf(node.left))) {
                node = moveRedLeft(node);
            }
            node = new Node<T>(node.item, delete(node.left, item), node.right, node.red);
        } else {
            if (isRed(node.left)) {
                node = rotateRight(node);
            }

            int comparison = order.compare(item, node.item);
            if (comparison == 0 && node.right == null) {
                return null;
            }

            if (!isRed(node.right) && !isRed(leftOf(node.right))) {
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
                node = new Node<T>(
                    node.item,
                    node.left,
                    delete(node.right, item),
                    node.red
                );
            }
        }
        return fixUp(node);
    }

    private Node<T> deleteMinimum(Node<T> node) {
        if (node.left == null) {
            return null;
        }

        if (!isRed(node.left) && !isRed(leftOf(node.left))) {
            node = moveRedLeft(node);
        }

        node = new Node<T>(node.item, deleteMinimum(node.left), node.right, node.red);
        return fixUp(node);
    }

    private Node<T> minimum(Node<T> node) {
        while (node.left != null) {
            node = node.left;
        }
        return node;
    }

    private Node<T> moveRedLeft(Node<T> node) {
        node = flipColors(node);
        if (isRed(leftOf(node.right))) {
            Node<T> newRight = rotateRight(node.right);
            node = new Node<T>(node.item, node.left, newRight, node.red);
            node = rotateLeft(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<T> moveRedRight(Node<T> node) {
        node = flipColors(node);
        if (isRed(leftOf(node.left))) {
            node = rotateRight(node);
            node = flipColors(node);
        }
        return node;
    }

    private Node<T> fixUp(Node<T> node) {
        if (isRed(node.right) && !isRed(node.left)) {
            node = rotateLeft(node);
        }
        if (isRed(node.left) && isRed(leftOf(node.left))) {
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
        return new Node<T>(
            node.item,
            toggleColor(node.left),
            toggleColor(node.right),
            !node.red
        );
    }

    private Node<T> toggleColor(Node<T> node) {
        if (node == null) {
            return null;
        }
        return new Node<T>(node.item, node.left, node.right, !node.red);
    }

    private Node<T> paint(Node<T> node, boolean red) {
        if (node == null || node.red == red) {
            return node;
        }
        return new Node<T>(node.item, node.left, node.right, red);
    }

    private boolean isRed(Node<T> node) {
        return node != null && node.red;
    }

    private Node<T> leftOf(Node<T> node) {
        return node == null ? null : node.left;
    }
}
