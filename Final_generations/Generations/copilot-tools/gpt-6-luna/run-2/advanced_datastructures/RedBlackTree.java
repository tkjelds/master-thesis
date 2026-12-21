interface Order<T> {
    int compare(T left, T right);
}

@RedBlackTree.ThreadSafe
public class RedBlackTree<T> {
    @interface ThreadSafe {}

    private static final class Node {
        final Object item;
        final Node left;
        final Node right;
        final boolean red;

        Node(Object item, Node left, Node right, boolean red) {
            this.item = item;
            this.left = left;
            this.right = right;
            this.red = red;
        }
    }

    private static final class State {
        final Node root;
        final int size;

        State(Node root, int size) {
            this.root = root;
            this.size = size;
        }
    }

    private final Order<T> order;
    private final Object commitLock = new Object();
    private volatile State state;

    public RedBlackTree(Order<T> order) {
        if (order == null) {
            throw new NullPointerException("order");
        }
        this.order = order;
        this.state = new State(null, 0);
    }

    public boolean add(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        for (;;) {
            State observed = state;
            Node current = observed.root;
            while (current != null) {
                int comparison = order.compare(item, value(current));
                if (comparison == 0) {
                    return false;
                }
                current = comparison < 0 ? current.left : current.right;
            }

            Node newRoot = insert(observed.root, item);
            if (isRed(newRoot)) {
                newRoot = recolor(newRoot, false);
            }
            State updated = new State(newRoot, observed.size + 1);

            synchronized (commitLock) {
                if (state == observed) {
                    state = updated;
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
            State observed = state;
            Node current = observed.root;
            while (current != null) {
                int comparison = order.compare(item, value(current));
                if (comparison == 0) {
                    break;
                }
                current = comparison < 0 ? current.left : current.right;
            }
            if (current == null) {
                return false;
            }

            Node root = observed.root;
            if (!isRed(root.left) && !isRed(root.right)) {
                root = recolor(root, true);
            }
            Node newRoot = delete(root, item);
            if (newRoot != null && isRed(newRoot)) {
                newRoot = recolor(newRoot, false);
            }
            State updated = new State(newRoot, observed.size - 1);

            synchronized (commitLock) {
                if (state == observed) {
                    state = updated;
                    return true;
                }
            }
        }
    }

    public boolean contains(T item) {
        if (item == null) {
            throw new NullPointerException("item");
        }

        State observed = state;
        Node current = observed.root;
        while (current != null) {
            int comparison = order.compare(item, value(current));
            if (comparison == 0) {
                return true;
            }
            current = comparison < 0 ? current.left : current.right;
        }
        return false;
    }

    public T first() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("tree is empty");
        }
        Node current = observed.root;
        while (current.left != null) {
            current = current.left;
        }
        return value(current);
    }

    public T last() {
        State observed = state;
        if (observed.root == null) {
            throw new IllegalStateException("tree is empty");
        }
        Node current = observed.root;
        while (current.right != null) {
            current = current.right;
        }
        return value(current);
    }

    public int size() {
        return state.size;
    }

    public Object[] snapshot() {
        State observed = state;
        Object[] result = new Object[observed.size];
        fillInOrder(observed.root, result, 0);
        return result;
    }

    private int fillInOrder(Node node, Object[] result, int index) {
        if (node == null) {
            return index;
        }
        index = fillInOrder(node.left, result, index);
        result[index++] = node.item;
        return fillInOrder(node.right, result, index);
    }

    private Node insert(Node node, T item) {
        if (node == null) {
            return new Node(item, null, null, true);
        }

        int comparison = order.compare(item, value(node));
        Node result;
        if (comparison < 0) {
            result = new Node(node.item, insert(node.left, item), node.right, node.red);
        } else {
            result = new Node(node.item, node.left, insert(node.right, item), node.red);
        }

        if (isRed(result.right) && !isRed(result.left)) {
            result = rotateLeft(result);
        }
        if (isRed(result.left) && isRed(result.left.left)) {
            result = rotateRight(result);
        }
        if (isRed(result.left) && isRed(result.right)) {
            result = flipColors(result);
        }
        return result;
    }

    private Node delete(Node node, T item) {
        Node result = node;

        if (order.compare(item, value(result)) < 0) {
            if (result.left != null) {
                if (!isRed(result.left) && !isRed(result.left.left)) {
                    result = moveRedLeft(result);
                }
                result = new Node(result.item, delete(result.left, item), result.right, result.red);
            }
        } else {
            if (isRed(result.left)) {
                result = rotateRight(result);
            }

            int comparison = order.compare(item, value(result));
            if (comparison == 0 && result.right == null) {
                return null;
            }

            if (result.right != null) {
                if (!isRed(result.right) && !isRed(result.right.left)) {
                    result = moveRedRight(result);
                }

                comparison = order.compare(item, value(result));
                if (comparison == 0) {
                    Node successor = minimum(result.right);
                    result = new Node(successor.item, result.left,
                            deleteMinimum(result.right), result.red);
                } else {
                    result = new Node(result.item, result.left,
                            delete(result.right, item), result.red);
                }
            }
        }
        return balance(result);
    }

    private Node deleteMinimum(Node node) {
        if (node.left == null) {
            return null;
        }

        Node result = node;
        if (!isRed(result.left) && !isRed(result.left.left)) {
            result = moveRedLeft(result);
        }
        result = new Node(result.item, deleteMinimum(result.left), result.right, result.red);
        return balance(result);
    }

    private Node minimum(Node node) {
        Node current = node;
        while (current.left != null) {
            current = current.left;
        }
        return current;
    }

    private Node moveRedLeft(Node node) {
        Node result = flipColors(node);
        if (result.right != null && isRed(result.right.left)) {
            Node newRight = rotateRight(result.right);
            result = new Node(result.item, result.left, newRight, result.red);
            result = rotateLeft(result);
            result = flipColors(result);
        }
        return result;
    }

    private Node moveRedRight(Node node) {
        Node result = flipColors(node);
        if (result.left != null && isRed(result.left.left)) {
            result = rotateRight(result);
            result = flipColors(result);
        }
        return result;
    }

    private Node balance(Node node) {
        Node result = node;
        if (isRed(result.right)) {
            result = rotateLeft(result);
        }
        if (isRed(result.left) && isRed(result.left.left)) {
            result = rotateRight(result);
        }
        if (isRed(result.left) && isRed(result.right)) {
            result = flipColors(result);
        }
        return result;
    }

    private Node rotateLeft(Node node) {
        Node right = node.right;
        Node newLeft = new Node(node.item, node.left, right.left, true);
        return new Node(right.item, newLeft, right.right, node.red);
    }

    private Node rotateRight(Node node) {
        Node left = node.left;
        Node newRight = new Node(node.item, left.right, node.right, true);
        return new Node(left.item, left.left, newRight, node.red);
    }

    private Node flipColors(Node node) {
        Node left = node.left == null ? null : recolor(node.left, !node.left.red);
        Node right = node.right == null ? null : recolor(node.right, !node.right.red);
        return new Node(node.item, left, right, !node.red);
    }

    private Node recolor(Node node, boolean red) {
        return new Node(node.item, node.left, node.right, red);
    }

    private boolean isRed(Node node) {
        return node != null && node.red;
    }

    @SuppressWarnings("unchecked")
    private T value(Node node) {
        return (T) node.item;
    }
}
